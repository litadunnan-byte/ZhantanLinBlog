package com.yubai.blog.common;

import com.yubai.blog.content.ContentUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ContentUnavailableException.class)
    public ResponseEntity<ApiError> handleContentUnavailable(ContentUnavailableException exception) {
        // 具体路径与原因只写日志，不返回给客户端
        log.error("内容目录不可用", exception);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ApiError("内容目录暂不可用，请检查服务端配置"));
    }

    public record ApiError(String message) {
    }
}
