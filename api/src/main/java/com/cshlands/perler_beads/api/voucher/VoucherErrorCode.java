package com.cshlands.perler_beads.api.voucher;

import com.cshlands.perler_beads.api.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

enum VoucherErrorCode implements ErrorCode {
    VOUCHER_NOT_FOUND(HttpStatus.NOT_FOUND, "券不存在或已下架"),
    VOUCHER_FIELDS_INVALID(HttpStatus.BAD_REQUEST, "优惠券信息不符合规则"),
    VOUCHER_TYPE_MISMATCH(HttpStatus.BAD_REQUEST, "该券不支持这种购买方式"),
    SECKILL_NOT_STARTED(HttpStatus.CONFLICT, "秒杀还没开始"),
    SECKILL_ENDED(HttpStatus.CONFLICT, "秒杀已结束"),
    SECKILL_SOLD_OUT(HttpStatus.CONFLICT, "已抢完"),
    SECKILL_ALREADY_ORDERED(HttpStatus.CONFLICT, "已经抢过");

    private final HttpStatus status;
    private final String message;

    VoucherErrorCode(HttpStatus status, String message) {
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
