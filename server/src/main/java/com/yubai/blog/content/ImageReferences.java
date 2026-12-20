package com.yubai.blog.content;

import com.yubai.blog.account.AccountService;
import org.commonmark.node.*;
import org.commonmark.parser.Parser;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;

final class ImageReferences {
    record Reference(String path, String kind, boolean trash) {}
    private static final Parser MARKDOWN = Parser.builder().build();
    private static final Pattern HEADER = Pattern.compile("(?ms)\\A\\uFEFF?---[ \\t]*\\R(.*?)^---[ \\t]*\\r?$");
    private static final Pattern IMAGE = Pattern.compile("/api/library/images/\\d+/[a-f0-9-]{36}/[a-f0-9-]{36}");
    private final Map<String, Set<Reference>> index = new HashMap<>();

    static ImageReferences scan(PrivateDraftController drafts, AccountService.Account account) throws IOException {
        var result = new ImageReferences();
        result.walk(drafts.resolveFolder(account, ""), "", false);
        Path bin = drafts.trashBin(account);
        for (var item : drafts.trashItems(account)) {
            Path original = bin.resolve(item.id().toString()).resolve("original");
            result.walk(original, item.path(), true);
        }
        return result;
    }

    Set<Reference> find(String url) {
        return index.getOrDefault(url.substring(0, url.indexOf('.')), Set.of());
    }

    private void walk(Path root, String prefix, boolean trash) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!root.equals(dir) && dir.getFileName().toString().startsWith(".")) return FileVisitResult.SKIP_SUBTREE;
                if (!dir.toRealPath().equals(dir)) throw new IOException("无法安全检查图片引用");
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String path = prefix + root.relativize(file).toString().replace('\\', '/');
                if (attrs.isSymbolicLink()) throw new IOException("无法安全检查图片引用");
                if (attrs.isRegularFile() && path.toLowerCase(Locale.ROOT).endsWith(".md"))
                    collect(path, Files.readString(file), trash);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    void collect(String path, String raw, boolean trash) {
        if (!raw.contains("images") && !raw.contains("%") && !raw.contains("&")) return;
        var header = HEADER.matcher(raw);
        if (header.find()) {
            recordUrls(header.group(1), new Reference(path, "封面或属性", trash));
            raw = raw.substring(header.end());
        }
        var body = new Reference(path, "正文", trash);
        MARKDOWN.parse(raw).accept(new AbstractVisitor() {
            @Override public void visit(Image image) { recordUrls(image.getDestination(), body); }
            @Override public void visit(Link link) { recordUrls(link.getDestination(), body); visitChildren(link); }
            @Override public void visit(HtmlInline html) { recordUrls(html.getLiteral(), body); }
            @Override public void visit(HtmlBlock html) { recordUrls(html.getLiteral(), body); }
            @Override public void visit(Text text) { recordUrls(text.getLiteral(), body); }
        });
    }

    private void recordUrls(String value, Reference ref) {
        if (value.contains("%")) {
            try { value = java.net.URLDecoder.decode(value, java.nio.charset.StandardCharsets.UTF_8); }
            catch (IllegalArgumentException ignored) { /* 仍检查未编码的路径 */ }
        }
        var matches = IMAGE.matcher(value);
        while (matches.find()) index.computeIfAbsent(matches.group(), key -> new LinkedHashSet<>()).add(ref);
    }
}
