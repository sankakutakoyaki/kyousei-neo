package com.kyouseipro.neo.sql.handler;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.enums.system.QueryKind;
import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.business.recycle.repository.RecycleRepository;
import com.kyouseipro.neo.interfaces.sql.QueryHandler;
import com.kyouseipro.neo.sql.model.QueryDefinition;
import com.kyouseipro.neo.sql.model.SelectRequest;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.service.QueryExecutor;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class RecycleHandler implements QueryHandler {

    private final RecycleRepository recycleRepository;
    private final BaseSqlRepository baseRepository;
    private final QueryExecutor queryExecutor;

    @Override
    public boolean supports(QueryKind kind) {
        return switch(kind) {
            case RECYCLE_DELIVERY_SAVE,
                 RECYCLE_SHIPPING_SAVE,
                 RECYCLE_LOSS_SAVE,
                 RECYCLE_PRICE_LIST,
                 RECYCLE_PRICE_DETAIL,
                 RECYCLE_PRICE_SAVE
                    -> true;

            default -> false;
        };
    }

    @Override
    @Transactional
    public Object execute(QueryDefinition def, SelectRequest req) {
        return switch(def.getKind()) {
            case RECYCLE_DELIVERY_SAVE -> executeDelivery(def, req);
            case RECYCLE_SHIPPING_SAVE -> executeShipping(def, req);
            case RECYCLE_LOSS_SAVE -> executeLoss(def, req);
            case RECYCLE_PRICE_LIST -> executePriceList(def, req);
            case RECYCLE_PRICE_DETAIL -> executePriceDetail(def, req);
            case RECYCLE_PRICE_SAVE -> executePriceSave(def, req);

            default -> throw new IllegalStateException();
        };
    }

    // RECYCLE
    private Object executeDelivery(QueryDefinition def, SelectRequest req) {
        Map<String, Object> params = req.getParams();
        String editor = (String) params.getOrDefault("editor", "system");
        int count = recycleRepository.updateRecycleDelivery(def.getTableMeta(), params, editor);
        return Map.of("count", count);
    }
    private Object executeShipping(QueryDefinition def, SelectRequest req) {
        Map<String, Object> params = req.getParams();
        String editor = (String) params.getOrDefault("editor", "system");
        int count = recycleRepository.updateRecycleShipping(def.getTableMeta(), params, editor);
        return Map.of("count", count);
    }
    private Object executeLoss(QueryDefinition def, SelectRequest req) {
        Map<String, Object> params = req.getParams();
        String editor = (String) params.getOrDefault("editor", "system");
        int count = recycleRepository.updateRecycleLoss(def.getTableMeta(), params, editor);
        return Map.of("count", count);
    }

    private Object executePriceList(QueryDefinition def, SelectRequest req) {
        // List<Map<String, Object>> records = select(def, req);
        List<Map<String, Object>> records = queryExecutor.select(def, req);
        Map<Long, Map<String, Object>> makers = new LinkedHashMap<>();

        for (Map<String, Object> record : records) {
            Long makerId = ((Number) record.get("recycleMakerId")).longValue();
            Map<String, Object> row = 
                makers.computeIfAbsent(makerId, id -> {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("recycleMakerId", id);
                    r.put("code", record.get("code"));
                    r.put("name", record.get("name"));
                    r.put("kana", record.get("kana"));
                    return r;
                });

            Object itemObj = record.get("recycleItemId");
            if(itemObj == null) continue;

            Long itemId = ((Number)itemObj).longValue();
            row.put("price_" + itemId, record.get("price"));
            row.put("taxIncludedPrice_" + itemId, record.get("taxIncludedPrice"));
        }
        return Map.of("data", new ArrayList<>(makers.values()));
    }

    private Object executePriceDetail(QueryDefinition def, SelectRequest req) {
        // List<Map<String,Object>> records = select(def, req);
        List<Map<String, Object>> records = queryExecutor.select(def, req);

        if(records.isEmpty()){
            return Map.of("data", List.of());
        }

        Map<String,Object> row = new LinkedHashMap<>();
        Map<String,Object> first = records.get(0);
        row.put("recycleMakerId", first.get("recycleMakerId"));
        row.put("name", first.get("name"));

        // 詳細取得済みであることを識別する
        row.put("priceDetail", true);

        for(Map<String,Object> record : records){
            Object itemObj = record.get("recycleItemId");
            if(itemObj == null) continue;

            int itemId = ((Number)itemObj).intValue();
            row.put("price" + itemId, record.get("price"));
            row.put("taxIncludedPrice" + itemId, record.get("taxIncludedPrice"));
            row.put("recyclePriceId" + itemId, record.get("recyclePriceId"));
            row.put("priceVersion" + itemId, record.get("priceVersion"));
        }
        return Map.of("data", List.of(row));
    }

    @SuppressWarnings("unchecked")
    private Object executePriceSave(QueryDefinition def, SelectRequest req) {
        Map<String, Object> params = req.getParams();
        String editor = (String) params.getOrDefault("editor", "system");

        List<Map<String, Object>> details =
            (List<Map<String, Object>>) params.get("details");

        if (details == null || details.isEmpty()) {
            throw new BusinessException("保存する料金がありません。");
        }

        Integer makerId = toPriceInteger(params.get("recycleMakerId"));
        if (makerId == null || makerId <= 0) {
            throw new BusinessException("メーカーを指定してください。");
        }

        var itemIds = new HashSet<Integer>();
        int count = 0;

        for (Map<String, Object> detail : details) {
            Integer id = toPriceInteger(detail.get("recyclePriceId"));
            Integer itemId = toPriceInteger(detail.get("recycleItemId"));
            Integer version = toPriceInteger(detail.get("version"));

            if (itemId == null || itemId <= 0 || !itemIds.add(itemId)) {
                throw new BusinessException("品目の指定が正しくありません。");
            }

            if (!detail.containsKey("price") ||
                !detail.containsKey("taxIncludedPrice")) {
                throw new BusinessException("料金の指定が正しくありません。");
            }

            Integer price = toPriceInteger(detail.get("price"));
            Integer taxIncludedPrice = toPriceInteger(detail.get("taxIncludedPrice"));

            // 金額チェック
            if ((price != null && price <= 0) ||
                (taxIncludedPrice != null &&
                    (price == null || taxIncludedPrice < price))) {
                throw new BusinessException("料金の指定が正しくありません。");
            }

            // 他の担当者による更新を確認
            var current = recycleRepository.findPriceForUpdate(makerId, itemId);

            Integer currentId = current == null
                ? null : toPriceInteger(current.get("recyclePriceId"));

            Integer currentVersion = current == null
                ? null : toPriceInteger(current.get("version"));

            if (!Objects.equals(id, currentId) ||
                !Objects.equals(version, currentVersion)) {
                throw new BusinessException("料金が更新されています。開き直してください。");
            }

            // 両方が空欄の場合は削除
            if (price == null) {
                if (id != null) {
                    count += baseRepository.deleteByIds(
                        Tables.RECYCLE_PRICE_BY_IDS,
                        List.of(id),
                        editor
                    );
                }
                continue;
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("price", price);
            data.put("taxIncludedPrice", taxIncludedPrice);

            if (id == null) {
                // 新規登録
                data.put("recycleMakerId", makerId);
                data.put("recycleItemId", itemId);

                baseRepository.insert(
                    Tables.RECYCLE_PRICE_BY_IDS, data, editor
                );
                count++;
            } else {
                // 既存料金の更新
                data.put("recyclePriceId", id);
                data.put("version", version);

                count += baseRepository.update(
                    Tables.RECYCLE_PRICE_BY_IDS, data, editor
                );
            }
        }

        return Map.of("count", count);
    }

    // NULLを保持し、整数以外の金額を拒否する
    private Integer toPriceInteger(Object value) {
        if (value == null) return null;

        try {
            return new BigDecimal(value.toString()).intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new BusinessException("数値の指定が正しくありません。");
        }
    }
}