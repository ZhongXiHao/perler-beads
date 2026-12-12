package com.cshlands.perler_beads.api.shop;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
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
}
