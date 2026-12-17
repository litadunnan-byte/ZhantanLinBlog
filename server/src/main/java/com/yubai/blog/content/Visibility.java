package com.yubai.blog.content;

/**
 * 内容可见性。缺失、空值或非法值一律按 PRIVATE 处理，避免误公开。
 */
public enum Visibility {
    PUBLIC,
    PRIVATE;

    public static Visibility parse(Object raw) {
        if (raw == null) {
            return PRIVATE;
        }
        String value = raw.toString().trim();
        return "public".equalsIgnoreCase(value) ? PUBLIC : PRIVATE;
    }
}
