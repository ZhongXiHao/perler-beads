package com.cshlands.perler_beads.api.shop;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/shops")
class ShopController {
    private final ShopService shopService;

    @PublicApi
    @GetMapping("/{id}")
    ShopVO get(@PathVariable long id) {
        return shopService.get(id);
    }

    @PublicApi
    @GetMapping("/nearby")
    PageResult<ShopDistanceVO> getNearby(
            @RequestParam double x,
            @RequestParam double y,
            @RequestParam(required = false) Integer radius,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size
    ) {
        return shopService.getNearby(x, y, radius, PageQuery.of(page, size));
    }
}
