package com.cshlands.perler_beads.api.common.exception;

import org.springframework.http.HttpStatus;

/**
 * 业务错误码。
 * <p>
 * 每个模块在自己的包里定义一个实现本接口的枚举（如 {@code pattern.PatternErrorCode}），
 * common 不需要知道各模块有哪些错误。枚举常量名就是返回给前端的 {@code code}，
 * 所以不同模块的常量名要带模块前缀，避免重名。
 */
public interface ErrorCode {

    /** 枚举常量名，作为响应里的 {@code code} 字段。 */
    String name();

    /** 对应的 HTTP 状态码。 */
    HttpStatus status();

    /** 默认提示语，抛异常时可以用更具体的 detail 覆盖。 */
    String message();
}
