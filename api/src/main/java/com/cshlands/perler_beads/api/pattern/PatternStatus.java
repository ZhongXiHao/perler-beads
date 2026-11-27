package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.mybatis.CodeEnum;

/** 图纸状态，对应 pattern.status。 */
enum PatternStatus implements CodeEnum {

    /** 草稿：只有作者可见 */
    DRAFT(0),
    /** 已发布：所有人可见 */
    PUBLISHED(1),
    /** 已下架：只有作者可见，不能再发布 */
    OFF_SHELF(2);

    private final int code;

    PatternStatus(int code) {
        this.code = code;
    }

    @Override
    public int code() {
        return code;
    }
}
