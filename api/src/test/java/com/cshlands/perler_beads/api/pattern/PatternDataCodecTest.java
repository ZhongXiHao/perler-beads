package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * PatternDataCodec（单元测试，不启动 Spring）：编码再解码得到原值，单字节字段按无符号处理，坏数据抛异常。
 * <p>
 * PatternData 里有 byte[]，record 的 equals 比较的是数组引用，所以逐个字段比较。
 */
class PatternDataCodecTest {

    private final PatternDataCodec codec = PatternDataCodec.INSTANCE;

    @Test
    void oneByOnePatternRoundTrips() {
        // 只有 1 格的 grid：长度检查多算两个字节时，这张图纸每次读缓存都解码失败、退回查库
        assertRoundTrip(new PatternData(1, List.of(142), new byte[]{1}));
    }

    @Test
    void layoutMatchesTheDocumentedFormat() {
        byte[] bytes = codec.encode(new PatternData(1, List.of(142, 190), new byte[]{1, 2, 0}));

        assertThat(bytes).containsExactly(
                1,             // 版本
                1,             // gridFormat
                2,             // palette 长度
                0, 0, 0, (byte) 142,
                0, 0, 0, (byte) 190,
                1, 2, 0);      // grid
    }

    @Test
    void largestPaletteAndCellValuesRoundTrip() {
        // 255 色时长度字节是 -1，格子值 255 也是 -1：都要按无符号读
        List<Integer> palette = new ArrayList<>();
        for (int i = 1; i <= 255; i++) {
            palette.add(1_000_000 + i);   // 4 字节的 id
        }
        assertRoundTrip(new PatternData(1, palette, new byte[]{(byte) 255, 0, (byte) 128}));
    }

    @Test
    void gridFormatIsUnsigned() {
        // 库里是 TINYINT UNSIGNED；按有符号读的话 200 会变成 -56
        assertThat(codec.decode(codec.encode(new PatternData(200, List.of(1), new byte[]{1}))).gridFormat()).isEqualTo(200);
    }

    @Test
    void largeGridRoundTrips() {
        byte[] grid = new byte[256 * 256];
        Arrays.fill(grid, (byte) 2);
        assertRoundTrip(new PatternData(1, List.of(1, 2), grid));
    }

    @Test
    void encodeRejectsValuesThatDoNotFitInOneByte() {
        // 截断后能解码成功、内容却是错的，比抛异常更糟；抛异常时 CacheClient 只是不写缓存
        List<Integer> palette = new ArrayList<>();
        for (int i = 1; i <= 256; i++) {
            palette.add(i);
        }
        assertThatThrownBy(() -> codec.encode(new PatternData(1, palette, new byte[]{1})))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.encode(new PatternData(256, List.of(1), new byte[]{1})))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.encode(new PatternData(-1, List.of(1), new byte[]{1})))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void decodeRejectsOtherVersionsAndTruncatedData() {
        assertThatThrownBy(() -> codec.decode(new byte[]{2, 1, 1, 0, 0, 0, 1, 1}))   // 版本 2
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> codec.decode(new byte[]{1, 1}))                      // 缺 palette 长度
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> codec.decode(new byte[]{1, 1, 2, 0, 0, 0, 1, 0, 0})) // palette 只有 1 个半
                .isInstanceOf(IllegalStateException.class);
    }

    private void assertRoundTrip(PatternData original) {
        PatternData decoded = codec.decode(codec.encode(original));

        assertThat(decoded.gridFormat()).isEqualTo(original.gridFormat());
        assertThat(decoded.palette()).containsExactlyElementsOf(original.palette());
        assertThat(decoded.grid()).containsExactly(original.grid());
    }
}
