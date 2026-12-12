package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import com.cshlands.perler_beads.api.common.page.ScrollQuery;
import com.cshlands.perler_beads.api.common.page.ScrollResult;
import com.cshlands.perler_beads.api.user.UserVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/posts")
@RequiredArgsConstructor
class PostController {
    private final PostService postService;

    /**
     * 发帖。返回 201，Location 指向新帖子，body 是帖子详情。
     */
    @PostMapping
    ResponseEntity<PostVO> create(@Valid @RequestBody NewPostRequest request) {
        PostVO vo = postService.create(request);
        // 基于当前请求地址拼接，会自动带上 context-path（/api）和域名
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(vo.id())
                .toUri();
        return ResponseEntity.created(location).body(vo);
    }

    /** 帖子详情。未删除的帖子所有人可见，已删除 404。 */
    @PublicApi
    @GetMapping("/{id}")
    PostVO get(@PathVariable long id) {
        return postService.getDetail(id);
    }

    /** 软删除。返回 204；不存在或已删除 404，不是作者 403。 */
    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable long id) {
        postService.delete(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * 最新帖子列表，可按类型、作者筛选，按 id 倒序。每一项和帖子详情字段相同。
     * page 从 1 开始，size 默认 20、最大 50，越界时自动规整。
     */
    @PublicApi
    @GetMapping
    PageResult<PostVO> list(@RequestParam(required = false) Integer page,
                            @RequestParam(required = false) Integer size,
                            @RequestParam(required = false) PostType type,
                            @RequestParam(required = false) Long authorId) {
        return postService.list(PageQuery.of(page, size), type, authorId);
    }

    /** 点赞，幂等：已经点过赞也返回 200。帖子不存在或已删除 404。 */
    @PutMapping("/{id}/like")
    LikedVO like(@PathVariable long id) {
        return postService.like(id);
    }

    /** 取消点赞，幂等：没点过赞也返回 200。帖子不存在或已删除 404。 */
    @DeleteMapping("/{id}/like")
    LikedVO unlike(@PathVariable long id) {
        return postService.unlike(id);
    }

    /** 最早点赞的用户，最多 5 个，按点赞时间正序。 */
    @PublicApi
    @GetMapping("/{id}/likes")
    List<UserVO> listLikers(@PathVariable long id) {
        return postService.listLikers(id);
    }

    /**
     * 热门帖子榜，按热门分数倒序，最多 1000 条。每一项和帖子详情字段相同。
     * 路径 /hot 是写死的，Spring 会优先于 /{id} 匹配。分页规则同最新帖子列表。
     */
    @PublicApi
    @GetMapping("/hot")
    PageResult<PostVO> listHotPosts(@RequestParam(required = false) Integer page,
                                    @RequestParam(required = false) Integer size) {
        return postService.getHotPosts(PageQuery.of(page, size));
    }

    /** 关注的人发的帖子，滚动分页：下一页的 max、offset 用上一页返回的 minTime、offset，minTime 为 0 时没有更多。 */
    @GetMapping("/feed")
    ScrollResult<PostVO> feed(
            @RequestParam(required = false) Long max,
            @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestParam(required = false) Integer size
    ) {
        return postService.feed(ScrollQuery.of(max, offset, size));
    }
}
