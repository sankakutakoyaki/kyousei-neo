package com.kyouseipro.neo.domain.attachment.application;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;
import com.kyouseipro.neo.security.OrderScopeGuard;
import com.kyouseipro.neo.sql.repository.SqlRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AttachmentAccessService {
    private final OrderScopeGuard guard;
    private final SqlRepository sql;

    // 添付先の閲覧・編集権限と受注状態を確認する
    public void parent(Authentication auth, String type, long id, boolean write) {
        if (!"ORDER".equalsIgnoreCase(type == null ? "" : type.trim()))
            return;

        if (!write) {
            guard.require(auth, id, false);
            return;
        }

        // 更新処理が終了するまで受注状態をロックする
        var rows = sql.selectMap("""
                SELECT order_status, state
                FROM dbo.orders WITH (UPDLOCK, HOLDLOCK)
                WHERE order_id = ?
                """, List.of(id));

        guard.require(auth, id, true);

        if (rows.isEmpty()) {
            throw new AccessDeniedException("受注が見つかりません。");
        }

        var order = rows.get(0);
        String status = Objects.toString(order.get("orderStatus"), "");
        int state = ((Number) order.get("state")).intValue();

        // 編集可能な状態の受注だけ添付ファイルの更新を許可する
        if (state != 0 || !Set.of("ACTIVE", "NEEDS_ACTION", "ABSENT").contains(status)) {
            throw new AccessDeniedException("この受注の添付ファイルは閲覧のみ可能です。");
        }
    }

    public void group(Authentication auth, long id, boolean write) {
        check(auth,
                sql.selectMap(
                        "SELECT parent_type,parent_id FROM attachment_groups WHERE attachment_group_id=? AND state=0",
                        List.of(id)),
                write);
    }

    public void file(Authentication auth, long id, boolean write) {
        check(auth, sql.selectMap(
                "SELECT g.parent_type,g.parent_id FROM attachments a JOIN attachment_groups g ON g.attachment_group_id=a.attachment_group_id AND g.state=0 WHERE a.attachment_id=? AND a.state=0",
                List.of(id)), write);
    }

    private void check(Authentication auth, List<Map<String, Object>> rows, boolean write) {
        if (rows.isEmpty())
            throw new AccessDeniedException("添付ファイルを操作できません。");
        var row = rows.get(0);
        parent(auth, row.get("parentType").toString(), ((Number) row.get("parentId")).longValue(), write);
    }

    // 担当伝票の添付フォルダの閲覧権限を確認する
    public void assignedParent(Authentication auth, String type, long orderId, long assignmentId) {
        if (!"ORDER".equalsIgnoreCase(type == null ? "" : type.trim())) {
            throw new AccessDeniedException("添付先が不正です。");
        }
        guard.requireAssigned(auth, orderId, assignmentId);
    }

    // 添付ファイルが担当伝票に属していることを確認する
    public void assignedFile(Authentication auth, long fileId, long assignmentId) {
        var rows = sql.selectMap("""
                SELECT g.parent_type, g.parent_id
                FROM attachments a
                JOIN attachment_groups g
                    ON g.attachment_group_id = a.attachment_group_id
                    AND g.state = 0
                WHERE a.attachment_id = ?
                    AND a.state = 0
                """, List.of(fileId));

        if (rows.isEmpty()) {
            throw new AccessDeniedException("添付ファイルを閲覧できません。");
        }

        var row = rows.get(0);
        assignedParent(
                auth,
                row.get("parentType").toString(),
                ((Number) row.get("parentId")).longValue(),
                assignmentId);
    }
}
