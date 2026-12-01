package com.cshlands.perler_beads.api.post;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

record NewCommentRequest(
        @NotBlank(message = "评论内容不能为空")
        @Size(max = 512, message = "评论内容不能超过 512 个字")
        String content
) {
    NewCommentRequest {
        // 去掉首尾空白再校验长度、入库
        content = content == null ? null : content.strip();
    }
}
