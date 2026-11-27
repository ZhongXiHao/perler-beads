package com.cshlands.perler_beads.api.pattern;

import lombok.Getter;
import lombok.Setter;

@Getter
class NewPattern {
    @Setter
    private Long id;
    private Long userId;
    private String title;
    private Integer width;
    private Integer height;
    private BeadSize beadSize;
    private String brand;
    private PatternStyle style;
    private Integer beadCount;
    private Integer colorCount;


    static NewPattern fromRequest(NewPatternRequest request, Long userId, int beadCount, int colorCount) {
        NewPattern pattern = new NewPattern();
        pattern.userId = userId;
        pattern.title = request.title();
        pattern.width = request.width();
        pattern.height = request.height();
        pattern.beadSize = request.beadSize();
        pattern.brand = request.brand();
        pattern.style = request.style();
        pattern.beadCount = beadCount;
        pattern.colorCount = colorCount;
        return pattern;
    }
}
