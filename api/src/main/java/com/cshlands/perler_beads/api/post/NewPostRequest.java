package com.cshlands.perler_beads.api.post;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 发帖请求。这里只放注解能表达的规则（必填、长度、张数上限）；
 * 和类型相关的规则（哪个字段必填 / 不能传、最少几张图）见 {@link PostType}，在 Service 里检查。
 */
record NewPostRequest(
        @NotNull(message = "帖子类型不能为空")
        PostType type,

        @NotBlank(message = "标题不能为空")
        @Size(max = 64, message = "标题不能超过 64 个字")
        String title,

        @Size(max = 2048, message = "正文不能超过 2048 个字")
        String content,

        @Size(max = 9, message = "最多 9 张图片")
        List<@NotBlank(message = "图片地址不能为空") String> images,

        Long patternId,
        Long shopId
) {
    NewPostRequest {
        // 标题去掉首尾空白再校验长度、入库；正文保留用户的排版
        title = title == null ? null : title.strip();
        // 可选字段补默认值，后面的代码不用判空
        content = content == null ? "" : content;
        // 不用 List.copyOf：它遇到 null 元素直接抛 NPE，Jackson 会把它变成没有 code 的 400，
        // 前端就看不到是哪张图片出了问题；保留 null 让上面的 @NotBlank 给出字段级的错误
        images = images == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(images));
    }
}
