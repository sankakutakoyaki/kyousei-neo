package com.kyouseipro.neo.domain.attachment.api;

import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.kyouseipro.neo.common.response.SimpleResponse;
import com.kyouseipro.neo.domain.attachment.application.AssignedAttachmentService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/my-orders/{orderId}/assignments/{assignmentId}/attachments")
public class AssignedAttachmentController {

    private final AssignedAttachmentService service;
    public record NameRequest(String name) {}

    // フォルダ作成
    @PostMapping("/groups")
    public SimpleResponse<Long> createGroup(
            Authentication auth,
            @PathVariable long orderId,
            @PathVariable long assignmentId,
            @RequestBody NameRequest request) {
        long id = service.createGroup(
            auth, orderId, assignmentId, request.name()
        );
        return SimpleResponse.ok("フォルダを作成しました。", id);
    }

    // ファイル追加
    @PostMapping(value = "/groups/{groupId}/files",
        consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SimpleResponse<Long> upload(
            Authentication auth,
            @PathVariable long orderId,
            @PathVariable long assignmentId,
            @PathVariable long groupId,
            @RequestParam("file") MultipartFile file,
            @RequestParam("requestId") UUID requestId) {
        long id = service.upload(
            auth, orderId, assignmentId, groupId, file, requestId
        );
        return SimpleResponse.ok("ファイルを保存しました。", id);
    }

    // 自分が登録したファイルを削除する
    @DeleteMapping("/files/{fileId}")
    public SimpleResponse<Void> deleteFile(
            Authentication auth,
            @PathVariable long orderId,
            @PathVariable long assignmentId,
            @PathVariable long fileId) {
        service.deleteFile(auth, orderId, assignmentId, fileId);
        return SimpleResponse.ok("ファイルを削除しました。", null);
    }

    // 担当伝票の添付操作権限を取得する
    @GetMapping("/permissions")
    public SimpleResponse<AssignedAttachmentService.Permissions> permissions(
            Authentication auth,
            @PathVariable long orderId,
            @PathVariable long assignmentId) {

        return SimpleResponse.ok(
            "取得しました。",
            service.permissions(auth, orderId, assignmentId)
        );
    }
}