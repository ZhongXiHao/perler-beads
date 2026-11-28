package com.cshlands.perler_beads.api.pattern;

import java.util.List;

record ColorUsageVO(
        int beadCount,
        List<ColorUsageItem> items
) {
}

record ColorUsageItem(
        int colorId,
        String code,
        String hex,
        int count,
        int purchase
) {
    static ColorUsageItem from(ColorVO color, int count, int purchase) {
        return new ColorUsageItem(color.id(), color.code(), color.hex(), count, purchase);
    }
}
