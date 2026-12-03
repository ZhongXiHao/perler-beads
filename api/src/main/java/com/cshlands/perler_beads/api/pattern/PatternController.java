package com.cshlands.perler_beads.api.pattern;

import java.net.URI;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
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

    /**
     * 我的图纸：含草稿和平台下架，可按 status 筛选，按更新时间倒序。
     * page 从 1 开始，size 默认 20、最大 50，越界时自动规整。
     * 路径 /mine 是写死的，Spring 会优先于 /{id} 匹配，两者不冲突。
     */
    @GetMapping("/mine")
    PageResult<PatternSummaryVO> listMine(@RequestParam(required = false) Integer page,
                                          @RequestParam(required = false) Integer size,
                                          @RequestParam(required = false) PatternStatus status) {
        return patternService.listMine(PageQuery.of(page, size), status);
    }

    /** 公开图纸列表：只含已发布，按首次发布时间倒序，带作者信息。分页规则同「我的图纸」。 */
    @PublicApi
    @GetMapping
    PageResult<PatternListItemVO> listPublished(@RequestParam(required = false) Integer page,
                                                @RequestParam(required = false) Integer size) {
        return patternService.listPublished(PageQuery.of(page, size));
    }

    /** 热门图纸榜：按热门分数倒序，格式同公开列表。分页规则同「我的图纸」。 */
    @PublicApi
    @GetMapping("/hot")
    PageResult<PatternListItemVO> listHot(@RequestParam(required = false) Integer page,
                                          @RequestParam(required = false) Integer size) {
        return patternService.getHotPatterns(PageQuery.of(page, size));
    }

    /** 收藏图纸：返回收藏状态和收藏数。已收藏时幂等返回 200。 */
    @PutMapping("/{id}/favorite")
    FavoritesVO favorite(@PathVariable long id) {
        return patternService.favorite(id);
    }

    /** 取消收藏图纸：返回收藏状态和收藏数。未收藏时幂等返回 200。 */
    @DeleteMapping("/{id}/favorite")
    FavoritesVO unfavorite(@PathVariable long id) {
        return patternService.unfavorite(id);
    }

    /** 收藏列表：按收藏时间倒序。分页规则同「我的图纸」。 */
    @GetMapping("/favorites")
    PageResult<PatternFavoriteVO> listFavorites(@RequestParam(required = false) Integer page,
                                                @RequestParam(required = false) Integer size) {
        return patternService.listFavorites(PageQuery.of(page, size));
    }
}
