package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

enum PostErrorCode implements ErrorCode {
    POST_NOT_FOUND(HttpStatus.NOT_FOUND, "帖子不存在或已删除"),
    POST_FORBIDDEN(HttpStatus.FORBIDDEN, "没有权限操作该帖子"),
    POST_FIELDS_INVALID(HttpStatus.BAD_REQUEST, "帖子字段不符合规则"),
    POST_PATTERN_INVALID(HttpStatus.BAD_REQUEST, "引用的图纸不存在或不可见"),
    POST_SHOP_INVALID(HttpStatus.BAD_REQUEST, "引用的店铺不存在"),
    POST_IMAGES_INVALID(HttpStatus.BAD_REQUEST, "图片 URL 不合法"),
    COMMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "评论不存在或已删除"),
    COMMENT_FORBIDDEN(HttpStatus.FORBIDDEN, "没有权限操作该评论");

    private final HttpStatus status;
    private final String message;

    PostErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String message() {
        return message;
    }
}
