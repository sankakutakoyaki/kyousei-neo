package com.kyouseipro.neo.domain.business.recycle.application;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.combo.entity.ComboDto;
import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.business.recycle.repository.RecycleRepository;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class RecycleService {
    private final RecycleRepository recycleRepository;
    private final BaseSqlRepository baseRepository;

    public List<ComboDto> findItemCombo() {
        return recycleRepository.findItemCombo();
    }

    public List<ComboDto> findMakerCombo() {
        return recycleRepository.findMakerCombo();
    }

    public Map<String, Object> findPrice(int makerId, int itemId) {
        return recycleRepository.findPrice(makerId, itemId);
    }

    // 受注に紐付かないリサイクル券の保存
    @Transactional
    public Map<String, Object> saveStandalone(
        Map<String, Object> params, boolean isInsert, String editor
    ) {
        // 通常の管理画面から受注との紐付けを変更させない
        if (params.containsKey("orderId") || params.containsKey("paymentType")) {
            throw new BusinessException(
                "受注との紐付けは受注画面から登録してください。"
            );
        }

        if (isInsert) {
            Long id = baseRepository.insert(
                Tables.RECYCLE_BY_IDS, params, editor
            );
            return Map.of("data", id, "count", 1);
        }
        long id = Long.parseLong(params.get("recycleId").toString());

        recycleRepository.requireStandaloneForUpdate(id);
        int count = baseRepository.update(
            Tables.RECYCLE_BY_IDS, params, editor
        );
        return Map.of("data", id, "count", count);
    }

    // 受注に紐付かないリサイクル券の削除
    @Transactional
    public Map<String, Object> deleteStandalone(
        List<?> ids, String editor
    ) {
        if (ids == null || ids.isEmpty()) {
            throw new BusinessException("削除対象を選択してください。");
        }
        // 全件を確認してから削除する
        for (Object id : ids) {
            recycleRepository.requireStandaloneForUpdate(
                Long.parseLong(id.toString())
            );
        }
        int count = baseRepository.deleteByIds(
            Tables.RECYCLE_BY_IDS, ids, editor
        );
        return Map.of("count", count);
    }
}
