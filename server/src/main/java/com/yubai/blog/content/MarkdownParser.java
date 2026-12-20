package com.yubai.blog.content;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 Markdown 文件：Front Matter（YAML）+ 正文。
 *
 * <p>遵循「失败即私有」：YAML 解析失败、visibility 缺失或非法时，内容按私有处理，
 * 宁可少公开，也不误公开。</p>
 */
@Component
public class MarkdownParser {

    private static final Logger log = LoggerFactory.getLogger(MarkdownParser.class);

    /** 结束分隔线必须独占一行。 */
    private static final Pattern CLOSING_FENCE = Pattern.compile("(?m)^---[ \\t]*$");

    private static final int EXCERPT_LIMIT = 120;

    private final Yaml yaml;

    public MarkdownParser() {
        LoaderOptions options = new LoaderOptions();
        options.setMaxAliasesForCollections(50);
        this.yaml = new Yaml(new SafeConstructor(options));
    }

    public MarkdownDocument parse(String rawContent, String fileName, LocalDate fallbackDate, String source) {
        String normalized = normalize(rawContent);
        Map<String, Object> meta = Map.of();
        String body = normalized;

        if (normalized.startsWith("---\n")) {
            Matcher closing = CLOSING_FENCE.matcher(normalized);
            if (closing.find(4)) {
                String yamlText = normalized.substring(4, closing.start());
                body = normalized.substring(closing.end()).replaceFirst("^\\n+", "");
                meta = parseYaml(yamlText, source);
            } else {
                log.warn("Front Matter 缺少结束分隔线，整篇按正文处理且不公开：{}", source);
            }
        }

        String fileStem = stripExtension(fileName);
        String title = text(meta.get("title"));
        if (title.isBlank()) {
            title = fileStem;
        }

        String slug = slug(meta, fileStem);
        LocalDate date = date(meta.get("date"), fallbackDate, source);
        String category = text(meta.get("category"));
        if (category.isBlank()) {
            category = "未分类";
        }
        List<String> tags = tags(meta.get("tags"));
        String author = text(meta.get("author"));
        String cover = text(meta.get("cover"));
        // 公开封面只允许使用独立公开目录中的文件名。
        var visibility = Visibility.parse(meta.get("visibility"));
        if (!cover.matches("(?i)[a-z0-9_-]+[.](png|jpe?g|webp|avif)") &&
                !(visibility == Visibility.PRIVATE && draftCover(cover))) {
            cover = null;
        }
        boolean featured = bool(meta.get("featured"));

        String excerpt = text(meta.get("excerpt"));
        if (excerpt.isBlank()) {
            excerpt = extractExcerpt(PublicReferences.clean(body, Map.of()));
        }

        Post post = new Post(
                slug,
                title,
                excerpt,
                date,
                category,
                tags,
                visibility,
                author.isBlank() ? null : author,
                cover,
                featured,
                estimateReadingMinutes(body),
                source
        );
        return new MarkdownDocument(post, body, date(meta.get("updated"), date, source));
    }

    static boolean draftCover(String value) {
        return value.matches("/api/library/images/[0-9]+/[a-f0-9-]{36}/[a-f0-9-]{36}([.](png|jpeg|gif|webp)){1,2}")
                || value.matches("(?i)https?://[^\\s]+");
    }

    private String slug(Map<String, Object> meta, String stem) {
        String value = text(meta.get("slug"));
        return sanitizeSlug(value.isBlank() ? stem : value);
    }

    String readSlug(Path file) throws IOException {
        String stem = stripExtension(file.getFileName().toString());
        try (var reader = Files.newBufferedReader(file)) {
            String first = reader.readLine();
            if ("---".equals(first) || "\uFEFF---".equals(first)) {
                var header = new StringBuilder();
                for (String line; (line = reader.readLine()) != null; ) {
                    if (CLOSING_FENCE.matcher(line).matches())
                        return slug(parseYaml(header.toString(), file.getFileName().toString()), stem);
                    header.append(line).append('\n');
                }
            }
        }
        return sanitizeSlug(stem);
    }

