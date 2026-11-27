package com.cshlands.perler_beads.api.common.mybatis;

/**
 * 存进数据库的枚举都要实现这个接口，库里存 {@link #code()}，不存 ordinal 也不存名字。
 * <p>
 * 编码写死在每个常量上，调整常量顺序、在中间插入新常量都不影响已有数据。
 * 接口（JSON）里用的是枚举名，由 Jackson 默认处理，与编码无关。
 */
public interface CodeEnum {

    /** 存进数据库的编码，同一个枚举内不能重复。 */
    int code();
}
