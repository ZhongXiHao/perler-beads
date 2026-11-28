package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

enum PatternErrorCode implements ErrorCode {
    PATTERN_NOT_FOUND(HttpStatus.NOT_FOUND, "图纸不存在或已删除"),
    PATTERN_FORBIDDEN(HttpStatus.FORBIDDEN, "没有权限执行此操作"),
    PATTERN_VERSION_CONFLICT(HttpStatus.CONFLICT, "版本冲突，请刷新页面"),
    PATTERN_STATUS_INVALID(HttpStatus.CONFLICT, "状态不允许该操作"),
    /** 已发布的图纸不能是空图纸：发布空图纸、或把已发布的图纸保存成空图纸时返回。 */
    PATTERN_EMPTY(HttpStatus.CONFLICT, "空图纸不能发布"),
    PATTERN_GRID_INVALID(HttpStatus.BAD_REQUEST, "grid 数据不合法"),
    PATTERN_PALETTE_INVALID(HttpStatus.BAD_REQUEST, "palette 数据不合法");

    private final HttpStatus status;
    private final String message;

    PatternErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    @Override
    public HttpStatus status() {
        return this.status;
    }

    @Override
    public String message() {
        return this.message;
    }
}
