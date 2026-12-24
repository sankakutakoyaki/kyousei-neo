package com.kyouseipro.neo.domain.business.order.payment;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OrderCashSnapshotService {

    private final SqlRepository sql;
    private final OrderCashDiscountService cashDiscounts;

    // 作業完了報告と同一トランザクション内で集金予定額を確定する
    @Transactional(propagation = Propagation.MANDATORY)
    public void save(long orderId, UUID requestId) {
        var amounts = cashDiscounts.getCashAmounts(orderId);
        long expected = amounts.expectedAmount();

        if (amounts.itemAmount() < 0 || amounts.workAmount() < 0
                || amounts.recycleAmount() < 0 || amounts.discountAmount() < 0
                || expected < 0) {
            throw new BusinessException("集金予定額を確認してください。");
        }

        int count = sql.update("""
            INSERT INTO dbo.order_cash_snapshots (
                order_id,
                order_version,
                outcome_request_id,
                item_amount,
                work_amount,
                recycle_amount,
                discount_amount,
                expected_amount
            )
            SELECT
                o.order_id,
                o.version,
                o.outcome_request_id,
                ?, ?, ?, ?, ?
            FROM dbo.orders o
            WHERE o.order_id = ?
                AND o.outcome_request_id = ?
                AND o.order_status = 'AWAITING_SETTLEMENT'
                AND o.state = 0
            """, List.of(
                amounts.itemAmount(),
                amounts.workAmount(),
                amounts.recycleAmount(),
                amounts.discountAmount(),
                expected,
                orderId,
                requestId.toString()
            ));

        if (count != 1) {
            throw new BusinessException("集金予定額の確定に失敗しました。");
        }
    }
}