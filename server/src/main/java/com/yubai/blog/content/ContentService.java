package com.yubai.blog.content;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 扫描本地 Markdown 目录并返回内容索引。
 *
 * <p>当前版本每次请求都重新扫描：内容量小，逻辑简单且不会有缓存不一致。
 * 目录监听与 MySQL 索引在后续迭代接入，届时这里换实现、接口不变。</p>
 */
@Service
public class ContentService {

    private static final Logger log = LoggerFactory.getLogger(ContentService.class);

    private final ContentProperties properties;
    private final MarkdownParser parser;

    public ContentService(ContentProperties properties, MarkdownParser parser) {
        this.properties = properties;
        this.parser = parser;
    }

    /**
     * 公开文章列表，按日期倒序。私有内容在服务端过滤，绝不进入响应。
     */
    public List<PublicPost> listPublicPosts() {
        return publicDocuments().stream().map(MarkdownDocument::post)
                .sorted(Comparator.comparing(Post::date).reversed().thenComparing(Post::title))
                .map(ContentService::toPublic)
                .toList();
    }

    public record SearchEntry(String slug, String text) {}

    public List<SearchEntry> searchIndex() {
        return publicDocuments().stream()
                .map(doc -> new SearchEntry(doc.post().slug(), doc.body()
                        .replaceAll("(?s)<!--.*?-->", " ")
                        .replaceAll("!\\[[^\\]]*]\\([^)]*\\)", " ")
                        .replaceAll("\\[([^\\]]+)]\\([^)]*\\)", "$1")
                        .replaceAll("<[^>\\n]+>", " ")
                        .replaceAll("[`*_#>\\s]+", " ").strip()))
                .toList();
    }

    public record Detail(PublicPost post, String body, LocalDate updated) {}

    public Optional<Detail> detail(String slug) {
        return publicDocuments().stream()
                .filter(doc -> doc.post().slug().equals(slug))
                .map(doc -> new Detail(toPublic(doc.post()), doc.body(), doc.updated()))
                .findFirst();
    }

    private List<MarkdownDocument> publicDocuments() {
        var documents = loadDocuments().stream()
                .filter(doc -> doc.post().visibility() == Visibility.PUBLIC)
                .toList();
        var references = new LinkedHashMap<String, String>();
        for (var doc : documents) {
            references.put(doc.post().title(), doc.post().slug());
            references.put(doc.post().slug(), doc.post().slug());
        }
        return documents.stream().map(doc -> PublicReferences.clean(doc, references)).toList();
    }

    /**
     * 读取全部内容（含私有），按 slug 去重。解析失败的文件只记录日志并跳过，不影响其他文章。
     */
    List<MarkdownDocument> originals() {
        return originals(properties.resolvedContentDir());
    }

    List<MarkdownDocument> authorNotes(long id) {
        Path authors = properties.resolvedContentDir().resolve(".authors");
        Path root = authors.resolve(Long.toString(id));
        if (Files.isSymbolicLink(authors) || !Files.isDirectory(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        return originals(root);
    }

    private List<MarkdownDocument> originals(Path root) {
        if (!Files.isDirectory(root)) {
            throw new ContentUnavailableException("内容目录不存在：" + root);
        }

        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk
                    .filter(path -> Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".md"))
                    .filter(path -> !hasHiddenSegment(root.relativize(path)))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new ContentUnavailableException("读取内容目录失败：" + root, e);
        }

        var documents = new java.util.ArrayList<MarkdownDocument>();
        for (Path file : files) {
            String relative = root.relativize(file).toString().replace('\\', '/');
            try {
                String raw = Files.readString(file, StandardCharsets.UTF_8);
                var modifiedAt = Files.getLastModifiedTime(file).toInstant();
                LocalDate modified = LocalDate.ofInstant(modifiedAt, ZoneId.systemDefault());
                MarkdownDocument document = parser.parse(raw, file.getFileName().toString(), modified, relative);
                documents.add(new MarkdownDocument(document.post(), document.body(), document.updated(), modifiedAt));
            } catch (IOException e) {
                log.warn("读取失败，已跳过 {}：{}", relative, e.getMessage());
            } catch (RuntimeException e) {
                log.warn("解析失败，已跳过 {}：{}", relative, e.getMessage());
            }
        }
        return List.copyOf(documents);
    }

    private List<MarkdownDocument> loadDocuments() {
        Map<String, MarkdownDocument> bySlug = new LinkedHashMap<>();
        for (var document : originals()) {
            String relative = document.post().source();
            Post post = document.post();
            MarkdownDocument existing = bySlug.get(post.slug());
            Post previous = existing == null ? null : existing.post();
            if (previous == null) {
                bySlug.put(post.slug(), document);
            } else if (previous.visibility() == Visibility.PRIVATE && post.visibility() == Visibility.PUBLIC) {
                // 同名时公开版本优先，避免私有草稿把公开文章挤出索引
                bySlug.put(post.slug(), document);
                log.warn("slug 重复，已用公开版本替换私有版本：{}", relative);
            } else {
                log.warn("slug 重复，已忽略 {}（保留 {}）", relative, previous.source());
            }
        }
        return List.copyOf(bySlug.values());
    }

    private static boolean hasHiddenSegment(Path relativePath) {
        for (Path segment : relativePath) {
            if (segment.toString().startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    private static PublicPost toPublic(Post post) {
        return new PublicPost(
                post.slug(),
                post.title(),
                post.excerpt(),
                post.date(),
                post.category(),
                post.tags(),
                post.author(),
                post.cover(),
                post.featured(),
                post.readingTime()
        );
    }
}
