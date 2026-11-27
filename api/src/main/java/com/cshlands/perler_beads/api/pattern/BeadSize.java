package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.mybatis.CodeEnum;

/** 豆子规格，对应 pattern.bead_size。 */
enum BeadSize implements CodeEnum {

    /** 迷你豆 2.6mm */
    MINI(1),
    /** 标准豆 5mm */
    STANDARD(2);

    private final int code;

    BeadSize(int code) {
        this.code = code;
    }

    @Override
    public int code() {
        return code;
    }
}
