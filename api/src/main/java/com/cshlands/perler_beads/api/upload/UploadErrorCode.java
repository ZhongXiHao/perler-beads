package com.cshlands.perler_beads.api.upload;

import com.cshlands.perler_beads.api.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 上传模块的错误码。上传接口（POST /uploads/images）排在帖子核心接口之后做，先把错误码放到它自己的模块里。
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
