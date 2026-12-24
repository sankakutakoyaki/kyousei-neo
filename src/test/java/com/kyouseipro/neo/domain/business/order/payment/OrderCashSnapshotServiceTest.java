package com.kyouseipro.neo.domain.business.order.payment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.sql.repository.SqlRepository;
import com.kyouseipro.neo.domain.business.order.payment.OrderCashDiscountService.CashAmounts;

class OrderCashSnapshotServiceTest {

    private final SqlRepository sql = mock(SqlRepository.class);
    private final OrderCashDiscountService cashDiscounts = mock(OrderCashDiscountService.class);
    private final OrderCashSnapshotService service =
        new OrderCashSnapshotService(sql, cashDiscounts);

    private final UUID requestId = UUID.randomUUID();

    // 正しい集金内訳と合計額を保存する
    @Test
    void savesCashAmounts() {
        when(cashDiscounts.getCashAmounts(1015L))
            .thenReturn(new CashAmounts(60000L, 5000L, 3740L, 1000L));
        when(sql.update(anyString(), anyList())).thenReturn(1);

        service.save(1015L, requestId);

        verify(sql).update(
            argThat(query -> query.contains("INSERT INTO dbo.order_cash_snapshots")
                && query.contains("AWAITING_SETTLEMENT")
                && query.contains("o.version")
                && query.contains("o.outcome_request_id = ?")),
            eq(List.of(
                60000L, 5000L, 3740L, 1000L, 67740L,
                1015L, requestId.toString()
            ))
        );
    }

    // 集金対象がない伝票でも0円で確定する
    @Test
    void savesZeroAmount() {
        when(cashDiscounts.getCashAmounts(1015L))
            .thenReturn(new CashAmounts(0L, 0L, 0L, 0L));
        when(sql.update(anyString(), anyList())).thenReturn(1);

        service.save(1015L, requestId);

        verify(sql).update(anyString(), eq(List.of(
            0L, 0L, 0L, 0L, 0L, 1015L, requestId.toString()
        )));
    }

    // 値引き超過を拒否する
    @Test
    void rejectsNegativeExpectedAmount() {
        when(cashDiscounts.getCashAmounts(1015L))
            .thenReturn(new CashAmounts(1000L, 0L, 0L, 2000L));

        assertThrows(BusinessException.class, () -> service.save(1015L, requestId));
        verifyNoInteractions(sql);
    }

    // マイナスの集金内訳を拒否する
    @Test
    void rejectsNegativeComponent() {
        when(cashDiscounts.getCashAmounts(1015L))
            .thenReturn(new CashAmounts(5000L, -1000L, 0L, 0L));

        assertThrows(BusinessException.class, () -> service.save(1015L, requestId));
        verifyNoInteractions(sql);
    }

    // 精算待ちでない場合など、確定できなければエラーにする
    @Test
    void rejectsMissingSnapshotInsert() {
        when(cashDiscounts.getCashAmounts(1015L))
            .thenReturn(new CashAmounts(5000L, 0L, 0L, 0L));
        when(sql.update(anyString(), anyList())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.save(1015L, requestId));
    }
}