package com.kyouseipro.neo.domain.business.order.outcome;

import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.LocalDate;
import java.util.*;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.business.order.history.OrderHistoryRepository;
import com.kyouseipro.neo.domain.corporation.api.office.OwnOfficeContextService;
import com.kyouseipro.neo.domain.operations.dispatch.result.WorkResultService;
import com.kyouseipro.neo.security.PermissionService;
import com.kyouseipro.neo.sql.provider.Tables;
import com.kyouseipro.neo.sql.repository.BaseSqlRepository;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OrderOutcomeReopenService {

    private final SqlRepository sql;
    private final BaseSqlRepository base;
    private final PermissionService permissions;
    private final OwnOfficeContextService context;
    private final OrderHistoryRepository histories;

    public record Request(Integer version, String reason, UUID requestId) {}

    // 解除権限と対象営業所を確認する
    private boolean canReopen(Authentication auth, Map<String, Object> order) {
        if (!permissions.canOperation(auth, "order.outcome.reopen")) return false;

        boolean all = auth.getAuthorities().stream().anyMatch(a ->
            Set.of("APPROLE_admin", "APPROLE_master").contains(a.getAuthority())
        );
        if (all) return true;

        var officeId = context.getOfficeId(auth);
        return officeId != null && officeId > 0
            && order.get("ownOfficeId") instanceof Number ownOffice
            && ownOffice.longValue() == officeId.longValue();
    }

    // 閲覧用・更新用の受注情報を取得する
    private Map<String, Object> findOrder(long orderId, boolean lock) {
        String statement = """
            SELECT order_id, own_office_id, order_status, version,
                CONVERT(char(10), last_work_date, 23) AS last_work_date,
                CONVERT(char(10), visit_date, 23) AS visit_date
            FROM dbo.orders %s
            WHERE order_id = ? AND state = 0
            """.formatted(lock ? "WITH (UPDLOCK, HOLDLOCK)" : "");

        var rows = sql.selectMap(statement, List.of(orderId));
        if (rows.isEmpty()) throw new BusinessException("受注が見つかりません。");
        return rows.get(0);
    }

    @Transactional
    public void reopen(Authentication auth, long orderId, Request req) {
        if (!permissions.canOperation(auth, "order.outcome.reopen"))
            throw new AccessDeniedException("結果を取り消す権限がありません。");

        if (req == null || req.version() == null || req.requestId() == null)
            throw new BusinessException("受注を開き直してください。");

        String reason = Objects.toString(req.reason(), "").trim();
        if (reason.isBlank() || reason.length() > 1000)
            throw new BusinessException("取消理由を1000文字以内で入力してください。");

        String editor = context.getAccount(auth);
        if (editor == null || editor.isBlank())
            throw new AccessDeniedException("ログイン情報を確認できません。");

        var initial = findOrder(orderId, false);
        if (!canReopen(auth, initial))
            throw new AccessDeniedException("この受注を操作できません。");

        // 作業報告処理と同じ順序で班・配車割当をロックする
        var crewIds = findCrewIds(orderId);
        for (long crewId : crewIds) {
            var rows = sql.selectMap("""
                SELECT daily_crew_id
                FROM dbo.daily_crews WITH (UPDLOCK, HOLDLOCK)
                WHERE daily_crew_id = ? AND state = 0
                """, List.of(crewId));
            if (rows.isEmpty())
                throw new BusinessException("配車が変更されています。");
        }

        sql.selectMap("""
            SELECT dispatch_assignment_id
            FROM dbo.dispatch_assignments WITH (UPDLOCK, HOLDLOCK)
            WHERE order_id = ? AND state = 0
            ORDER BY dispatch_assignment_id
            """, List.of(orderId));

        if (!crewIds.equals(findCrewIds(orderId)))
            throw new BusinessException("配車が変更されています。開き直してください。");

        var current = findOrder(orderId, true);
        if (!canReopen(auth, current))
            throw new AccessDeniedException("この受注を操作できません。");

        // 同じ取消要求の再送は二重処理しない
        var previous = sql.selectMap("""
            SELECT TOP (1) order_status, outcome_type, outcome_reason
            FROM dbo.orders_log
            WHERE order_id = ? AND outcome_request_id = ?
            ORDER BY version
            """, List.of(orderId, req.requestId().toString()));

        if (!previous.isEmpty()) {
            var old = previous.get(0);
            if ("ACTIVE".equals(old.get("orderStatus"))
                    && old.get("outcomeType") == null
                    && reason.equals(old.get("outcomeReason"))) return;
            throw new BusinessException("登録要求が重複しています。");
        }

        if (!"AWAITING_SETTLEMENT".equals(current.get("orderStatus")))
            throw new BusinessException("精算待ちの受注だけ取り消すことができます。");

        if (!Objects.equals(req.version(), current.get("version")))
            throw new BusinessException("受注が更新されています。開き直してください。");

        String day = Objects.toString(current.get("lastWorkDate"),
            Objects.toString(current.get("visitDate"), ""));
        if (day.isBlank())
            throw new BusinessException("作業日を確認できません。");

        // 完了報告日の有効な作業結果を取得する
        var results = sql.selectMap("""
            SELECT wr.work_result_id, wr.version
            FROM dbo.order_work_results wr WITH (UPDLOCK, HOLDLOCK)
            JOIN dbo.dispatch_assignments da
                ON da.dispatch_assignment_id = wr.dispatch_assignment_id
                AND da.state = 0
            WHERE da.order_id = ? AND wr.work_date = ?
                AND wr.state = 0 AND wr.result_type <> 'UNREPORTED'
            ORDER BY wr.work_result_id
            """, List.of(orderId, Date.valueOf(LocalDate.parse(day))));

        // 受注を未完了に戻す
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", orderId);
        data.put("version", current.get("version"));
        data.put("orderStatus", "ACTIVE");
        data.put("outcomeType", null);
        data.put("outcomeReason", reason);
        data.put("cancelReason", null);
        data.put("lastWorkDate", null);
        data.put("outcomeReportedAt", null);
        data.put("outcomeRequestId", req.requestId().toString());

        base.update(Tables.ORDER_BY_IDS, data, editor);

        // 作業結果を未報告に戻す
        for (var row : results) {
            long resultId = ((Number) row.get("workResultId")).longValue();
            UUID requestId = UUID.nameUUIDFromBytes(
                (req.requestId() + ":" + resultId).getBytes(StandardCharsets.UTF_8)
            );

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("workResultId", resultId);
            result.put("version", row.get("version"));
            result.put("resultType", "UNREPORTED");
            result.put("reason", reason);
            result.put("requestId", requestId.toString());

            base.update(WorkResultService.TABLE, result, editor);
            histories.recordWorkResult(resultId, true, editor);
        }

        histories.recordOutcomeReopened(orderId, editor);
    }

    // 対象受注の担当班を取得する
    private SortedSet<Long> findCrewIds(long orderId) {
        var rows = sql.selectMap("""
            SELECT DISTINCT da.daily_crew_id
            FROM dbo.dispatch_assignments da
            JOIN dbo.daily_crews dc
                ON dc.daily_crew_id = da.daily_crew_id AND dc.state = 0
            WHERE da.order_id = ? AND da.state = 0
            """, List.of(orderId));

        SortedSet<Long> ids = new TreeSet<>();
        for (var row : rows) {
            ids.add(((Number) row.get("dailyCrewId")).longValue());
        }
        return ids;
    }

    // 画面で結果取消ボタンを表示できるか判定する
    @Transactional(readOnly = true)
    public boolean canReopen(Authentication auth, long orderId) {
        if (!permissions.canOperation(auth, "order.outcome.reopen")) return false;

        var rows = sql.selectMap("""
            SELECT own_office_id, order_status
            FROM dbo.orders
            WHERE order_id = ? AND state = 0
            """, List.of(orderId));

        return !rows.isEmpty()
            && "AWAITING_SETTLEMENT".equals(rows.get(0).get("orderStatus"))
            && canReopen(auth, rows.get(0));
    }
}