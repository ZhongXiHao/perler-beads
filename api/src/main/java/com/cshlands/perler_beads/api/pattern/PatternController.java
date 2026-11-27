package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/patterns")
class PatternController {
    @PublicApi
    @GetMapping("/{id}")
    PatternVO get(@PathVariable long id) {
        return null;
    }

    @PostMapping
    PatternVO create(@RequestBody PatternVO pattern) {
        return null;
    }
}
