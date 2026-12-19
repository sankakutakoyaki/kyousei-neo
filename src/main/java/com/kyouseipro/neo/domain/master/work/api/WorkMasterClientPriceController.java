package com.kyouseipro.neo.domain.master.work.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import com.kyouseipro.neo.common.exception.BusinessException;
import com.kyouseipro.neo.common.response.SimpleResponse;
import com.kyouseipro.neo.domain.corporation.api.office.OwnOfficeContextService;
import com.kyouseipro.neo.domain.master.work.application.WorkMasterClientPriceService;
import com.kyouseipro.neo.domain.master.work.application.WorkMasterClientPriceService.PriceRow;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/master/client-prices")
@PreAuthorize("hasAnyAuthority('APPROLE_admin', 'APPROLE_master')")
public class WorkMasterClientPriceController {

    private final WorkMasterClientPriceService service;
    private final OwnOfficeContextService context;

    public record SaveRequest(
        Integer clientCompanyId,
        LocalDate effectiveFrom,
        List<PriceRow> rows
    ) {}

    // 荷主コンボボックス用
    @GetMapping("/clients")
    public List<Map<String, Object>> clients() {
        return service.findClients();
    }

    // 荷主別請求単価一覧
    @GetMapping
    public List<Map<String, Object>> find(
            @RequestParam int clientCompanyId,
            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate effectiveFrom) {

        return service.find(clientCompanyId, effectiveFrom);
    }

    // 荷主別単価の一括保存
    @PostMapping
    public SimpleResponse<Integer> save(
            Authentication auth,
            @RequestBody SaveRequest req) {

        if (req == null || req.clientCompanyId() == null) {
            throw new BusinessException("荷主を選択してください。");
        }

        String editor = context.getAccount(auth);

        int count = service.save(
            req.clientCompanyId(),
            req.effectiveFrom(),
            req.rows(),
            editor
        );

        return SimpleResponse.ok("単価を保存しました。", count);
    }
}