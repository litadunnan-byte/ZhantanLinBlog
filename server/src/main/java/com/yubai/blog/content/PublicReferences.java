package com.yubai.blog.content;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在响应序列化之前移除未公开的笔记引用，包括自动提取的摘要。 */
final class PublicReferences {
    private static final Pattern WIKI = Pattern.compile("(!?)\\[\\[([^\\]]+)]]");
    private static final Pattern LOCAL = Pattern.compile(
            "(?i)!?\\[[^\\]\\n]*]\\(\\s*<?(?!https?://)([^)\\n]*?)(?:\\.md(?:[#?][^)]*)?|/private/[^)]*)>?\\)");

    static String clean(String text, Map<String, String> references) {
        String links = LOCAL.matcher(text).replaceAll(match -> {
            String target = match.group(1).replaceFirst("^\\./", "");
            String slug = references.get(target);
            return slug == null ? "" : Matcher.quoteReplacement("[[" + slug + "]]");
        });
        return WIKI.matcher(links).replaceAll(match -> {
            String target = match.group(2).split("[|#]", 2)[0].strip();
            String slug = references.get(target);
            return slug == null ? "" : Matcher.quoteReplacement(match.group(1) + "[[" + slug + "]]");
        });
    }

    static MarkdownDocument clean(MarkdownDocument doc, Map<String, String> references) {
        Post p = doc.post();
        Post safe = new Post(p.slug(), p.title(), clean(p.excerpt(), references), p.date(),
                p.category(), p.tags(), p.visibility(), p.author(), p.cover(), p.featured(),
                p.readingTime(), p.source());
        return new MarkdownDocument(safe, clean(doc.body(), references), doc.updated());
    }
}
