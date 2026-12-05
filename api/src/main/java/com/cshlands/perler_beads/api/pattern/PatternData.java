package com.cshlands.perler_beads.api.pattern;

import java.util.List;

/**
 * 图纸内容：palette（已解析的色号 id，按顺序）和 grid，缓存在 cache:pattern:data:{id}，编码见 {@link PatternDataCodec}。
 * <p>
 * 有 byte[] 字段：record 自动生成的 equals / hashCode 比较的是数组引用，测试里要逐个字段比较（数组用 containsExactly）。
 */
record PatternData(
        int gridFormat,
        List<Integer> palette,
        byte[] grid
) {
}
