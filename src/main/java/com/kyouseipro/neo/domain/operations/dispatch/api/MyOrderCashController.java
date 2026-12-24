package com.kyouseipro.neo.domain.operations.dispatch.api;

import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import com.kyouseipro.neo.domain.business.order.payment.OrderCashCollectionService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
@RequestMapping("/api/my-orders/{orderId}/assignments/{assignmentId}/cash")
public class MyOrderCashController {

    private final OrderCashCollectionService service;

    // 担当伝票の集金状況を取得する
    @GetMapping
    public Map<String, Object> detail(Authentication auth,
            @PathVariable long orderId, @PathVariable long assignmentId) {
        return service.detailAssigned(auth, orderId, assignmentId);
    }

    // 集金実績を登録する
    @PostMapping
    public Map<String, Object> register(Authentication auth,
            @PathVariable long orderId, @PathVariable long assignmentId,
            @RequestBody OrderCashCollectionService.Request request) {
        long id = service.registerAssigned(auth, orderId, assignmentId, request);
        return Map.of("cashCollectionId", id);
    }
}