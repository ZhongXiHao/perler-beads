package com.cshlands.perler_beads.api.shop;

import com.cshlands.perler_beads.api.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

enum ShopErrorCode implements ErrorCode {
    SHOP_NOT_FOUND(HttpStatus.NOT_FOUND, "店铺不存在"),
    SHOP_FORBIDDEN(HttpStatus.FORBIDDEN, "没有权限管理该店铺"),
    SHOP_IMAGES_INVALID(HttpStatus.BAD_REQUEST, "图片地址不合法或重复");

    private final HttpStatus status;
    private final String message;

    ShopErrorCode(HttpStatus status, String message) {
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
