package com.cshlands.perler_beads.api.common.cache;

import tools.jackson.databind.json.JsonMapper;

/**
 * 缓存值和字节之间的编解码。{@link CacheClient} 只存取字节，不关心格式：元数据用 JSON，grid 用自定义的二进制格式。
 * <p>
 * encode 不能返回空数组：长度为 0 的值是 CacheClient 的空值标记。
 */
public interface CacheCodec<T> {
    byte[] encode(T value);

    /** 数据不合法时抛 RuntimeException，CacheClient 会当作没命中、重新加载并覆盖。 */
    T decode(byte[] bytes);

    /**
     * 用 JSON 编解码。type 由调用方传入具体的类，Jackson 才知道要构造什么（泛型在运行时被擦除，通用代码自己拿不到）。
     * Jackson 3 的异常都是非受检的，不用 try/catch。
     */
    static <T> CacheCodec<T> json(JsonMapper mapper, Class<T> type) {
        return new CacheCodec<>() {
            @Override
            public byte[] encode(T value) {
                return mapper.writeValueAsBytes(value);
            }

            @Override
            public T decode(byte[] bytes) {
                return mapper.readValue(bytes, type);
            }
        };
    }
}
