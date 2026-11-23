package com.yubai.blog.content;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/**
 * 博客内容相关配置。contentDir 指向本地 Markdown 根目录。
 *
 * <p>刻意用 String 接收：Spring 的 Path 转换器不接受 "../content" 这样的相对路径。</p>
 */
@ConfigurationProperties(prefix = "blog")
public record ContentProperties(String contentDir) {

    public ContentProperties {
        if (contentDir == null || contentDir.isBlank()) {
            contentDir = "../content";
        }
    }

    public Path resolvedContentDir() {
        return Path.of(contentDir).toAbsolutePath().normalize();
    }
}
