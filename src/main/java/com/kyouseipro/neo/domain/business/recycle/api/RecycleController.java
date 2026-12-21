package com.kyouseipro.neo.domain.business.recycle.api;

import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import com.kyouseipro.neo.common.combo.entity.ComboDto;
import com.kyouseipro.neo.domain.business.recycle.application.RecycleService;

import lombok.RequiredArgsConstructor;

@Controller
@RequiredArgsConstructor
@RequestMapping("/api/recycle")
public class RecycleController {
    private final RecycleService recycleService;

    @GetMapping("/item/combo")
    @ResponseBody
    public List<ComboDto> itemCombo() {
        return recycleService.findItemCombo();
    }

    @GetMapping("/maker/combo")
    @ResponseBody
    public List<ComboDto> makerCombo() {
        return recycleService.findMakerCombo();
    }

    // メーカー・品目からリサイクル料金を取得する
    @GetMapping("/price")
    @ResponseBody
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> price(
        @RequestParam("makerId") int makerId,
        @RequestParam("itemId") int itemId
    ) {
        return Map.of("data", recycleService.findPrice(makerId, itemId));
    }
}
