package com.yubai.blog.content;

/**
 * 解析结果：元数据 + Markdown 正文。
 */
public record MarkdownDocument(Post post, String body, java.time.LocalDate updated, java.time.Instant modifiedAt) {
    MarkdownDocument(Post post, String body, java.time.LocalDate updated) {
        this(post, body, updated, null);
    }
}
