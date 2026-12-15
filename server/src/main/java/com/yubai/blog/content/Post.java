package com.yubai.blog.content;

import java.time.LocalDate;
import java.util.List;

/**
 * 一篇内容的完整元数据。source 为相对内容目录的路径，仅用于排查与后续管理端，不对外暴露。
 */
public record Post(
        String slug,
        String title,
        String excerpt,
        LocalDate date,
        String category,
        List<String> tags,
        Visibility visibility,
        String author,
        String cover,
        boolean featured,
        int readingTime,
        String source
) {
    public Post {
        tags = tags == null ? List.of() : List.copyOf(tags);
    }
}
