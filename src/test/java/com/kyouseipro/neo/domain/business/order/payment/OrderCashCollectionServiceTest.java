package com.kyouseipro.neo.domain.business.order.payment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.corporation.api.office.OwnOfficeContextService;
import com.kyouseipro.neo.security.OrderScopeGuard;
import com.kyouseipro.neo.sql.repository.SqlRepository;

class OrderCashCollectionServiceTest {

    private final SqlRepository sql = mock(SqlRepository.class);
    private final OrderScopeGuard guard = mock(OrderScopeGuard.class);
    private final OwnOfficeContextService context = mock(OwnOfficeContextService.class);
    private final Authentication auth = mock(Authentication.class);
    private final OrderCashDiscountService cashDiscounts =
        mock(OrderCashDiscountService.class);
    private final OrderCashCollectionService service =
        new OrderCashCollectionService(sql, guard, context, cashDiscounts);
    private final LocalDate day = LocalDate.now(ZoneId.of("Asia/Tokyo")).minusDays(2);
    private final UUID requestId = UUID.randomUUID();
    private final Map<String, Object> order = new HashMap<>();
    private final Map<String, Object> assignment = new HashMap<>();

    @BeforeEach
    void setup() {
        order.put("orderStatus", "AWAITING_SETTLEMENT");
        order.put("lastWorkDate", day.toString());
        order.put("snapshotVersion", 11);
        order.put("expectedAmount", 12000L);

        assignment.put("dailyCrewId", 1000L);
        assignment.put("workDate", day.toString());

        when(guard.requireAssigned(auth, 1015L, 1057L)).thenReturn(assignment);
        when(context.getEmployeeId(auth)).thenReturn(42L);
        when(context.getAccount(auth)).thenReturn("tester");

        when(sql.selectMap(anyString(), anyList())).thenAnswer(call -> {
            String query = call.getArgument(0);
            if (query.contains("FROM dbo.daily_crews"))
                return List.of(Map.of("dailyCrewId", 1000L));
            if (query.contains("FROM dbo.dispatch_assignments"))
                return List.of(Map.of("dispatchAssignmentId", 1057L));
            if (query.contains("FROM dbo.orders o WITH"))
                return List.of(order);
            if (query.contains("FROM dbo.order_cash_collections_log"))
                return List.of();
            if (query.contains("FROM dbo.order_cash_collections WITH"))
                return List.of();
            if (query.contains("FROM dbo.order_cash_collections"))
                return List.of(Map.of("cashCollectionId", 100L));
            return List.of();
        });

        when(sql.update(anyString(), anyList())).thenReturn(1);
    }

    private OrderCashCollectionService.Request request(long amount, String reason) {
        return new OrderCashCollectionService.Request(
            11, amount, day, reason, requestId
        );
    }

    // 正常な集金登録と履歴記録
    @Test
    void registersCollectionAndHistory() {
        assertEquals(100L, service.registerAssigned(
            auth, 1015L, 1057L, request(12000L, "")));

        var sequence = inOrder(sql);
        sequence.verify(sql).update(
            contains("INSERT INTO dbo.order_cash_collections ("),
            eq(List.of(
                1015L, 11, 1057L, 42L, 12000L, "",
                Date.valueOf(day), "tester", requestId.toString()
            ))
        );
        sequence.verify(sql).update(
            contains("INSERT INTO dbo.order_cash_collections_log"),
            eq(List.of("tester", "INSERT", 100L))
        );

        verify(guard, times(2)).requireAssigned(auth, 1015L, 1057L);
    }

    // 後日の集金も許可する
    @Test
    void allowsLaterCollection() {
        var req = new OrderCashCollectionService.Request(
            11, 12000L, day.plusDays(1), "", requestId
        );

        assertEquals(100L, service.registerAssigned(auth, 1015L, 1057L, req));
    }

    // 担当外の伝票を操作できない
    @Test
    void rejectsUnassignedEmployee() {
        doThrow(new AccessDeniedException("担当外"))
            .when(guard).requireAssigned(auth, 1015L, 1057L);

        assertThrows(AccessDeniedException.class, () ->
            service.registerAssigned(auth, 1015L, 1057L, request(12000L, "")));

        verifyNoInteractions(sql);
    }