    private synchronized Map<String, Object> parseYaml(String yamlText, String source) {
        if (yamlText.isBlank()) {
            return Map.of();
        }
        try {
            Object loaded = yaml.load(yamlText);
            if (loaded instanceof Map<?, ?> map) {
                Map<String, Object> result = new LinkedHashMap<>();
                map.forEach((key, value) -> {
                    if (key != null) {
                        result.put(key.toString(), value);
                    }
                });
                return result;
            }
            log.warn("Front Matter 不是键值映射，按空元数据处理（内容保持私有）：{}", source);
        } catch (YAMLException e) {
            log.warn("Front Matter YAML 解析失败，按空元数据处理（内容保持私有）：{} -> {}", source, e.getMessage());
        }
        return Map.of();
    }

    private LocalDate date(Object raw, LocalDate fallback, String source) {
        // SnakeYAML 会把不带引号的日期解析为 java.util.Date（UTC 零点），按 UTC 取回日期不会偏一天
        if (raw instanceof Date date) {
            return date.toInstant().atZone(ZoneOffset.UTC).toLocalDate();
        }
        if (raw != null) {
            try {
                return LocalDate.parse(raw.toString().trim());
            } catch (RuntimeException e) {
                log.warn("date 格式不是 yyyy-MM-dd，改用文件修改日期：{} -> {}", source, raw);
            }
        }
        return fallback != null ? fallback : LocalDate.now();
    }

    private List<String> tags(Object raw) {
        if (raw instanceof List<?> list) {
            List<String> tags = new ArrayList<>();
            for (Object item : list) {
                String tag = text(item).trim();
                if (!tag.isEmpty()) {
                    tags.add(tag);
                }
            }
            return tags;
        }
        String text = text(raw);
        if (text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.split("[,，、]"))
                .map(String::trim)
                .filter(tag -> !tag.isEmpty())
                .toList();
    }

    private boolean bool(Object raw) {
        if (raw instanceof Boolean value) {
            return value;
        }
        return "true".equalsIgnoreCase(text(raw));
    }

    private String text(Object raw) {
        return raw == null ? "" : raw.toString().trim();
    }

    /** 限制 slug 为字母、数字、汉字和连字符，杜绝路径穿越。 */
    static String sanitizeSlug(String raw) {
        String slug = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        slug = slug.replaceAll("[\\s/\\\\]+", "-")
                .replaceAll("[^\\p{L}\\p{N}-]", "")
                .replaceAll("-{2,}", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.isBlank()) {
            return "post";
        }
        return slug.length() > 120 ? slug.substring(0, 120) : slug;
    }

    private String extractExcerpt(String body) {
        String withoutCode = body.replaceAll("(?s)```.*?```", "\n\n");
        for (String block : withoutCode.split("\\n\\s*\\n")) {
            String firstLine = block.strip().lines().findFirst().orElse("").strip();
            if (firstLine.isEmpty() || firstLine.startsWith("#") || firstLine.startsWith("|")
                    || firstLine.startsWith("![") || firstLine.startsWith("<")) {
                continue;
            }
            String plain = firstLine
                    .replaceAll("!\\[[^\\]]*]\\([^)]*\\)", "")
                    .replaceAll("\\[([^\\]]*)]\\([^)]*\\)", "$1")
                    .replaceAll("[*_~`>#]", "")
                    .replaceAll("\\s+", " ")
                    .strip();
            if (!plain.isEmpty()) {
                return plain.length() > EXCERPT_LIMIT
                        ? plain.substring(0, EXCERPT_LIMIT) + "…"
                        : plain;
            }
        }
        return "";
    }

    /** 中文按 300 字/分钟，其余按 200 词/分钟粗略估算，至少 1 分钟。 */
    private int estimateReadingMinutes(String body) {
        String text = body
                .replaceAll("(?s)```.*?```", " ")
                .replaceAll("(?s)<!--.*?-->", " ")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("[#>*_`~\\[\\]()!|-]", " ");
        long cjk = text.codePoints()
                .filter(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)
                .count();
        long words = Arrays.stream(text.replaceAll("\\p{IsHan}", " ").trim().split("\\s+"))
                .filter(word -> !word.isBlank())
                .count();
        return Math.max(1, (int) Math.ceil(cjk / 300.0 + words / 200.0));
    }

    private String normalize(String raw) {
        String content = raw == null ? "" : raw;
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }
        return content.replace("\r\n", "\n").replace('\r', '\n');
    }

    private String stripExtension(String fileName) {
        String name = fileName == null ? "" : fileName;
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
