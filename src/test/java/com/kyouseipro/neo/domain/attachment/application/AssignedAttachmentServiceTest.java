package com.kyouseipro.neo.domain.attachment.application;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import java.sql.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.domain.corporation.api.office.OwnOfficeContextService;
import com.kyouseipro.neo.security.OrderScopeGuard;
import com.kyouseipro.neo.sql.repository.SqlRepository;

class AssignedAttachmentServiceTest {

    private final AttachmentService attachments = mock(AttachmentService.class);
    private final OrderScopeGuard guard = mock(OrderScopeGuard.class);
    private final SqlRepository sql = mock(SqlRepository.class);
    private final OwnOfficeContextService context = mock(OwnOfficeContextService.class);
    private final Authentication auth = mock(Authentication.class);
    private final UUID requestId = UUID.randomUUID();

    private final AssignedAttachmentService service =
        new AssignedAttachmentService(attachments, guard, sql, context);

    @BeforeEach
    void setup() {
        when(guard.requireAssigned(auth, 100L, 200L))
            .thenReturn(Map.of(
                "dailyCrewId", 300L,
                "workDate", "2026-12-23"
            ));

        when(sql.selectMap(contains("FROM dbo.daily_crews WITH"), anyList()))
            .thenReturn(List.of(Map.of("dailyCrewId", 300L)));

        when(sql.selectMap(contains("FROM dbo.orders WITH"), anyList()))
            .thenReturn(List.of(Map.of("orderStatus", "ACTIVE")));

        when(sql.selectMap(contains("FROM dbo.order_work_results"), anyList()))
            .thenReturn(List.of());

        when(context.getAccount(auth)).thenReturn("staff@example.test");
    }

    // 担当者はフォルダを作成できる
    @Test
    void assignedEmployeeCanCreateGroup() {
        when(attachments.createGroup("ORDER", 100L, "作業写真"))
            .thenReturn(400L);

        assertEquals(400L,
            service.createGroup(auth, 100L, 200L, "作業写真"));

        verify(attachments).createGroup("ORDER", 100L, "作業写真");
    }

    // 担当外の伝票にはフォルダを作成できない
    @Test
    void unassignedEmployeeCannotCreateGroup() {
        doThrow(new AccessDeniedException("担当外"))
            .when(guard).requireAssigned(auth, 100L, 200L);

        assertThrows(AccessDeniedException.class,
            () -> service.createGroup(auth, 100L, 200L, "作業写真"));

        verifyNoInteractions(attachments, sql);
    }

    // 結果報告後はフォルダを作成できない
    @Test
    void reportedAssignmentCannotCreateGroup() {
        when(sql.selectMap(contains("FROM dbo.order_work_results"), anyList()))
            .thenReturn(List.of(Map.of("resultType", "COMPLETED")));

        assertThrows(BusinessException.class,
            () -> service.createGroup(auth, 100L, 200L, "作業写真"));

        verifyNoInteractions(attachments);
    }

    // 清算待ち・完了・キャンセル伝票には追加できない
    @Test
    void closedOrdersCannotCreateGroup() {
        for (String status : List.of(
                "AWAITING_SETTLEMENT", "COMPLETED", "CANCELLED")) {

            when(sql.selectMap(contains("FROM dbo.orders WITH"), anyList()))
                .thenReturn(List.of(Map.of("orderStatus", status)));

            assertThrows(BusinessException.class,
                () -> service.createGroup(auth, 100L, 200L, "作業写真"));
        }

        verifyNoInteractions(attachments);
    }

    // 他の伝票のフォルダには保存できない
    @Test
    void cannotUploadToAnotherOrdersGroup() {
        var file = new MockMultipartFile(
            "file", "test.jpg", "image/jpeg", new byte[]{1}
        );

        when(sql.selectMap(contains("FROM dbo.attachment_groups WITH"), anyList()))
            .thenReturn(List.of());

        assertThrows(AccessDeniedException.class,
            () -> service.upload(auth, 100L, 200L, 400L, file, requestId));

        verifyNoInteractions(attachments);
    }

