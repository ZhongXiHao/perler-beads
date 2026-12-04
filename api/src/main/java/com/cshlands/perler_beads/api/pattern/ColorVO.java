package com.cshlands.perler_beads.api.pattern;

record ColorVO(
        Integer id,
        String code,
        String hex,
        Boolean isDark,
        Integer series
) {
    static ColorVO fromRow(ColorRow row) {
        return new ColorVO(row.id(), row.code(), row.hex(), row.isDark(), row.series());
    }
}
