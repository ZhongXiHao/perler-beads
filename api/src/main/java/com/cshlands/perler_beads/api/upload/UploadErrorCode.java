package com.cshlands.perler_beads.api.upload;

import com.cshlands.perler_beads.api.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 上传模块的错误码。文件超过大小限制时，请求在进 Controller 之前就被框架拒绝，返回 413，没有业务错误码。
 */
enum UploadErrorCode implements ErrorCode {
    UPLOAD_FILE_INVALID(HttpStatus.BAD_REQUEST, "上传的文件不是 JPEG / PNG / WebP");

    private final HttpStatus status;
    private final String message;

    UploadErrorCode(HttpStatus status, String message) {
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
