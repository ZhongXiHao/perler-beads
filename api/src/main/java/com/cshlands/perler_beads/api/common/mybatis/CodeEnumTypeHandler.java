package com.cshlands.perler_beads.api.common.mybatis;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/**
 * 通用枚举转换：写库存 {@link CodeEnum#code()}，读库按编码找回枚举常量。
 * <p>
 * 在 application.yaml 里设为 {@code mybatis.configuration.default-enum-type-handler}，
 * 所有枚举字段自动使用，不用每个枚举写一个 TypeHandler。MyBatis 第一次遇到某个枚举类型时，
 * 用该枚举的 Class 调用构造器创建一个实例。
 * <p>
 * 没实现 {@link CodeEnum} 的枚举、编码重复的枚举在创建时直接报错，尽早暴露问题，
 * 不会悄悄退回按 ordinal 或名字存储。
 */
public class CodeEnumTypeHandler<E extends Enum<E> & CodeEnum> extends BaseTypeHandler<E> {

    private final Class<E> type;
    private final Map<Integer, E> byCode = new HashMap<>();

    public CodeEnumTypeHandler(Class<E> type) {
        if (type == null) {
            throw new IllegalArgumentException("枚举类型不能为空");
        }
        if (!CodeEnum.class.isAssignableFrom(type)) {
            throw new IllegalArgumentException(type.getName() + " 要存进数据库，必须实现 CodeEnum");
        }
        this.type = type;
        for (E constant : type.getEnumConstants()) {
            E previous = byCode.put(constant.code(), constant);
            if (previous != null) {
                throw new IllegalArgumentException(type.getName() + " 的编码重复：" + previous + " 和 " + constant
                        + " 都是 " + constant.code());
            }
        }
    }

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, E parameter, JdbcType jdbcType) throws SQLException {
        ps.setInt(i, parameter.code());
    }

    @Override
    public E getNullableResult(ResultSet rs, String columnName) throws SQLException {
        int code = rs.getInt(columnName);
        return rs.wasNull() ? null : fromCode(code);
    }

    @Override
    public E getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        int code = rs.getInt(columnIndex);
        return rs.wasNull() ? null : fromCode(code);
    }

    @Override
    public E getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        int code = cs.getInt(columnIndex);
        return cs.wasNull() ? null : fromCode(code);
    }

    private E fromCode(int code) {
        E constant = byCode.get(code);
        if (constant == null) {
            // 库里出现了枚举里没有的编码，说明数据或代码有一边错了，不能当成 null 吞掉
            throw new IllegalStateException(type.getName() + " 没有编码为 " + code + " 的常量");
        }
        return constant;
    }
}
