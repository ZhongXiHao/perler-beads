package com.cshlands.perler_beads.api.common.exception;

/**
 * 业务异常：由 {@link GlobalExceptionHandler} 转成对应 HTTP 状态码的 ProblemDetail。
 * <p>
 * 用法：
 * <pre>{@code
 * throw new BizException(PatternErrorCode.PATTERN_NOT_FOUND);
 * throw new BizException(CommonErrorCode.BAD_REQUEST, "grid 长度应为 " + width * height);
 * }</pre>
 * 不填充堆栈：业务异常是预期内的分支，堆栈没有排查价值，还会拖慢高频接口（如秒杀）。
 */
public class BizException extends RuntimeException {

    private final ErrorCode errorCode;

    public BizException(ErrorCode errorCode) {
        this(errorCode, errorCode.message());
    }

    public BizException(ErrorCode errorCode, String detail) {
        super(detail, null, false, false);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