    // 担当者によるファイル登録時に登録者と作業日を保存する
    @Test
    void uploadRecordsAccountAndWorkDate() {
        var file = new MockMultipartFile(
            "file", "test.jpg", "image/jpeg", new byte[]{1}
        );

        when(sql.selectMap(contains("FROM dbo.attachment_groups WITH"), anyList()))
            .thenReturn(List.of(Map.of("attachmentGroupId", 400L)));

        when(attachments.upload("ORDER", 100L, 400L, List.of(file)))
            .thenReturn(List.of(500L));

        assertEquals(500L,
            service.upload(auth, 100L, 200L, 400L, file, requestId));

        verify(sql).updateRequired(
            contains("UPDATE dbo.attachments"),
            eq(List.of(
                "staff@example.test",
                Date.valueOf("2026-12-23"),
                requestId.toString(),
                500L
            )),
            anyString()
        );
    }

    // 同じ登録要求を再送しても重複保存しない
    @Test
    void repeatedUploadReturnsExistingId() {
        var file = new MockMultipartFile(
            "file", "test.jpg", "image/jpeg", new byte[]{1}
        );

        when(sql.selectMap(
                contains("FROM dbo.attachment_groups WITH"), anyList()))
            .thenReturn(List.of(Map.of("attachmentGroupId", 400L)));

        when(sql.selectMap(
                contains("WHERE upload_request_id = ?"), anyList()))
            .thenReturn(List.of(Map.of(
                "attachmentId", 500L,
                "attachmentGroupId", 400L,
                "uploadedBy", "staff@example.test",
                "originalName", "test.jpg",
                "fileSize", 1L,
                "workDate", "2026-12-23",
                "uploadIndex", 0,
                "state", 0
            )));

        assertEquals(500L,
            service.upload(auth, 100L, 200L, 400L, file, requestId));

        verifyNoInteractions(attachments);
    }

    // 本人のファイルは削除できる
    @Test
    void employeeCanDeleteOwnFile() {
        when(sql.selectMap(
                contains("FROM dbo.attachments a WITH"), anyList()))
            .thenReturn(List.of(Map.of(
                "uploadedBy", "staff@example.test",
                "workDate", "2026-12-23"
            )));

        service.deleteFile(auth, 100L, 200L, 500L);

        verify(attachments).deleteFile(500L);
    }

    // 他の担当者のファイルは削除できない
    @Test
    void employeeCannotDeleteAnotherEmployeesFile() {
        when(sql.selectMap(
                contains("FROM dbo.attachments a WITH"), anyList()))
            .thenReturn(List.of(Map.of(
                "uploadedBy", "other@example.test",
                "workDate", "2026-12-23"
            )));

        assertThrows(AccessDeniedException.class,
            () -> service.deleteFile(auth, 100L, 200L, 500L));

        verifyNoInteractions(attachments);
    }

    // 過去の作業日のファイルは削除できない
    @Test
    void employeeCannotDeletePreviousWorkDateFile() {
        when(sql.selectMap(
                contains("FROM dbo.attachments a WITH"), anyList()))
            .thenReturn(List.of(Map.of(
                "uploadedBy", "staff@example.test",
                "workDate", "2026-12-22"
            )));

        assertThrows(AccessDeniedException.class,
            () -> service.deleteFile(auth, 100L, 200L, 500L));

        verifyNoInteractions(attachments);
    }

    // 結果報告後は自分のファイルも削除できない
    @Test
    void employeeCannotDeleteAfterReporting() {
        when(sql.selectMap(
                contains("FROM dbo.order_work_results"), anyList()))
            .thenReturn(List.of(Map.of(
                "resultType", "COMPLETED"
            )));

        assertThrows(BusinessException.class,
            () -> service.deleteFile(auth, 100L, 200L, 500L));

        verifyNoInteractions(attachments);
    }
}