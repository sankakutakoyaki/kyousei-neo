package com.kyouseipro.neo.domain.business.order.recycle;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.business.recycle.application.RecycleService;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OrderRecycleService {

    private final SqlRepository sqlRepository;
    private final BaseSqlRepository baseRepository;
    private final RecycleService recycleService;

    // 受注保存と同じトランザクションでリサイクル券を保存する
    @Transactional(propagation = Propagation.MANDATORY)
    public void saveAfterOrderUpdate(
        Long orderId, Object recycles, String editor
    ) {
        // 明細未送信の場合は荷主・支店の同期のみ行う
        List<?> rows = null;
        if (recycles != null) {
            if (!(recycles instanceof List<?> list) || list.size() > 100) {
                throw new BusinessException("リサイクル明細を確認してください。");
            }
            rows = list;
        }

        var orders = sqlRepository.selectMap("""
            SELECT
                prime_constractor_id,
                prime_constractor_office_id,
                order_status
            FROM dbo.orders WITH (UPDLOCK, HOLDLOCK)
            WHERE order_id = ?
                AND state = 0
            """, List.of(orderId));

        if (orders.isEmpty()) {
            throw new BusinessException("受注が見つかりません。");
        }

        var order = orders.get(0);

        // リサイクル券の変更を禁止する受注状態
        boolean lockedOrder = Set.of(
            "AWAITING_SETTLEMENT", "COMPLETED", "CANCELLED"
        ).contains(Objects.toString(order.get("orderStatus"), ""));

        if (rows != null && lockedOrder) {
            throw new BusinessException("リサイクル券を変更できない受注です。");
        }

        int companyId = optionalInteger(order.get("primeConstractorId"));
        int officeId = optionalInteger(order.get("primeConstractorOfficeId"));

        // 現在の明細を取得する
        var existingRows = sqlRepository.selectMap("""
            SELECT
                recycle_id,
                recycle_number,
                maker_id,
                item_id,
                recycling_fee,
                company_id,
                office_id,
                payment_type,
                CONVERT(char(10), use_date, 23) AS use_date,
                delivery_date,
                shipping_date,
                loss_date,
                version
            FROM dbo.recycles WITH (UPDLOCK, HOLDLOCK)
            WHERE order_id = ?
                AND state = 0
            """, List.of(orderId));

        // 明細未送信の場合は荷主・支店のみ同期する
        if (rows == null) {
            for (var row : existingRows) {
                if (companyId == optionalInteger(row.get("companyId"))
                        && officeId == optionalInteger(row.get("officeId"))) {
                    continue;
                }

                if (lockedOrder) {
                    throw new BusinessException(
                        "リサイクル券が登録されているため、荷主・支店を変更できません。"
                    );
                }

                // 使用済み・処理済みの券は変更しない
                requireEditable(row);

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("recycleId", row.get("recycleId"));
                data.put("version", row.get("version"));
                data.put("companyId", companyId);
                data.put("officeId", officeId);

                baseRepository.update(Tables.RECYCLE_BY_IDS, data, editor);
            }

            return;
        }

        Map<Integer, Map<String, Object>> existing = new HashMap<>();

        for (var row : existingRows) {
            existing.put(parseInteger(row.get("recycleId"), 1), row);
        }

        Set<Integer> savedIds = new HashSet<>();
        Set<String> savedNumbers = new HashSet<>();

        for (Object value : rows) {
            if (!(value instanceof Map<?, ?> row)) {
                throw new BusinessException("リサイクル明細を確認してください。");
            }

            int id = optionalInteger(row.get("recycleId"));
            int makerId = parseInteger(row.get("makerId"), 1);
            int itemId = parseInteger(row.get("itemId"), 1);

            String number = Objects.toString(row.get("recycleNumber"), "")
                .replace("-", "").replaceAll("\\s", "");

            if (!number.matches("[0-9]{13}") || !savedNumbers.add(number)) {
                throw new BusinessException(
                    "お問合せ管理票番号は重複しない13桁の数字で入力してください。"
                );
            }

            String paymentType = Objects.toString(row.get("paymentType"), "");

            if (!Set.of("CASH", "PREPAID").contains(paymentType)) {
                throw new BusinessException("リサイクル料金の支払区分を選択してください。");
            }

            Map<String, Object> old = id == 0 ? null : existing.get(id);

            if (id != 0 && (old == null || !savedIds.add(id))) {
                throw new BusinessException("リサイクル明細を確認してください。");
            }

            // 使用日はデータベースの登録値を維持する
            LocalDate useDate = old == null
                ? null : parseUseDate(old.get("useDate"));

            // 通常の受注編集から使用日を変更させない
            if (row.containsKey("useDate")
                    && !Objects.equals(useDate, parseUseDate(row.get("useDate")))) {
                throw new BusinessException("使用日は使用確定処理から登録してください。");
            }

            int version = 0;
            if (old != null) {
                version = parseInteger(row.get("version"), 0);

                if (version != parseInteger(old.get("version"), 0)) {
                    throw new BusinessException(
                        "リサイクル券が更新されています。開き直してください。"
                    );
                }
            }

            // 新規登録・メーカーや品目変更時のみ料金マスターを参照する
            int fee;

            if (old == null
                    || makerId != parseInteger(old.get("makerId"), 1)
                    || itemId != parseInteger(old.get("itemId"), 1)) {
                fee = parseInteger(
                    recycleService.findPrice(makerId, itemId)
                        .get("taxIncludedPrice"), 1
                );
            } else {
                // 登録済みの料金は維持する
                fee = parseInteger(old.get("recyclingFee"), 1);
            }

            if (fee != parseInteger(row.get("recyclingFee"), 1)) {
                throw new BusinessException(
                    "リサイクル料金が変更されています。料金を確認してください。"
                );
            }

            if (old != null && unchanged(
                    old, number, makerId, itemId, fee,
                    companyId, officeId, paymentType, useDate)) {
                continue;
            }

            // 引渡・発送・ロス処理済みの券は変更しない
            if (old != null) requireEditable(old);

            // 券番号の重複確認
            var duplicates = sqlRepository.selectMap("""
                SELECT recycle_id
                FROM dbo.recycles WITH (UPDLOCK, HOLDLOCK)
                WHERE recycle_number = ?
                    AND state = 0
                    AND recycle_id <> ?
                """, List.of(number, id));

            if (!duplicates.isEmpty()) {
                throw new BusinessException(
                    "既に登録されているリサイクル券です：" + number
                );
            }

            // 保存対象項目を限定する
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("orderId", orderId);
            data.put("recycleNumber", number);
            data.put("makerId", makerId);
            data.put("itemId", itemId);
            data.put("companyId", companyId);
            data.put("officeId", officeId);
            data.put("recyclingFee", fee);
            data.put("paymentType", paymentType);

            if (id == 0) {
                baseRepository.insert(Tables.RECYCLE_BY_IDS, data, editor);
            } else {
                data.put("recycleId", id);
                data.put("version", version);

                baseRepository.update(Tables.RECYCLE_BY_IDS, data, editor);
            }
        }

        // 一覧から削除された明細を論理削除する
        for (var entry : existing.entrySet()) {
            if (savedIds.contains(entry.getKey())) continue;

            requireEditable(entry.getValue());

            baseRepository.deleteByIds(
                Tables.RECYCLE_BY_IDS,
                List.of(entry.getKey()),
                editor
            );
        }
    }

    // 変更のない明細は更新しない
    private boolean unchanged(
        Map<String, Object> old,
        String number, int makerId, int itemId, int fee,
        int companyId, int officeId, String paymentType, LocalDate useDate
    ) {
        return number.equals(old.get("recycleNumber"))
            && makerId == optionalInteger(old.get("makerId"))
            && itemId == optionalInteger(old.get("itemId"))
            && fee == optionalInteger(old.get("recyclingFee"))
            && companyId == optionalInteger(old.get("companyId"))
            && officeId == optionalInteger(old.get("officeId"))
            && paymentType.equals(old.get("paymentType"))
            && Objects.equals(
                Objects.toString(useDate, null),
                Objects.toString(old.get("useDate"), null)
            );
    }

    // 使用・引渡・発送・ロス処理済みの券は変更・削除できない
    private void requireEditable(Map<String, Object> row) {
        if (row.get("useDate") != null
                || row.get("deliveryDate") != null
                || row.get("shippingDate") != null
                || row.get("lossDate") != null) {
            throw new BusinessException(
                "使用・引渡・発送・ロス処理済みのリサイクル券は変更・削除できません。"
            );
        }
    }

    // 使用日は未確定を許容する
    private LocalDate parseUseDate(Object value) {
        String text = Objects.toString(value, "").trim();

        if (text.isEmpty()) return null;

        LocalDate day;

        try {
            day = LocalDate.parse(text);
        } catch (java.time.format.DateTimeParseException e) {
            throw new BusinessException("使用日を確認してください。");
        }

        if (day.isAfter(LocalDate.now(ZoneId.of("Asia/Tokyo")))) {
            throw new BusinessException("未来の日付は使用日に指定できません。");
        }

        return day;
    }

    private int optionalInteger(Object value) {
        return value == null ? 0 : parseInteger(value, 0);
    }

    private int parseInteger(Object value, int minimum) {
        try {
            int number = new BigDecimal(
                Objects.toString(value, "")
            ).intValueExact();

            if (number >= minimum) return number;
        } catch (NumberFormatException | ArithmeticException e) {
            // 業務エラーとして処理する
        }

        throw new BusinessException("リサイクル明細の入力値を確認してください。");
    }
}