package com.cshlands.perler_beads.api.pattern;

import java.net.URI;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/patterns")
@RequiredArgsConstructor
class PatternController {
    private final PatternService patternService;

    @PublicApi
    @GetMapping("/{id}")
    PatternVO get(@PathVariable long id) {
        return patternService.getDetail(id);
    }

    /**
     * 新建图纸（草稿）。返回 201，Location 指向新图纸，body 是图纸详情。
     */
    @PostMapping
    ResponseEntity<PatternVO> create(@Valid @RequestBody NewPatternRequest request) {
        PatternVO vo = patternService.create(request);
        // 基于当前请求地址拼接，会自动带上 context-path（/api）和域名
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(vo.id())
                .toUri();
        return ResponseEntity.created(location).body(vo);
    }

    /**
     * 更新图纸。返回 200，body 是更新后的图纸详情。
     */
    @PutMapping("/{id}")
    PatternVO update(@PathVariable long id, @Valid @RequestBody UpdatePatternRequest request) {
        return patternService.update(id, request);
    }

    /** 发布：DRAFT → PUBLISHED。已发布时幂等返回 200。 */
    @PostMapping("/{id}/publish")
    PatternVO publish(@PathVariable long id) {
        return patternService.publish(id);
    }

    /** 作者撤回：PUBLISHED → DRAFT。已是草稿时幂等返回 200。 */
    @PostMapping("/{id}/unpublish")
    PatternVO unpublish(@PathVariable long id) {
        return patternService.unpublish(id);
    }

    /** 软删除。返回 204；已删除或看不到时 404，别人已发布的图纸 403。 */
    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable long id) {
        patternService.delete(id);
        return ResponseEntity.noContent().build();
    }

    /** 用色统计和采购清单（多备 5%），可见性同图纸详情。 */
    @PublicApi
    @GetMapping("/{id}/colors")
    ColorUsageVO getColorUsage(@PathVariable long id) {
        return patternService.getColorUsage(id);
    }
}
