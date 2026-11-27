package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/bead-colors")
@RequiredArgsConstructor
class ColorController {
    private final ColorService colorService;

    @PublicApi
    @GetMapping
    List<ColorVO> getColors(
            @RequestParam String brand,
            @RequestParam(required = false) Integer series
    ) {
        return colorService.getColors(brand, series);
    }
}
