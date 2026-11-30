package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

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
}
