package com.cshlands.perler_beads.api.user;

import org.springframework.http.HttpStatus;

import com.cshlands.perler_beads.api.common.exception.ErrorCode;

enum UserErrorCode implements ErrorCode {

    USER_CODE_INVALID(HttpStatus.BAD_REQUEST, "验证码错误或已过期"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "用户不存在"),
    USER_FOLLOW_SELF(HttpStatus.BAD_REQUEST, "不能关注或取关自己");

    private final HttpStatus status;
    private final String message;

    UserErrorCode(HttpStatus status, String message) {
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
