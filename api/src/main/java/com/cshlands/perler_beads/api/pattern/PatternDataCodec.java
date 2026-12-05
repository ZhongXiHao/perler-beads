package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.cache.CacheCodec;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * 内容缓存 cache:pattern:data:{id} 的二进制编码（缓存规范决定 5）：
 * <pre>
 * [版本 1B][gridFormat 1B][palette 长度 n 1B][palette 每个色号 id 4B × n][grid：剩下的全部字节]
 * </pre>
 * 比 JSON + Base64 小约四分之一，也省一次 Base64 解码。单字节的字段都按无符号读（{@code & 0xFF}），
 * 所以 gridFormat、palette 长度最大 255。
 * <p>
 * 解码发现不对（版本号不同、长度不够）直接抛异常，CacheClient 会当作没命中、查库后覆盖。
 * 改了格式就把 VERSION 加 1，旧缓存会这样被自然替换。
 */
final class PatternDataCodec implements CacheCodec<PatternData> {
    static final PatternDataCodec INSTANCE = new PatternDataCodec();   // 无状态，一个就够
    private static final byte VERSION = 1;

    /** 超出单字节范围时抛 IllegalArgumentException（不能截断：截断后的数据能解码成功，内容却是错的）。 */
    @Override
    public byte[] encode(PatternData d) {
        int gridFormat = d.gridFormat();
        int n = d.palette().size();
        byte[] grid = d.grid();
        if (gridFormat < 0 || gridFormat > 255) {
            throw new IllegalArgumentException("gridFormat 超出范围：" + gridFormat);
        }
        if (n > 255) {
            throw new IllegalArgumentException("palette 长度超出范围：" + n);
        }

        ByteBuffer buf = ByteBuffer.allocate(3 + 4 * n + grid.length);
        buf.put(VERSION);
        buf.put((byte) gridFormat);
        buf.put((byte) n);
        for (int i = 0; i < n; i++) {
            buf.putInt(d.palette().get(i));
        }
        buf.put(grid);
        return buf.array();
    }

    /** 版本号不同、长度不够时抛 IllegalStateException，由 CacheClient 当作没命中。 */
    @Override
    public PatternData decode(byte[] bytes) {
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        byte version = buf.get();
        if (version != VERSION) {
            throw new IllegalStateException("不支持的 PatternData 缓存版本：" + version);
        }
        if (buf.remaining() < 2) {   // gridFormat + palette 长度
            throw new IllegalStateException("PatternData 缓存数据长度不足");
        }

        int gridFormat = buf.get() & 0xFF;
        int n = buf.get() & 0xFF;
        // 上面两个字节已经读过了，这里只剩 palette 和 grid；grid 可以只有 1 格（1×1 的图纸）
        if (buf.remaining() < 4 * n) {
            throw new IllegalStateException("PatternData 缓存数据长度不足");
        }
        List<Integer> palette = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            palette.add(buf.getInt());
        }
        byte[] grid = new byte[buf.remaining()];
        buf.get(grid);
        return new PatternData(gridFormat, palette, grid);
    }
}
