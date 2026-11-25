package com.cshlands.perler_beads.api.common.exception;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 统一错误响应：HTTP 状态码表示错误类别，body 是 RFC 9457 ProblemDetail，
 * 额外带 {@code code} 字段供前端区分同一状态码下的不同业务错误。
 * <p>
 * 继承 {@link ResponseEntityExceptionHandler}，框架自己的异常（405、415、404 无此路径等）
 * 也会以同样的格式返回。成功响应不包装，Controller 直接返回 DTO。
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** ProblemDetail 扩展字段：业务错误码。 */
    public static final String CODE = "code";
    /** ProblemDetail 扩展字段：参数校验失败的字段列表。 */
    public static final String ERRORS = "errors";

    @ExceptionHandler(BizException.class)
    public ProblemDetail handleBiz(BizException e) {
        ErrorCode code = e.getErrorCode();
        log.debug("业务异常 {}: {}", code.name(), e.getMessage());
        return problem(code, e.getMessage());
    }

    /** 兜底：记录完整堆栈，但不把内部信息返回给前端。 */
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnknown(Exception e) {
        log.error("未处理的异常", e);
        return problem(CommonErrorCode.INTERNAL_ERROR, CommonErrorCode.INTERNAL_ERROR.message());
    }

    /** {@code @Valid @RequestBody} 校验失败：列出每个出错字段。 */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldViolation::of)
                .toList();
        ProblemDetail body = problem(CommonErrorCode.BAD_REQUEST, CommonErrorCode.BAD_REQUEST.message());
        body.setProperty(ERRORS, errors);
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    private static ProblemDetail problem(ErrorCode code, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(code.status(), detail);
        pd.setProperty(CODE, code.name());
        return pd;
    }

    /** 单个字段的校验错误。 */
    public record FieldViolation(String field, String message) {

        static FieldViolation of(FieldError e) {
            return new FieldViolation(e.getField(), e.getDefaultMessage());
        }
    }
}
