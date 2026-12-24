package com.kyouseipro.neo.domain.business.order.payment;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.corporation.api.office.OwnOfficeContextService;
import com.kyouseipro.neo.security.OrderScopeGuard;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OrderCashCollectionService {

    private final SqlRepository sql;
    private final OrderScopeGuard guard;
    private final OwnOfficeContextService context;
    private final OrderCashDiscountService cashDiscounts;

    public record Request(
        Integer snapshotVersion,
        Long collectedAmount,
        LocalDate collectedDate,
        String differenceReason,
        UUID requestId
    ) {}

    // 担当伝票から集金実績を登録する
    @Transactional
    public long registerAssigned(Authentication auth, long orderId,
            long assignmentId, Request req) {

        validate(req);
        var initial = guard.requireAssigned(auth, orderId, assignmentId);
        long crewId = ((Number) initial.get("dailyCrewId")).longValue();

        // 作業報告・配車変更と同じ順序でロックする
        var crews = sql.selectMap("""
            SELECT daily_crew_id
            FROM dbo.daily_crews WITH (UPDLOCK, HOLDLOCK)
            WHERE daily_crew_id = ? AND state = 0
            """, List.of(crewId));

        if (crews.isEmpty()) {
            throw new BusinessException("配車が変更されています。開き直してください。");
        }

        sql.selectMap("""
            SELECT dispatch_assignment_id
            FROM dbo.dispatch_assignments WITH (UPDLOCK, HOLDLOCK)
            WHERE order_id = ? AND state = 0
            ORDER BY dispatch_assignment_id
            """, List.of(orderId));

        var order = lockOrder(orderId);

        // ロック取得後に担当伝票の権限を再確認する
        var current = guard.requireAssigned(auth, orderId, assignmentId);
        if (!sameNumber(current.get("dailyCrewId"), crewId)) {
            throw new BusinessException("配車が変更されています。開き直してください。");
        }
        // 完了報告日の担当班だけが集金登録できる
        if ("AWAITING_SETTLEMENT".equals(order.get("orderStatus"))
                && !Objects.equals(order.get("lastWorkDate"), current.get("workDate"))) {
            throw new BusinessException("完了報告日の担当伝票ではありません。");
        }

        Long employeeId = context.getEmployeeId(auth);
        String editor = context.getAccount(auth);

        if (employeeId == null || employeeId <= 0
                || editor == null || editor.isBlank() || editor.length() > 255) {
            throw new AccessDeniedException("集金担当者を確認できません。");
        }

        return save(orderId, assignmentId, employeeId, order, req, editor);
    }

    // 入力値を確認する
    private void validate(Request req) {
        if (req == null || req.snapshotVersion() == null
                || req.snapshotVersion() < 0
                || req.requestId() == null
                || req.collectedAmount() == null
                || req.collectedAmount() <= 0
                || req.collectedDate() == null) {
            throw new BusinessException("集金内容を確認してください。");
        }

        if (reason(req).length() > 1000) {
            throw new BusinessException("差額理由は1000文字以内で入力してください。");
        }

        if (req.collectedDate().isAfter(LocalDate.now(ZoneId.of("Asia/Tokyo")))) {
            throw new BusinessException("未来の日付では集金登録できません。");
        }
    }

    private String reason(Request req) {
        return Objects.toString(req.differenceReason(), "").trim();
    }

    // 現在の受注状態と確定集金予定額を取得する
    private Map<String, Object> lockOrder(long orderId) {
        var rows = sql.selectMap("""
            SELECT o.order_id, o.order_status, o.own_office_id,
                CONVERT(char(10), o.last_work_date, 23) AS last_work_date,
                s.order_version AS snapshot_version,
                s.expected_amount
            FROM dbo.orders o WITH (UPDLOCK, HOLDLOCK)
            LEFT JOIN dbo.order_cash_snapshots s
                ON s.order_id = o.order_id
                AND s.outcome_request_id = o.outcome_request_id
            WHERE o.order_id = ? AND o.state = 0
            """, List.of(orderId));

        if (rows.isEmpty()) {
            throw new BusinessException("受注が見つかりません。");
        }
        return rows.get(0);
    }

    // 既存の集金登録と二重送信を確認してから保存する
    private long save(long orderId, Long assignmentId, long employeeId,
            Map<String, Object> order, Request req, String editor) {

        String differenceReason = reason(req);

        // 同じ要求の再送は履歴から判定する
        var previous = sql.selectMap("""
            SELECT cash_collection_id, order_id, snapshot_version,
                dispatch_assignment_id, collector_employee_id,
                collected_amount, difference_reason, registered_by,
                CONVERT(char(10), collected_date, 23) AS collected_date
            FROM dbo.order_cash_collections_log
            WHERE request_id = ?
            """, List.of(req.requestId().toString()));

        if (!previous.isEmpty()) {
            var old = previous.get(0);
            boolean sameAssignment = assignmentId == null
                ? old.get("dispatchAssignmentId") == null
                : sameNumber(old.get("dispatchAssignmentId"), assignmentId);

            if (!sameNumber(old.get("orderId"), orderId)
                    || !sameNumber(old.get("snapshotVersion"), req.snapshotVersion())
                    || !sameAssignment
                    || !sameNumber(old.get("collectorEmployeeId"), employeeId)
                    || !sameNumber(old.get("collectedAmount"), req.collectedAmount())
                    || !differenceReason.equals(old.get("differenceReason"))
                    || !req.collectedDate().toString().equals(old.get("collectedDate"))
                    || !editor.equals(old.get("registeredBy"))) {
                throw new BusinessException("集金登録要求が重複しています。");
            }

            return ((Number) old.get("cashCollectionId")).longValue();
        }

        if (!"AWAITING_SETTLEMENT".equals(order.get("orderStatus"))) {
            throw new BusinessException("精算待ちの伝票だけ集金登録できます。");
        }

        if (!sameNumber(order.get("snapshotVersion"), req.snapshotVersion())) {
            throw new BusinessException("集金予定額が変更されています。開き直してください。");
        }

        if (order.get("lastWorkDate") == null
                || req.collectedDate().isBefore(
                    LocalDate.parse(order.get("lastWorkDate").toString()))) {
            throw new BusinessException("集金日は作業日以降の日付を入力してください。");
        }

        long expected = ((Number) order.get("expectedAmount")).longValue();

        if (expected <= 0) {
            throw new BusinessException("集金対象のない伝票です。");
        }

        if (req.collectedAmount() != expected && differenceReason.isBlank()) {
            throw new BusinessException("集金額が異なる理由を入力してください。");
        }

        // 他の班・担当者が登録済みであれば拒否する
        var existing = sql.selectMap("""
            SELECT cash_collection_id
            FROM dbo.order_cash_collections WITH (UPDLOCK, HOLDLOCK)
            WHERE order_id = ?
            """, List.of(orderId));

        if (!existing.isEmpty()) {
            throw new BusinessException("この伝票はすでに集金登録されています。");
        }

        int count = sql.update("""
            INSERT INTO dbo.order_cash_collections (
                order_id, snapshot_version, dispatch_assignment_id,
                collector_employee_id, collected_amount, difference_reason,
                collected_date, registered_by, request_id
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, Arrays.asList(
                orderId, req.snapshotVersion(), assignmentId, employeeId,
                req.collectedAmount(), differenceReason,
                Date.valueOf(req.collectedDate()), editor,
                req.requestId().toString()
            ));

        if (count != 1) {
            throw new BusinessException("集金実績を登録できませんでした。");
        }

        var rows = sql.selectMap("""
            SELECT cash_collection_id
            FROM dbo.order_cash_collections
            WHERE order_id = ? AND request_id = ?
            """, List.of(orderId, req.requestId().toString()));

        if (rows.size() != 1) {
            throw new BusinessException("集金登録を確認できませんでした。");
        }

        long id = ((Number) rows.get(0).get("cashCollectionId")).longValue();
        recordHistory(id, editor, "INSERT");
        return id;
    }

    // 集金登録と同じトランザクション内で履歴を保存する
    private void recordHistory(long id, String editor, String process) {
        int count = sql.update("""
            INSERT INTO dbo.order_cash_collections_log (
                editor, process, cash_collection_id,
                order_id, snapshot_version, dispatch_assignment_id,
                collector_employee_id, collected_amount, difference_reason,
                collected_date, registered_by, request_id,
                regist_date, update_date, version, state
            )
            SELECT ?, ?, cash_collection_id,
                order_id, snapshot_version, dispatch_assignment_id,
                collector_employee_id, collected_amount, difference_reason,
                collected_date, registered_by, request_id,
                regist_date, update_date, version, state
            FROM dbo.order_cash_collections
            WHERE cash_collection_id = ?
            """, List.of(editor, process, id));

        if (count != 1) {
            throw new BusinessException("集金履歴を登録できませんでした。");
        }
    }

    private boolean sameNumber(Object value, long expected) {
        return value instanceof Number number && number.longValue() == expected;
    }

    // 担当伝票の集金状況と操作権限を取得する
    @Transactional(readOnly = true)
    public Map<String, Object> detailAssigned(Authentication auth,
            long orderId, long assignmentId) {

        guard.requireAssigned(auth, orderId, assignmentId);
        Long employeeId = context.getEmployeeId(auth);

        if (employeeId == null || employeeId <= 0) {
            throw new AccessDeniedException("従業員情報を確認できません。");
        }

        var rows = sql.selectMap("""
            SELECT
                o.order_status,
                CONVERT(char(10), o.last_work_date, 23) AS last_work_date,
                CONVERT(char(10), dc.work_date, 23) AS assignment_work_date,
                s.order_version AS snapshot_version,
                s.item_amount,
                s.work_amount,
                s.recycle_amount,
                s.discount_amount,
                s.expected_amount,
                c.cash_collection_id,
                c.snapshot_version AS collection_snapshot_version,
                c.collected_amount,
                c.difference_reason,
                CONVERT(char(10), c.collected_date, 23) AS collected_date,
                c.dispatch_assignment_id AS collection_assignment_id,
                c.collector_employee_id,
                c.state AS collection_state,
                e.full_name AS collector_name,
                me.full_name AS current_employee_name
            FROM dbo.orders o
            JOIN dbo.dispatch_assignments da
                ON da.order_id = o.order_id AND da.state = 0
            JOIN dbo.daily_crews dc
                ON dc.daily_crew_id = da.daily_crew_id AND dc.state = 0
            JOIN dbo.employees me
                ON me.employee_id = ? AND me.state = 0
            LEFT JOIN dbo.order_cash_snapshots s
                ON s.order_id = o.order_id
                AND s.outcome_request_id = o.outcome_request_id
            LEFT JOIN dbo.order_cash_collections c
                ON c.order_id = o.order_id
            LEFT JOIN dbo.employees e
                ON e.employee_id = c.collector_employee_id
            WHERE o.order_id = ?
                AND da.dispatch_assignment_id = ?
                AND o.state = 0
                AND EXISTS (
                    SELECT 1
                    FROM dbo.daily_crew_members dcm
                    WHERE dcm.daily_crew_id = dc.daily_crew_id
                        AND dcm.employee_id = ?
                        AND dcm.state = 0
                )
            """, List.of(employeeId, orderId, assignmentId, employeeId));

        if (rows.isEmpty()) {
            throw new AccessDeniedException("担当伝票を確認できません。");
        }

        Map<String, Object> data = new LinkedHashMap<>(rows.get(0));
        // 作業完了前は現在の明細から集金予定額を計算する
        if (data.get("snapshotVersion") == null
                && Set.of("ACTIVE", "NEEDS_ACTION", "ABSENT")
                    .contains(Objects.toString(data.get("orderStatus"), ""))) {
            var amounts = cashDiscounts.getCashAmounts(orderId);
            data.put("itemAmount", amounts.itemAmount());
            data.put("workAmount", amounts.workAmount());
            data.put("recycleAmount", amounts.recycleAmount());
            data.put("discountAmount", amounts.discountAmount());
            data.put("expectedAmount", amounts.expectedAmount());
        }
        // 集金登録可能かをサーバー側で判断する
        boolean canRegister =
            "AWAITING_SETTLEMENT".equals(data.get("orderStatus"))
            && data.get("snapshotVersion") != null
            && data.get("expectedAmount") instanceof Number amount
            && amount.longValue() > 0
            && data.get("cashCollectionId") == null
            && Objects.equals(
                data.get("lastWorkDate"), data.get("assignmentWorkDate")
            );

        data.put("canRegister", canRegister);
        return data;
    }
}