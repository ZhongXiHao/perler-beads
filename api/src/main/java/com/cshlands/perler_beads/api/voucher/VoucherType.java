package com.cshlands.perler_beads.api.voucher;

import com.cshlands.perler_beads.api.common.mybatis.CodeEnum;

enum VoucherType implements CodeEnum {
    NORMAL(0),
    SECKILL(1);
    private final int code;

    VoucherType(int code) {
        this.code = code;
    }

    @Override
    public int code() {
        return code;
    }
}
