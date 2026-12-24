package com.kyouseipro.neo.sql.handler;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.enums.code.CompanyCategory;
import com.kyouseipro.neo.common.enums.code.DispatchCategory;
import com.kyouseipro.neo.common.enums.code.State;
import com.kyouseipro.neo.common.enums.system.QueryKind;
import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.business.order.payment.OrderCashDiscountService;
import com.kyouseipro.neo.domain.business.order.price.OrderWorkPriceService;
import com.kyouseipro.neo.domain.business.order.recycle.OrderRecycleService;
import com.kyouseipro.neo.interfaces.sql.QueryHandler;
import com.kyouseipro.neo.sql.model.QueryDefinition;
import com.kyouseipro.neo.sql.model.SelectRequest;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class OrderHandler implements QueryHandler {

    private final BaseSqlRepository baseRepository;
    private final com.kyouseipro.neo.domain.business.order.history.OrderHistoryRepository orderHistoryRepository;
    private final com.kyouseipro.neo.domain.business.order.arrival.OrderItemArrivalService arrivalService;
    private final SqlRepository sqlRepository;
    private final com.kyouseipro.neo.domain.business.order.ocr.repository.OrderOcrLogRepository orderOcrLogRepository;
    private final com.kyouseipro.neo.domain.business.order.ocr.OrderOcrAttachmentService orderOcrAttachmentService;
    private final OrderWorkPriceService orderWorkPriceService;
    private final OrderCashDiscountService orderCashDiscountService;
    private final OrderRecycleService orderRecycleService;

    @Override
    public boolean supports(QueryKind kind) {
        return kind == QueryKind.ORDER_SAVE;
    }

    @Override
    @Transactional
    public Object execute(QueryDefinition def, SelectRequest req) {
        Map<String, Object> params = req.getParams();
        String editor = (String) params.getOrDefault("editor", "system");

        // 商品明細
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) params.get("items");

        // 作業明細
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> works = (List<Map<String, Object>>) params.get("works");

        // 受注ID判定
        Object orderIdValue = params.get("orderId");
        boolean isNewOrder = orderIdValue == null || Long.valueOf(orderIdValue.toString()) == 0;
        if (params.get("ocrLogId") != null && (!isNewOrder || !"orders".equals(def.getTableMeta().tableName()))) {
            throw new com.kyouseipro.neo.common.exception.BusinessException("OCR候補は新規受注で保存してください。");
        }
        if (params.get("ocrLogId") != null) {
            validateOcrDetails(items, "itemQuantity", null);
            validateOcrDetails(works, "orderWorkQuantity", "orderWorkPrice");
            orderOcrLogRepository.requireUnlinked(Long.parseLong(params.get("ocrLogId").toString()),
                    Long.parseLong(params.get("primeConstractorId").toString()));
        }

        // Long orderId;
        Long orderId = null;

        // 編集の場合
        // 保存前に既存明細IDを取得しておく
        List<Long> existingItemIds = List.of();
        List<Long> existingWorkIds = List.of();

        if (!isNewOrder) {
            orderId = Long.valueOf(orderIdValue.toString());

            // 現在の受注状態をロックして確認する
            if (isCompletedOrder(orderId)) {
                return saveCompletedRemarks(orderId, params, editor);
            }

            // 保存前のDB状態を取得
            existingItemIds = findOrderItemIds(orderId);
            existingWorkIds = findOrderWorkIds(orderId);
        }

        // 削除対象を「保存前の状態」で確定
        List<Long> deleteItemIds = List.of();
        List<Long> deleteWorkIds = List.of();

        if (!isNewOrder) {
            // 商品
            if (items != null) {
                List<Long> requestItemIds = items.stream().map(item -> item.get("orderItemId")).filter(id -> id != null)
                        .map(id -> Long.valueOf(id.toString())).toList();
                deleteItemIds = existingItemIds.stream().filter(id -> !requestItemIds.contains(id)).toList();
            }

            // 作業
            if (works != null) {
                List<Long> requestWorkIds = works.stream().map(work -> work.get("orderWorkId")).filter(id -> id != null)
                        .map(id -> Long.valueOf(id.toString())).toList();
                deleteWorkIds = existingWorkIds.stream().filter(id -> !requestWorkIds.contains(id)).toList();
            }
        }

        // 受注
        Map<String, Object> orderParams = new LinkedHashMap<>(params);
        // 支払区分の未選択をNULLとして保存する
        if ("orders".equals(def.getTableMeta().tableName())
                && params.containsKey("customerPaymentType")) {
            String paymentType = java.util.Objects.toString(
                    params.get("customerPaymentType"), "").trim();

            if (paymentType.isEmpty()) {
                orderParams.put("customerPaymentType", null);
            } else if (!Set.of("PREPAID", "COLLECT").contains(paymentType)) {
                throw new BusinessException("お客様支払区分を確認してください。");
            } else {
                orderParams.put("customerPaymentType", paymentType);
            }
        }
        // 明細はordersには入れない
        orderParams.remove("items");
        orderParams.remove("works");
        orderParams.remove("recycles");
        orderParams.remove("ocrLogId");

        // 値引き明細・入力欄はordersには入れない
        orderParams.remove("discounts");
        orderParams.remove("discountName");
        orderParams.remove("discountAmount");

        // 商品入力欄はordersには入れない
        for (String field : ORDER_ITEM_INPUT_FIELDS) {
            orderParams.remove(field);
        }

        // 作業入力欄はordersには入れない
        for (String field : ORDER_WORK_INPUT_FIELDS) {
            orderParams.remove(field);
        }

        if ("orders".equals(def.getTableMeta().tableName()) && orderParams.containsKey("ownOfficeId")) {
            Object value = orderParams.get("ownOfficeId");
            String office = value == null ? "" : value.toString();
            if (office.isBlank() || office.equals("0"))
                orderParams.put("ownOfficeId", null);
            else {
                int officeId;
                try {
                    officeId = Integer.parseInt(office);
                } catch (NumberFormatException e) {
                    throw new com.kyouseipro.neo.common.exception.BusinessException("担当営業所を選択してください。");
                }
                if (sqlRepository.selectMap(
                        "SELECT o.office_id FROM offices o JOIN companies c ON c.company_id=o.company_id WHERE o.office_id=? AND o.state=? AND c.state=? AND c.category=?",
                        List.of(officeId, State.INITIAL.getCode(), State.INITIAL.getCode(),
                                CompanyCategory.OWN.getCode()))
                        .isEmpty()) {
                    throw new com.kyouseipro.neo.common.exception.BusinessException("有効な自社営業所を選択してください。");
                }
                orderParams.put("ownOfficeId", officeId);
            }
        }

        if (!isNewOrder && "orders".equals(def.getTableMeta().tableName()) && orderParams.get("visitDate") != null
                && !orderParams.get("visitDate").toString().isBlank()) {
            var statusRows = sqlRepository.selectMap("SELECT order_status,visit_date FROM dbo.orders WHERE order_id=?",
                    List.of(orderId));
            if (!statusRows.isEmpty()) {
                var current = statusRows.get(0);
                if ("NEEDS_ACTION".equals(current.get("orderStatus")) || ("ABSENT".equals(current.get("orderStatus"))
                        && !java.util.Objects.toString(current.get("visitDate"), "")
                                .equals(orderParams.get("visitDate").toString())))
                    orderParams.put("orderStatus", "ACTIVE");
            }
        }

        // 配車区分の必須チェック
        if ("orders".equals(def.getTableMeta().tableName())) {
            validateDispatchCategory(orderId, orderParams);
        }

        // 更新前の荷主・訪問日を取得する
        var oldPriceContext = isNewOrder
                ? null
                : orderWorkPriceService.getPriceContext(orderId);

        if (isNewOrder) {
            // 新規受注
            orderId = baseRepository.insert(def.getTableMeta(), orderParams, editor);
        } else {
            // 既存受注
            baseRepository.update(def.getTableMeta(), orderParams, editor);
        }

        // 荷主または訪問日の変更を判定する
        boolean refreshClientPrice = !isNewOrder
                && oldPriceContext.differsFrom(
                        orderWorkPriceService.getPriceContext(orderId));

        // 作業完了報告後は荷主・訪問日を直接変更させない
        if (refreshClientPrice
                && "AWAITING_SETTLEMENT".equals(oldPriceContext.orderStatus())) {
            throw new BusinessException(
                    "作業報告済みです。結果を訂正してから荷主・訪問日を変更してください。");
        }

        // 商品明細 INSERT / UPDATE
        if (items != null) {
            for (Map<String, Object> item : items) {
                Map<String, Object> itemParams = new LinkedHashMap<>(item);
                itemParams.put("orderId", orderId);
                // フロント専用
                itemParams.remove("_tempId");
                Object itemIdValue = itemParams.get("orderItemId");
                boolean isNewItem = itemIdValue == null || Long.valueOf(itemIdValue.toString()) == 0;
                if (isNewItem) {
                    // 商品新規
                    itemParams.put("arrivalDate", null);
                    baseRepository.insert(Tables.ORDER_ITEM_BY_IDS, itemParams, editor);
                } else {
                    // 商品更新
                    arrivalService.save(itemParams);
                }
            }
        }

        // 作業明細 INSERT / UPDATE
        if (works != null) {
            for (Map<String, Object> work : works) {
                Map<String, Object> workParams = new LinkedHashMap<>(work);
                workParams.put("orderId", orderId);
                workParams.remove("_tempId");
                // 廃止するお客様単価を保存対象から除外する
                workParams.remove("orderWorkCustomerPrice");

                Object workIdValue = workParams.get("orderWorkId");
                boolean isNewWork = workIdValue == null || Long.valueOf(workIdValue.toString()) == 0;

                if (isNewWork) {
                    // 新規作業はマスター単価を保存する
                    orderWorkPriceService.captureForNewWork(orderId, workParams);
                    baseRepository.insert(Tables.ORDER_WORK_BY_IDS, workParams, editor);
                } else {
                    Long workId = Long.valueOf(workIdValue.toString());

                    // 既存作業は保存済み単価を維持する
                    orderWorkPriceService.preserveExistingWork(orderId, workId, workParams);

                    // 荷主・訪問日の変更時は荷主請求単価のみ再取得する
                    if (refreshClientPrice) {
                        orderWorkPriceService.refreshClientPrice(orderId, workId, workParams);
                    }
                    baseRepository.update(Tables.ORDER_WORK_BY_IDS, workParams, editor);
                }
            }
        }

        // 作業明細の送信がない場合も荷主別単価を更新する
        if (works == null && refreshClientPrice) {
            var rows = sqlRepository.selectMap("""
                    SELECT order_work_id, version
                    FROM dbo.order_works
                    WHERE order_id = ?
                        AND state = 0
                    """, List.of(orderId));
            for (var row : rows) {
                Long workId = ((Number) row.get("orderWorkId")).longValue();

                Map<String, Object> workParams = new LinkedHashMap<>();
                workParams.put("orderWorkId", workId);
                workParams.put("version", row.get("version"));

                if (orderWorkPriceService.refreshClientPrice(orderId, workId, workParams)) {
                    baseRepository.update(Tables.ORDER_WORK_BY_IDS, workParams, editor);
                }
            }
        }

        // 商品削除
        if (!deleteItemIds.isEmpty()) {
            baseRepository.deleteByIds(Tables.ORDER_ITEM_BY_IDS, deleteItemIds, editor);
        }

        // 作業削除
        if (!deleteWorkIds.isEmpty()) {
            baseRepository.deleteByIds(Tables.ORDER_WORK_BY_IDS, deleteWorkIds, editor);
        }

        // 保存後の全明細を基に支払区分・値引きを確認する
        if ("orders".equals(def.getTableMeta().tableName())) {
            // リサイクル明細の保存・荷主と支店の同期
            if (params.get("recycles") != null
                    || (!isNewOrder && (orderParams.containsKey("primeConstractorId")
                            || orderParams.containsKey("primeConstractorOfficeId")))) {
                orderRecycleService.saveAfterOrderUpdate(
                        orderId, params.get("recycles"), editor);
            }
            validateCustomerPaymentType(orderId);
            orderCashDiscountService.saveAfterOrderUpdate(
                    orderId, params.get("discounts"), editor);
        }

        // 結果
        if (params.get("ocrLogId") != null) {
            if (!isNewOrder)
                throw new com.kyouseipro.neo.common.exception.BusinessException("OCR候補は新規受注で保存してください。");
            orderOcrLogRepository.link(Long.parseLong(params.get("ocrLogId").toString()), orderId,
                    Long.parseLong(params.get("primeConstractorId").toString()));
            orderOcrAttachmentService.attach(Long.parseLong(params.get("ocrLogId").toString()), orderId);
        }
        orderHistoryRepository.recordSaved(orderId, isNewOrder, editor);
        return Map.of("data", orderId, "count", 1);
    }

    // 受注状態をロックして保存の可否を確認する
    private boolean isCompletedOrder(Long orderId) {
        String statement = """
                SELECT order_status, state
                FROM dbo.orders WITH (UPDLOCK, HOLDLOCK)
                WHERE order_id = ?
                """;

        var rows = sqlRepository.selectMap(statement, List.of(orderId));
        if (rows.isEmpty()) {
            throw new BusinessException("受注が見つかりません。");
        }

        var current = rows.get(0);
        int state = ((Number) current.get("state")).intValue();
        String status = String.valueOf(current.get("orderStatus"));

        if (state != State.INITIAL.getCode() && state != 2) {
            throw new BusinessException("保存できない受注です。");
        }

        // 精算待ち・キャンセル済み伝票は直接更新させない
        if ("AWAITING_SETTLEMENT".equals(status)) {
            throw new BusinessException("精算待ちの受注は結果を訂正してから編集してください。");
        }
        if ("CANCELLED".equals(status)) {
            throw new BusinessException("キャンセル済みの受注は編集できません。");
        }

        // 完了済み伝票は備考のみ保存可能
        return "COMPLETED".equals(status) || state == 2;
    }

    // 完了済み伝票では備考のみ更新する
    private Object saveCompletedRemarks(
            Long orderId, Map<String, Object> params, String editor) {

        // 備考以外の更新要求は拒否する
        Set<String> allowedFields = Set.of(
                "orderId", "version", "remarks", "editor");

        if (!allowedFields.containsAll(params.keySet())) {
            throw new BusinessException("完了済みの受注は備考のみ変更できます。");
        }

        if (params.get("version") == null) {
            throw new BusinessException("受注を開き直してください。");
        }

        if (!params.containsKey("remarks")) {
            throw new BusinessException("保存する備考がありません。");
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", orderId);
        data.put("version", params.get("version"));
        data.put("remarks", params.get("remarks"));

        baseRepository.update(Tables.ORDER_BY_IDS, data, editor);
        orderHistoryRepository.recordSaved(orderId, false, editor);

        return Map.of("data", orderId, "count", 1);
    }

    private void validateOcrDetails(List<Map<String, Object>> rows, String quantity, String price) {
        if (rows == null)
            return;
        if (rows.size() > 100)
            throw new com.kyouseipro.neo.common.exception.BusinessException("明細は100行以内で確認してください。");
        for (Map<String, Object> row : rows) {
            validateOcrNumber(row.get(quantity), true);
            if (price != null)
                validateOcrNumber(row.get(price), false);
        }
    }

    private void validateOcrNumber(Object value, boolean quantity) {
        String text = value == null ? "" : value.toString();
        if (!quantity && text.isBlank())
            return;
        try {
            if (!text.matches("[0-9]+") || Integer.parseInt(text) < (quantity ? 1 : 0))
                throw new IllegalArgumentException();
        } catch (IllegalArgumentException error) {
            throw new com.kyouseipro.neo.common.exception.BusinessException(
                    "商品・作業の数量は1以上、金額は0以上の整数で確認してください。明細を削除して正しい内容を再登録できます。");
        }
    }

    // 商品ID取得
    private List<Long> findOrderItemIds(Long orderId) {
        String sql = """
                SELECT order_item_id
                FROM order_items
                WHERE order_id = ?
                AND state = ?
                """;
        return sqlRepository.queryList(
                sql,
                (ps, id) -> {
                    ps.setLong(1, id);
                    ps.setInt(2, State.INITIAL.getCode());
                },
                rs -> rs.getLong("order_item_id"),
                orderId);
    }

    // 作業ID取得
    private List<Long> findOrderWorkIds(Long orderId) {
        String sql = """
                SELECT order_work_id
                FROM order_works
                WHERE order_id = ?
                AND state = ?
                """;
        return sqlRepository.queryList(
                sql,
                (ps, id) -> {
                    ps.setLong(1, id);
                    ps.setInt(2, State.INITIAL.getCode());
                },
                rs -> rs.getLong("order_work_id"),
                orderId);
    }

    // お客様への請求金額がある場合は支払区分を必須にする
    private void validateCustomerPaymentType(Long orderId) {
        String statement = """
                SELECT o.order_id
                FROM dbo.orders o
                WHERE o.order_id = ?
                    AND o.customer_payment_type IS NULL
                    AND (
                        EXISTS (
                            SELECT 1
                            FROM dbo.order_items i
                            WHERE i.order_id = o.order_id
                                AND i.state = 0
                                AND i.item_payment > 0
                        )
                        OR EXISTS (
                            SELECT 1
                            FROM dbo.order_works w
                            WHERE w.order_id = o.order_id
                                AND w.state = 0
                                AND w.payment_type = 'ORDER_DEFAULT'
                                AND w.order_work_price > 0
                        )
                    )
                """;

        if (!sqlRepository.selectMap(statement, List.of(orderId)).isEmpty()) {
            throw new BusinessException(
                    "商品代金または作業代金があるため、お客様支払区分を選択してください。");
        }
    }

    // 受注から除外する商品入力項目
    private static final List<String> ORDER_ITEM_INPUT_FIELDS = List.of(
            "janCode",
            "itemName",
            "itemMaker",
            "itemModel",
            "itemQuantity",
            "itemPayment");

    // 受注から除外する作業入力項目
    private static final List<String> ORDER_WORK_INPUT_FIELDS = List.of(
            "orderWorkCode",
            "orderWorkName",
            "orderWorkPrice",
            "orderWorkCustomerPrice",
            "orderWorkQuantity");

    // 配車区分の必須チェック
    private void validateDispatchCategory(
            Long orderId,
            Map<String, Object> params) {

        Object value = params.get("dispatchCategory");

        // 既存受注で配車区分が送信されていない場合は現在値を取得
        if (!params.containsKey("dispatchCategory") && orderId != null) {

            var rows = sqlRepository.selectMap("""
                    SELECT dispatch_category
                    FROM dbo.orders
                    WHERE order_id = ?
                    """, List.of(orderId));

            if (rows.isEmpty()) {
                throw new BusinessException("受注が見つかりません。");
            }

            value = rows.get(0).get("dispatchCategory");
        }

        String category = java.util.Objects.toString(value, "").trim();

        if (!category.equals(String.valueOf(DispatchCategory.DELIVERY.getCode()))
                && !category.equals(String.valueOf(DispatchCategory.CONSTRUCTION.getCode()))) {

            throw new BusinessException("配車区分を選択してください。");
        }
    }
}
