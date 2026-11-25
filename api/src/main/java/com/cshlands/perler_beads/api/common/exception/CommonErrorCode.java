package com.cshlands.perler_beads.api.common.exception;

import org.springframework.http.HttpStatus;

/**
 * 不属于任何模块的通用错误。
 */
public enum CommonErrorCode implements ErrorCode {

    BAD_REQUEST(HttpStatus.BAD_REQUEST, "请求参数错误"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "请先登录"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "没有权限"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "资源不存在"),
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "操作太频繁，请稍后再试"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "服务器开小差了，请稍后再试");

    private final HttpStatus status;
    private final String message;

    CommonErrorCode(HttpStatus status, String message) {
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
