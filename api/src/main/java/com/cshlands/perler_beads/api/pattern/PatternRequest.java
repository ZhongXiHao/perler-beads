package com.cshlands.perler_beads.api.pattern;

import java.util.List;

/** 新建和保存图纸共有的内容字段，供 validateGrid 等共用逻辑使用。 */
interface PatternRequest {
    String title();

    Integer width();

    Integer height();

    BeadSize beadSize();

    String brand();

    PatternStyle style();

    List<Integer> palette();

    byte[] grid();
}
