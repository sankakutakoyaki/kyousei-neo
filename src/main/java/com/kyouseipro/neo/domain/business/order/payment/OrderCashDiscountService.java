package com.kyouseipro.neo.domain.business.order.payment;

import java.math.BigDecimal;
import java.util.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OrderCashDiscountService {

    private final SqlRepository sqlRepository;
    private final BaseSqlRepository baseRepository;

    // 集金予定額の内訳
    public record CashAmounts(
        long itemAmount,
        long workAmount,
        long recycleAmount,
        long discountAmount
    ) {
        public long subtotal() {
            return Math.addExact(
                Math.addExact(itemAmount, workAmount),
                recycleAmount
            );
        }

        public long expectedAmount() {
            return Math.subtractExact(subtotal(), discountAmount);
        }
    }

    // 商品・作業・値引きの集金予定額をDBから計算する
    public CashAmounts getCashAmounts(Long orderId) {

        var rows = sqlRepository.selectMap("""
            SELECT
                COALESCE(i.item_amount, 0) AS item_amount,
                COALESCE(w.work_amount, 0) AS work_amount,
                COALESCE(r.recycle_amount, 0) AS recycle_amount,
                COALESCE(d.discount_amount, 0) AS discount_amount
            FROM dbo.orders o
            OUTER APPLY (
                SELECT SUM(
                    CAST(i.item_payment AS decimal(38,0)) * i.item_quantity
                ) AS item_amount
                FROM dbo.order_items i
                WHERE i.order_id = o.order_id
                    AND i.state = 0
                    AND o.customer_payment_type = 'COLLECT'
            ) i
            OUTER APPLY (
                SELECT SUM(
                    CAST(w.order_work_price AS decimal(38,0)) * w.order_work_quantity
                ) AS work_amount
                FROM dbo.order_works w
                WHERE w.order_id = o.order_id
                    AND w.state = 0
                    AND (
                        w.payment_type = 'CASH'
                        OR (
                            w.payment_type = 'ORDER_DEFAULT'
                            AND o.customer_payment_type = 'COLLECT'
                        )
                    )
            ) w
            OUTER APPLY (
                SELECT SUM(
                    CAST(r.recycling_fee AS bigint)
                ) AS recycle_amount
                FROM dbo.recycles r
                WHERE r.order_id = o.order_id
                    AND r.state = 0
                    AND r.payment_type = 'CASH'
            ) r
            OUTER APPLY (
                SELECT SUM(
                    CAST(d.discount_amount AS bigint)
                ) AS discount_amount
                FROM dbo.order_cash_discounts d
                WHERE d.order_id = o.order_id
                    AND d.state = 0
            ) d
            WHERE o.order_id = ?
                AND o.state IN (0, 2)
            """, List.of(orderId));

        if (rows.size() != 1) {
            throw new BusinessException("受注が見つかりません。");
        }

        var row = rows.get(0);

        try {
            var amounts = new CashAmounts(
                toAmount(row.get("itemAmount")),
                toAmount(row.get("workAmount")),
                toAmount(row.get("recycleAmount")),
                toAmount(row.get("discountAmount"))
            );

            amounts.expectedAmount();
            return amounts;

        } catch (ArithmeticException e) {
            throw new BusinessException("集金金額が上限を超えています。");
        }
    }

    private long toAmount(Object value) {
        return value == null
            ? 0L : new BigDecimal(value.toString()).longValueExact();
    }

    // 受注保存と同じトランザクション内で値引きを保存する
    @Transactional(propagation = Propagation.MANDATORY)
    public void saveAfterOrderUpdate(
        Long orderId, Object discounts, String editor
    ) {

        // 送信されていない場合は既存明細を維持する
        if (discounts != null) {
            saveDetails(orderId, discounts, editor);
        }

        // 商品・作業の変更による値引き超過も確認する
        CashAmounts amounts = getCashAmounts(orderId);

        if (amounts.discountAmount() > 0
                && amounts.discountAmount() > amounts.subtotal()) {
            throw new BusinessException(
                "値引き合計が集金対象額を超えています。"
            );
        }
    }

    private void saveDetails(
        Long orderId, Object discounts, String editor
    ) {

        if (!(discounts instanceof List<?> rows) || rows.size() > 100) {
            throw new BusinessException("値引き明細を確認してください。");
        }

        // 精算完了済み受注の変更を防止する
        var orders = sqlRepository.selectMap("""
            SELECT order_status
            FROM dbo.orders WITH (UPDLOCK, HOLDLOCK)
            WHERE order_id = ?
                AND state = 0
            """, List.of(orderId));

        if (orders.isEmpty()
                || "COMPLETED".equals(orders.get(0).get("orderStatus"))) {
            throw new BusinessException("値引きを変更できない受注です。");
        }

        // 現在の有効な値引き明細を取得する
        var existingRows = sqlRepository.selectMap("""
            SELECT
                order_cash_discount_id,
                discount_name,
                discount_amount,
                version
            FROM dbo.order_cash_discounts
            WHERE order_id = ?
                AND state = 0
            """, List.of(orderId));

        Map<Integer, Map<String, Object>> existing = new HashMap<>();

        for (var row : existingRows) {
            int id = ((Number) row.get("orderCashDiscountId")).intValue();
            existing.put(id, row);
        }

        Set<Integer> savedIds = new HashSet<>();

        for (Object value : rows) {

            if (!(value instanceof Map<?, ?> row)) {
                throw new BusinessException("値引き明細を確認してください。");
            }

            int id = row.get("orderCashDiscountId") == null
                ? 0 : parseInteger(row.get("orderCashDiscountId"), 0);

            String name = Objects.toString(
                row.get("discountName"), ""
            ).trim();

            int amount = parseInteger(row.get("discountAmount"), 1);

            if (name.isEmpty() || name.length() > 255) {
                throw new BusinessException(
                    "値引き内容を255文字以内で入力してください。"
                );
            }

            // 保存可能な項目だけを組み立てる
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("orderId", orderId);
            params.put("discountName", name);
            params.put("discountAmount", amount);

            if (id == 0) {

                // 新規登録
                baseRepository.insert(
                    Tables.ORDER_CASH_DISCOUNT_BY_IDS, params, editor
                );

            } else {

                var old = existing.get(id);

                // 他の伝票の明細や重複指定を拒否する
                if (old == null || !savedIds.add(id)) {
                    throw new BusinessException("値引き明細を確認してください。");
                }

                int version = parseInteger(row.get("version"), 0);

                if (version != ((Number) old.get("version")).intValue()) {
                    throw new BusinessException(
                        "値引き明細が更新されています。開き直してください。"
                    );
                }

                // 変更のない明細は更新しない
                if (name.equals(old.get("discountName"))
                        && amount == ((Number) old.get("discountAmount")).intValue()) {
                    continue;
                }

                params.put("orderCashDiscountId", id);
                params.put("version", version);

                baseRepository.update(
                    Tables.ORDER_CASH_DISCOUNT_BY_IDS, params, editor
                );
            }
        }

        // 送信されなくなった既存明細を論理削除する
        var deleteIds = existing.keySet().stream()
            .filter(id -> !savedIds.contains(id))
            .toList();

        if (!deleteIds.isEmpty()) {
            baseRepository.deleteByIds(
                Tables.ORDER_CASH_DISCOUNT_BY_IDS, deleteIds, editor
            );
        }
    }

    // 整数と最小値を確認する
    private int parseInteger(Object value, int minimum) {

        try {
            int number = Integer.parseInt(
                Objects.toString(value, "").trim()
            );

            if (number >= minimum) return number;

        } catch (NumberFormatException e) {
            // 下の業務エラーにまとめる
        }

        throw new BusinessException("値引き明細の入力値を確認してください。");
    }
}