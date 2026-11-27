package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.mybatis.CodeEnum;

/** 图纸风格，对应 pattern.style。第一期只有未分类，以后加风格时在后面追加常量。 */
enum PatternStyle implements CodeEnum {

    UNCATEGORIZED(0);

    private final int code;

    PatternStyle(int code) {
        this.code = code;
    }

    @Override
    public int code() {
        return code;
    }
}
