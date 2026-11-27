package com.cshlands.perler_beads.api.common.mybatis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 通过真实的 MyBatis + MySQL 跑一遍枚举写入和读出，确认 default-enum-type-handler 生效。
 * 用 {@code SELECT #{参数}} 回显：参数写入时走 code()，结果读出时按编码找回枚举。
 */
@SpringBootTest
class CodeEnumTypeHandlerTest {

    enum Size implements CodeEnum {
        SMALL(1), LARGE(2);

        private final int code;

        Size(int code) {
            this.code = code;
        }

        @Override
        public int code() {
            return code;
        }
    }

    enum NotCodeEnum { A }

    enum DuplicateCode implements CodeEnum {
        A, B;

        @Override
        public int code() {
            return 1;
        }
    }

    interface EchoMapper {

        @Select("SELECT #{value}")
        Size echo(@Param("value") Size value);

        @Select("SELECT #{value} + 0")
        Integer storedCode(@Param("value") Size value);

        @Select("SELECT ${code}")
        Size read(@Param("code") String code);
    }

    @Autowired
    private SqlSessionTemplate sqlSession;

    @BeforeAll
    static void registerMapper(@Autowired SqlSessionFactory factory) {
        if (!factory.getConfiguration().hasMapper(EchoMapper.class)) {
            factory.getConfiguration().addMapper(EchoMapper.class);
        }
    }

    @Test
    void defaultEnumHandlerIsCodeEnumTypeHandler(@Autowired SqlSessionFactory factory) {
        assertThat(factory.getConfiguration().getTypeHandlerRegistry().getTypeHandler(Size.class))
                .isInstanceOf(CodeEnumTypeHandler.class);
    }

    @Test
    void writesCodeNotOrdinalOrName() {
        // LARGE 的 ordinal 是 1、名字是 "LARGE"，编码是 2
        assertThat(mapper().storedCode(Size.LARGE)).isEqualTo(2);
    }

    @Test
    void roundTrip() {
        assertThat(mapper().echo(Size.SMALL)).isEqualTo(Size.SMALL);
        assertThat(mapper().echo(Size.LARGE)).isEqualTo(Size.LARGE);
    }

    @Test
    void nullStaysNull() {
        assertThat(mapper().read("NULL")).isNull();
    }

    @Test
    void unknownCodeFailsLoudly() {
        assertThatThrownBy(() -> mapper().read("7"))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause().hasMessageContaining("没有编码为 7 的常量");
    }

    @Test
    void enumWithoutCodeEnumIsRejected() {
        assertThatThrownBy(() -> new CodeEnumTypeHandler(NotCodeEnum.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("必须实现 CodeEnum");
    }

    @Test
    void duplicateCodesAreRejected() {
        assertThatThrownBy(() -> new CodeEnumTypeHandler<>(DuplicateCode.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("编码重复");
    }

    private EchoMapper mapper() {
        return sqlSession.getMapper(EchoMapper.class);
    }
}
