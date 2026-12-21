package com.kyouseipro.neo.sql.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import java.util.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.kyouseipro.neo.common.enums.system.*;
import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.business.order.history.OrderHistoryRepository;
import com.kyouseipro.neo.domain.business.order.arrival.OrderItemArrivalService;
import com.kyouseipro.neo.domain.business.order.ocr.OrderOcrAttachmentService;
import com.kyouseipro.neo.domain.business.order.ocr.repository.OrderOcrLogRepository;
import com.kyouseipro.neo.domain.business.order.payment.OrderCashDiscountService;
import com.kyouseipro.neo.domain.business.order.price.OrderWorkPriceService;
import com.kyouseipro.neo.domain.business.order.recycle.OrderRecycleService;
import com.kyouseipro.neo.sql.model.*;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.*;

class OrderHistoryTest {

    private final BaseSqlRepository base = mock(BaseSqlRepository.class);
    private final OrderHistoryRepository history = mock(OrderHistoryRepository.class);
    private final SqlRepository sql = mock(SqlRepository.class);
    private final OrderWorkPriceService prices = mock(OrderWorkPriceService.class);

    private final OrderHandler handler = new OrderHandler(
        base,
        history,
        mock(OrderItemArrivalService.class),
        sql,
        mock(OrderOcrLogRepository.class),
        mock(OrderOcrAttachmentService.class),
        prices,
        mock(OrderCashDiscountService.class),
        mock(OrderRecycleService.class)
    );

    private final QueryDefinition definition = new QueryDefinition(
        QueryType.UPDATE, QueryKind.ORDER_SAVE, Tables.ORDER_BY_IDS
    );

    @BeforeEach
    void setUp() {

        // 既存受注は未完了・有効状態として扱う
        when(sql.selectMap(contains("UPDLOCK"), eq(List.of(12L))))
            .thenReturn(List.of(Map.of(
                "orderStatus", "ACTIVE",
                "state", 0
            )));

        // 更新前後で荷主・訪問日に変更がない状態
        when(prices.getPriceContext(12L))
            .thenReturn(new OrderWorkPriceService.PriceContext(
                1001L, "2026-12-19", "ACTIVE"
            ));
    }

    private SelectRequest request(boolean created) {

        var req = new SelectRequest();
        var params = new LinkedHashMap<String, Object>();

        params.put("editor", "employee");
        params.put("dispatchCategory", 1);

        if (!created) {
            params.put("orderId", 12L);
            params.put("version", 3);
        }

        req.setParams(params);
        return req;
    }

    @Test
    void newOrderRecordsGeneratedIdAfterSaving() {

        when(base.insert(any(), anyMap(), anyString())).thenReturn(12L);

        handler.execute(definition, request(true));

        var order = inOrder(base, history);
        order.verify(base).insert(any(), anyMap(), eq("employee"));
        order.verify(history).recordSaved(12L, true, "employee");
    }

    @Test
    void editRecordsSaveAfterVersionCheckedUpdate() {

        handler.execute(definition, request(false));

        var order = inOrder(base, history);

        order.verify(base).update(
            any(), argThat(p -> p.get("version").equals(3)), eq("employee")
        );

        order.verify(history).recordSaved(12L, false, "employee");

        // 荷主・訪問日に変更がなければ単価を再取得しない
        verify(prices, never()).refreshClientPrice(
            anyLong(), anyLong(), anyMap()
        );
    }

    @Test
    void conflictDoesNotRecordHistory() {

        when(base.update(any(), anyMap(), anyString()))
            .thenThrow(new BusinessException("conflict"));

        var error = assertThrows(
            BusinessException.class,
            () -> handler.execute(definition, request(false))
        );

        assertEquals("conflict", error.getMessage());
        verifyNoInteractions(history);
    }

    @Test
    void detailFailureDoesNotRecordHistory() {

        var req = request(false);
        req.getParams().put("works", List.of(Map.of("orderWorkId", 0)));

        when(base.insert(eq(Tables.ORDER_WORK_BY_IDS), anyMap(), anyString()))
            .thenThrow(new BusinessException("detail failed"));

        var error = assertThrows(
            BusinessException.class,
            () -> handler.execute(definition, req)
        );

        assertEquals("detail failed", error.getMessage());
        verifyNoInteractions(history);
    }

    @Test
    void historyFailureIsPropagatedToTransaction() {

        doThrow(new BusinessException("history failed"))
            .when(history).recordSaved(anyLong(), anyBoolean(), anyString());

        var error = assertThrows(
            BusinessException.class,
            () -> handler.execute(definition, request(false))
        );

        assertEquals("history failed", error.getMessage());
        verify(history).recordSaved(12L, false, "employee");
    }
}