    // 完了報告日とは異なる配車から登録できない
    @Test
    void rejectsDifferentAssignmentDate() {
        assignment.put("workDate", day.minusDays(1).toString());

        assertThrows(BusinessException.class, () ->
            service.registerAssigned(auth, 1015L, 1057L, request(12000L, "")));

        verify(sql, never()).update(anyString(), anyList());
    }

    // 精算待ち以外の受注を拒否する
    @Test
    void rejectsOtherOrderStatuses() {
        for (String status : List.of("ACTIVE", "COMPLETED", "CANCELLED")) {
            order.put("orderStatus", status);

            assertThrows(BusinessException.class, () ->
                service.registerAssigned(auth, 1015L, 1057L, request(12000L, "")));
        }

        verify(sql, never()).update(anyString(), anyList());
    }

    // 古い集金予定額での登録を拒否する
    @Test
    void rejectsOldSnapshotVersion() {
        order.put("snapshotVersion", 12);

        assertThrows(BusinessException.class, () ->
            service.registerAssigned(auth, 1015L, 1057L, request(12000L, "")));

        verify(sql, never()).update(anyString(), anyList());
    }

    // 集金予定額が0円の伝票は集金登録しない
    @Test
    void rejectsOrdersWithoutCollection() {
        order.put("expectedAmount", 0L);

        assertThrows(BusinessException.class, () ->
            service.registerAssigned(auth, 1015L, 1057L, request(1000L, "")));

        verify(sql, never()).update(anyString(), anyList());
    }

    // 集金差額がある場合は理由を必須とする
    @Test
    void requiresDifferenceReason() {
        assertThrows(BusinessException.class, () ->
            service.registerAssigned(auth, 1015L, 1057L, request(10000L, "")));

        verify(sql, never()).update(anyString(), anyList());
    }

    // 理由があれば集金差額を記録できる
    @Test
    void allowsCollectionWithDifferenceReason() {
        assertEquals(100L, service.registerAssigned(
            auth, 1015L, 1057L, request(10000L, "お客様の都合による不足額")));

        verify(sql).update(
            contains("INSERT INTO dbo.order_cash_collections ("),
            eq(List.of(
                1015L, 11, 1057L, 42L, 10000L,
                "お客様の都合による不足額",
                Date.valueOf(day), "tester", requestId.toString()
            ))
        );
    }

    // 他の班が登録済みの場合は二重登録を拒否する
    @Test
    void rejectsAlreadyCollectedOrder() {
        when(sql.selectMap(
            contains("FROM dbo.order_cash_collections WITH"), anyList()))
            .thenReturn(List.of(Map.of("cashCollectionId", 200L)));

        assertThrows(BusinessException.class, () ->
            service.registerAssigned(auth, 1015L, 1057L, request(12000L, "")));

        verify(sql, never()).update(anyString(), anyList());
    }

    private Map<String, Object> previousCollection() {
        return Map.of(
            "cashCollectionId", 100L,
            "orderId", 1015L,
            "snapshotVersion", 11,
            "dispatchAssignmentId", 1057L,
            "collectorEmployeeId", 42L,
            "collectedAmount", 12000L,
            "differenceReason", "",
            "registeredBy", "tester",
            "collectedDate", day.toString()
        );
    }

    // 通信エラーなどによる同じ登録要求の再送
    @Test
    void sameRequestDoesNotRegisterTwice() {
        when(sql.selectMap(
            contains("FROM dbo.order_cash_collections_log"), anyList()))
            .thenReturn(List.of(previousCollection()));

        assertEquals(100L, service.registerAssigned(
            auth, 1015L, 1057L, request(12000L, "")));

        verify(sql, never()).update(anyString(), anyList());
    }

    // 同じ要求IDで異なる金額を登録できない
    @Test
    void rejectsConflictingRequest() {
        when(sql.selectMap(
            contains("FROM dbo.order_cash_collections_log"), anyList()))
            .thenReturn(List.of(previousCollection()));

        assertThrows(BusinessException.class, () ->
            service.registerAssigned(auth, 1015L, 1057L, request(10000L, "訂正")));

        verify(sql, never()).update(anyString(), anyList());
    }

    // 履歴登録の失敗を握りつぶさない
    @Test
    void historyFailurePreventsRegistration() {
        when(sql.update(
            contains("INSERT INTO dbo.order_cash_collections_log"), anyList()))
            .thenReturn(0);

        assertThrows(BusinessException.class, () ->
            service.registerAssigned(auth, 1015L, 1057L, request(12000L, "")));
    }
}