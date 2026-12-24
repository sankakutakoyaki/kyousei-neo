package com.kyouseipro.neo.domain.business.order.outcome;

import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import com.kyouseipro.neo.common.response.SimpleResponse;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/order-outcomes/{orderId}/reopen")
public class OrderOutcomeReopenController {

    private final OrderOutcomeReopenService service;

    // 結果取消権限を取得する
    @GetMapping
    public Map<String, Object> permissions(Authentication auth, @PathVariable long orderId) {
        return Map.of("allowed", service.canReopen(auth, orderId));
    }

    // 精算待ちを解除する
    @PostMapping
    public SimpleResponse<Void> reopen(Authentication auth, @PathVariable long orderId,
            @RequestBody OrderOutcomeReopenService.Request request) {
        service.reopen(auth, orderId, request);
        return SimpleResponse.ok("作業結果を取り消しました。", null);
    }
}