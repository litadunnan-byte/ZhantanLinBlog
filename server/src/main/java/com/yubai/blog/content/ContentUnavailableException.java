package com.yubai.blog.content;

/**
 * 内容目录不可用（不存在、不可读、扫描失败）时抛出，由全局异常处理转成 503。
 */
public class ContentUnavailableException extends RuntimeException {

    public ContentUnavailableException(String message) {
        super(message);
    }

    public ContentUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
