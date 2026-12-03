package com.local.cicd.webhook;

import com.local.cicd.common.ApiError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 作用域限定在 WebhookController。必须比 M1 的 GlobalExceptionHandler 优先：
 * 后者有 @ExceptionHandler(Exception.class)，而解析器按 advice 顺序取第一个能处理的，
 * 不比较异常继承深度，所以这里显式提到最高优先级。
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = WebhookController.class)
public class WebhookExceptionHandler {

    /** payload 坏掉属于客户端问题，用既有错误码 VALIDATION_FAILED，不新增错误码。 */
    @ExceptionHandler(WebhookPayloadException.class)
    public ResponseEntity<ApiError> handlePayload(WebhookPayloadException e) {
        return ResponseEntity.badRequest()
            .body(new ApiError(400, "VALIDATION_FAILED", e.getMessage()));
    }
}
