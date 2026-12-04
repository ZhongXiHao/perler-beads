package com.cshlands.perler_beads.api.pattern;

/** bead_color 的一行，比 ColorVO 多了 brand：加载色卡缓存时按品牌分组要用。 */
record ColorRow(
        Integer id,
        String brand,
        String code,
        String hex,
        Boolean isDark,
        Integer series
) {
}
