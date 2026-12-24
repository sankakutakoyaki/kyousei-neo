package com.kyouseipro.neo.domain.business.order.outcome;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import java.sql.Date;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.business.order.history.OrderHistoryRepository;
import com.kyouseipro.neo.domain.corporation.api.office.OwnOfficeContextService;
import com.kyouseipro.neo.domain.operations.dispatch.result.WorkResultService;
import com.kyouseipro.neo.security.PermissionService;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.repository.SqlRepository;

class OrderOutcomeReopenServiceTest {

    private final SqlRepository sql = mock(SqlRepository.class);
    private final BaseSqlRepository base = mock(BaseSqlRepository.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final OwnOfficeContextService context = mock(OwnOfficeContextService.class);
    private final OrderHistoryRepository histories = mock(OrderHistoryRepository.class);
    private final OrderOutcomeReopenService service =
        new OrderOutcomeReopenService(sql, base, permissions, context, histories);

    private final Authentication master = login("APPROLE_master");
    private final Authentication leader = login("APPROLE_leader");
    private final Authentication staff = login("APPROLE_staff");
    private final UUID requestId = UUID.randomUUID();
    private final Map<String, Object> order = new HashMap<>();

    private Authentication login(String role) {
        return new UsernamePasswordAuthenticationToken(
            "tester", "unused", List.of(new SimpleGrantedAuthority(role))
        );
    }

    @BeforeEach
    void setup() {
        order.put("orderId", 1015L);
        order.put("ownOfficeId", 1000);
        order.put("orderStatus", "AWAITING_SETTLEMENT");
        order.put("version", 3);
        order.put("lastWorkDate", "2026-12-18");
        order.put("visitDate", "2026-12-18");

        when(permissions.canOperation(master, "order.outcome.reopen")).thenReturn(true);
        when(permissions.canOperation(leader, "order.outcome.reopen")).thenReturn(true);
        when(context.getAccount(any(Authentication.class))).thenReturn("tester");
        when(context.getOfficeId(leader)).thenReturn(1000);

        when(sql.selectMap(contains("FROM dbo.orders"), anyList()))
            .thenReturn(List.of(order));
        when(sql.selectMap(contains("FROM dbo.orders_log"), anyList()))
            .thenReturn(List.of());
    }

    private OrderOutcomeReopenService.Request request() {
        return new OrderOutcomeReopenService.Request(3, "入力内容の訂正", requestId);
    }

    // 事務担当者は結果取消を実行できない
    @Test
    void staffCannotReopen() {
        assertFalse(service.canReopen(staff, 1015L));
        assertThrows(AccessDeniedException.class,
            () -> service.reopen(staff, 1015L, request()));
        verifyNoInteractions(sql, base, histories);
    }

    // 全体管理者は営業所に関係なく操作できる
    @Test
    void masterCanReopenAnyOffice() {
        order.put("ownOfficeId", 2000);
        assertTrue(service.canReopen(master, 1015L));
    }

    // 営業所責任者は自営業所のみ操作できる
    @Test
    void leaderCanReopenOnlyOwnOffice() {
        assertTrue(service.canReopen(leader, 1015L));
        order.put("ownOfficeId", 2000);
        assertFalse(service.canReopen(leader, 1015L));
        assertThrows(AccessDeniedException.class,
            () -> service.reopen(leader, 1015L, request()));
        verifyNoInteractions(base, histories);
    }

    // 取消理由が空欄の場合は拒否する
    @Test
    void requiresReason() {
        var req = new OrderOutcomeReopenService.Request(3, " ", requestId);
        assertThrows(BusinessException.class,
            () -> service.reopen(master, 1015L, req));
        verifyNoInteractions(sql, base, histories);
    }

    // 精算待ち以外の伝票は取り消せない
    @Test
    void rejectsOtherStatuses() {
        for (String status : List.of("ACTIVE", "COMPLETED", "CANCELLED")) {
            order.put("orderStatus", status);
            assertFalse(service.canReopen(master, 1015L));
            assertThrows(BusinessException.class,
                () -> service.reopen(master, 1015L, request()));
        }
        verifyNoInteractions(base, histories);
    }

    // 他の担当者によって更新された受注は操作できない
    @Test
    void rejectsOldVersion() {
        order.put("version", 4);
        assertThrows(BusinessException.class,
            () -> service.reopen(master, 1015L, request()));
        verifyNoInteractions(base, histories);
    }

    // 受注と作業結果を未完了・未報告に戻し、履歴を記録する
    @Test
    void reopensOrderAndWorkResults() {
        when(sql.selectMap(contains("FROM dbo.order_work_results"),
            eq(List.of(1015L, Date.valueOf("2026-12-18")))))
            .thenReturn(List.of(
                Map.of("workResultId", 11L, "version", 2),
                Map.of("workResultId", 12L, "version", 1)
            ));

        service.reopen(master, 1015L, request());

        verify(base).update(eq(Tables.ORDER_BY_IDS), argThat(data ->
            Long.valueOf(1015L).equals(data.get("orderId"))
            && Integer.valueOf(3).equals(data.get("version"))
            && "ACTIVE".equals(data.get("orderStatus"))
            && data.containsKey("outcomeType")
            && data.get("outcomeType") == null
            && data.containsKey("lastWorkDate")
            && data.get("lastWorkDate") == null
            && requestId.toString().equals(data.get("outcomeRequestId"))
        ), eq("tester"));

        for (long id : List.of(11L, 12L)) {
            verify(base).update(eq(WorkResultService.TABLE), argThat(data ->
                Long.valueOf(id).equals(data.get("workResultId"))
                && "UNREPORTED".equals(data.get("resultType"))
                && "入力内容の訂正".equals(data.get("reason"))
            ), eq("tester"));
            verify(histories).recordWorkResult(id, true, "tester");
        }
        verify(histories).recordOutcomeReopened(1015L, "tester");
    }

    // 作業結果が存在しない旧データでも受注を未完了に戻す
    @Test
    void reopensWithoutWorkResults() {
        service.reopen(master, 1015L, request());
        verify(base).update(eq(Tables.ORDER_BY_IDS), anyMap(), eq("tester"));
        verifyNoMoreInteractions(base);
        verify(histories).recordOutcomeReopened(1015L, "tester");
        verifyNoMoreInteractions(histories);
    }

    // 同じ取消要求を再送しても二重更新しない
    @Test
    void retryDoesNotUpdateTwice() {
        order.put("orderStatus", "ACTIVE");
        order.put("version", 4);
        when(sql.selectMap(contains("FROM dbo.orders_log"), anyList()))
            .thenReturn(List.of(Map.of(
                "orderStatus", "ACTIVE",
                "outcomeReason", "入力内容の訂正"
            )));

        assertDoesNotThrow(() -> service.reopen(master, 1015L, request()));
        verifyNoInteractions(base, histories);
    }

    // 同じ要求IDで異なる取消理由を送信した場合は拒否する
    @Test
    void rejectsConflictingRequestId() {
        when(sql.selectMap(contains("FROM dbo.orders_log"), anyList()))
            .thenReturn(List.of(Map.of(
                "orderStatus", "ACTIVE",
                "outcomeReason", "別の取消理由"
            )));

        assertThrows(BusinessException.class,
            () -> service.reopen(master, 1015L, request()));
        verifyNoInteractions(base, histories);
    }

    // 操作中に担当班が変更された場合は拒否する
    @Test
    void rejectsChangedCrewAssignments() {
        when(sql.selectMap(contains("SELECT DISTINCT da.daily_crew_id"), anyList()))
            .thenReturn(List.of(Map.of("dailyCrewId", 1000L)))
            .thenReturn(List.of(Map.of("dailyCrewId", 1001L)));

        when(sql.selectMap(contains("FROM dbo.daily_crews WITH"), anyList()))
            .thenReturn(List.of(Map.of("dailyCrewId", 1000L)));

        assertThrows(BusinessException.class,
            () -> service.reopen(master, 1015L, request()));
        verifyNoInteractions(base, histories);
    }
}