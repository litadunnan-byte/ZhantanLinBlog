package com.yubai.blog.content;

import java.time.LocalDate;
import java.util.List;

/**
 * 公开接口返回的文章摘要，不包含正文、来源路径等内部信息。
 */
public record PublicPost(
        String slug,
        String title,
        String excerpt,
        LocalDate date,
        String category,
        List<String> tags,
        String author,
        String cover,
        boolean featured,
        int readingTime
) {
}
