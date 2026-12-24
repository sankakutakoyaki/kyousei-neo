package com.kyouseipro.neo.domain.attachment.application;

import java.nio.file.Path;
import java.sql.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.corporation.api.office.OwnOfficeContextService;
import com.kyouseipro.neo.security.OrderScopeGuard;
import com.kyouseipro.neo.sql.repository.SqlRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AssignedAttachmentService {

    private final AttachmentService attachments;
    private final OrderScopeGuard guard;
    private final SqlRepository sql;
    private final OwnOfficeContextService context;

    // 担当伝票のフォルダを作成する
    @Transactional
    public long createGroup(Authentication auth, long orderId, long assignmentId, String name) {
        requireWritable(auth, orderId, assignmentId);
        return attachments.createGroup("ORDER", orderId, name);
    }

    // 担当伝票にファイルを追加する
    @Transactional
    public long upload(Authentication auth, long orderId,
            long assignmentId, long groupId,
            MultipartFile file, UUID requestId) {

        var assignment = requireWritable(auth, orderId, assignmentId);
        String editor = context.getAccount(auth);

        if (editor == null || editor.isBlank()) {
            throw new AccessDeniedException("ログイン情報を確認してください。");
        }
        if (requestId == null) {
            throw new BusinessException("ファイルを選び直してください。");
        }
        if (file == null || file.isEmpty()
                || file.getSize() > 20L * 1024 * 1024) {
            throw new BusinessException("ファイルは1件20MB以内で選択してください。");
        }

        String workDate = assignment.get("workDate").toString();
        var groups = sql.selectMap("""
            SELECT attachment_group_id
            FROM dbo.attachment_groups WITH (UPDLOCK, HOLDLOCK)
            WHERE attachment_group_id = ?
                AND parent_type = 'ORDER'
                AND parent_id = ?
                AND state = 0
            """, List.of(groupId, orderId));

        if (groups.isEmpty()) {
            throw new AccessDeniedException("添付先フォルダが見つかりません。");
        }

        // 同じ登録要求が既に保存されていないか確認する
        var duplicates = sql.selectMap("""
            SELECT attachment_id, attachment_group_id,
                uploaded_by, original_name, file_size,
                CONVERT(char(10), work_date, 23) AS work_date,
                upload_index, state
            FROM dbo.attachments WITH (UPDLOCK, HOLDLOCK)
            WHERE upload_request_id = ?
            """, List.of(requestId.toString()));

        if (!duplicates.isEmpty()) {
            if (duplicates.size() != 1) {
                throw new BusinessException("ファイルの登録要求が重複しています。");
            }

            var old = duplicates.get(0);

            String originalName = Path.of(
                Objects.toString(file.getOriginalFilename(), "file")
            ).getFileName().toString().trim();

            if (((Number) old.get("attachmentGroupId")).longValue() != groupId
                    || !editor.equals(old.get("uploadedBy"))
                    || !workDate.equals(old.get("workDate"))
                    || !originalName.equals(old.get("originalName"))
                    || ((Number) old.get("fileSize")).longValue() != file.getSize()
                    || !Objects.equals(old.get("uploadIndex"), 0)
                    || !Objects.equals(old.get("state"), 0)) {

                throw new BusinessException("ファイルの登録要求が重複しています。");
            }

            // 再送の場合は新規保存せず、前回のIDを返す
            return ((Number) old.get("attachmentId")).longValue();
        }

        long id = attachments.upload(
            "ORDER", orderId, groupId, List.of(file)
        ).get(0);

        // 登録者・作業日・登録要求を記録する
        sql.updateRequired("""
            UPDATE dbo.attachments
            SET uploaded_by = ?, work_date = ?,
                upload_request_id = ?, upload_index = 0
            WHERE attachment_id = ? AND state = 0
            """, List.of(
                editor,
                Date.valueOf(workDate),
                requestId.toString(),
                id
            ), "添付ファイル情報を保存できませんでした。");

        return id;
    }

    // 担当者本人であり、結果報告前であることを確認する
    private Map<String, Object> requireWritable(
            Authentication auth, long orderId, long assignmentId) {

        var initial = guard.requireAssigned(auth, orderId, assignmentId);

        long crewId = ((Number) initial.get("dailyCrewId")).longValue();

        // 作業結果登録と同じ順序で班・配車割当をロックする
        var crews = sql.selectMap("""
            SELECT daily_crew_id
            FROM dbo.daily_crews WITH (UPDLOCK, HOLDLOCK)
            WHERE daily_crew_id = ? AND state = 0
            """, List.of(crewId));

        if (crews.isEmpty()) {
            throw new BusinessException("担当班が変更されています。");
        }

        sql.selectMap("""
            SELECT dispatch_assignment_id
            FROM dbo.dispatch_assignments WITH (UPDLOCK, HOLDLOCK)
            WHERE order_id = ? AND state = 0
            ORDER BY dispatch_assignment_id
            """, List.of(orderId));

        // ロック後に担当状況を再確認する
        var current = guard.requireAssigned(auth, orderId, assignmentId);

        if (!Objects.equals(
                initial.get("dailyCrewId"), current.get("dailyCrewId"))) {
            throw new BusinessException("配車が変更されています。開き直してください。");
        }

        var orders = sql.selectMap("""
            SELECT order_status
            FROM dbo.orders WITH (UPDLOCK, HOLDLOCK)
            WHERE order_id = ? AND state = 0
            """, List.of(orderId));

        if (orders.isEmpty()) {
            throw new BusinessException("受注が見つかりません。");
        }

        String status = Objects.toString(
            orders.get(0).get("orderStatus"), ""
        );

        // 未完了・要対応・不在の伝票に限り登録を許可する
        if (!Set.of("ACTIVE", "NEEDS_ACTION", "ABSENT").contains(status)) {
            throw new BusinessException("現在の受注状態では添付できません。");
        }

        var results = sql.selectMap("""
            SELECT result_type
            FROM dbo.order_work_results
            WHERE dispatch_assignment_id = ?
                AND work_date = ?
                AND state = 0
            """, List.of(
                assignmentId,
                Date.valueOf(current.get("workDate").toString())
            ));

        if (results.stream().anyMatch(row ->
                !"UNREPORTED".equals(row.get("resultType")))) {
            throw new BusinessException("作業結果報告後は添付できません。");
        }

        return current;
    }

    // 自分が対象作業日に登録したファイルのみ削除する
    @Transactional
    public void deleteFile(Authentication auth, long orderId, long assignmentId, long fileId) {
        var assignment = requireWritable(auth, orderId, assignmentId);
        String editor = context.getAccount(auth);
        if (editor == null || editor.isBlank()) {
            throw new AccessDeniedException("ログイン情報を確認してください。");
        }

        var rows = sql.selectMap("""
            SELECT a.uploaded_by,
                CONVERT(char(10), a.work_date, 23) AS work_date
            FROM dbo.attachments a WITH (UPDLOCK, HOLDLOCK)
            JOIN dbo.attachment_groups g WITH (UPDLOCK, HOLDLOCK)
                ON g.attachment_group_id = a.attachment_group_id
            WHERE a.attachment_id = ?
                AND a.state = 0
                AND g.state = 0
                AND g.parent_type = 'ORDER'
                AND g.parent_id = ?
            """, List.of(fileId, orderId));

        if (rows.isEmpty()) {
            throw new AccessDeniedException("削除対象のファイルを確認できません。");
        }

        var file = rows.get(0);
        if (!editor.equals(file.get("uploadedBy"))
                || !Objects.equals(assignment.get("workDate"), file.get("workDate"))) {
            throw new AccessDeniedException(
                "自分が対象作業日に登録したファイルのみ削除できます。"
            );
        }
        attachments.deleteFile(fileId);
    }

    // 担当伝票で許可されている添付操作
    public record Permissions(
        boolean writable,
        List<Long> deletableFileIds
    ) {}

    // 画面表示用の操作権限を取得する
    @Transactional(readOnly = true)
    public Permissions permissions(Authentication auth, long orderId,
            long assignmentId) {

        var assignment = guard.requireAssigned(auth, orderId, assignmentId);

        String status = Objects.toString(assignment.get("orderStatus"), "");

        if (!Set.of("ACTIVE", "NEEDS_ACTION", "ABSENT").contains(status)) {
            return new Permissions(false, List.of());
        }

        Date workDate = Date.valueOf(assignment.get("workDate").toString());

        var results = sql.selectMap("""
            SELECT result_type
            FROM dbo.order_work_results
            WHERE dispatch_assignment_id = ?
                AND work_date = ?
                AND state = 0
            """, List.of(assignmentId, workDate));

        if (results.stream().anyMatch(row ->
                !"UNREPORTED".equals(row.get("resultType")))) {
            return new Permissions(false, List.of());
        }

        String editor = context.getAccount(auth);

        if (editor == null || editor.isBlank()) {
            return new Permissions(false, List.of());
        }

        // 本人が対象作業日に登録したファイルを取得する
        var rows = sql.selectMap("""
            SELECT a.attachment_id, a.uploaded_by
            FROM dbo.attachments a
            JOIN dbo.attachment_groups g
                ON g.attachment_group_id = a.attachment_group_id
            WHERE g.parent_type = 'ORDER'
                AND g.parent_id = ?
                AND a.work_date = ?
                AND a.state = 0
                AND g.state = 0
            """, List.of(orderId, workDate));

        List<Long> ids = rows.stream()
            .filter(row -> editor.equals(row.get("uploadedBy")))
            .map(row -> ((Number) row.get("attachmentId")).longValue())
            .toList();

        return new Permissions(true, ids);
    }
}