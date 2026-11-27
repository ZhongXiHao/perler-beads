package com.cshlands.perler_beads.api.pattern;


record UpdatePattern(
        Long userId,
        String title,
        Integer width,
        Integer height,
        BeadSize beadSize,
        String brand,
        PatternStyle style,
        Integer version,
        Integer beadCount,
        Integer colorCount
) {

    static UpdatePattern fromRequest(UpdatePatternRequest request, Long userId, int beadCount, int colorCount) {
        return new UpdatePattern(
                userId,
                request.title(),
                request.width(),
                request.height(),
                request.beadSize(),
                request.brand(),
                request.style(),
                request.version(),
                beadCount,
                colorCount
        );
    }
}
