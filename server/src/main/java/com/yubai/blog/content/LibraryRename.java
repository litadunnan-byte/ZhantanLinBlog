package com.yubai.blog.content;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yubai.blog.account.AccountService;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.springframework.http.HttpStatus.*;

@Service
@Profile("mysql")
class LibraryRename {
    private final ContentService content;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;

    LibraryRename(ContentService content, JdbcTemplate db, TransactionTemplate tx, ObjectMapper json) {
        this.content = content;
        this.db = db;
        this.tx = tx;
        this.json = json;
    }

    private record Change(Path path, String before, String after) {}

    void apply(AccountService.Account user, Path root, Path from, Path to) throws IOException {
        transfer(user, root, from, to, false);
    }

    void transfer(AccountService.Account user, Path root, Path from, Path to, boolean copy) throws IOException {
        var docs = user.role() == AccountService.Role.ADMIN ? content.originals() : content.authorNotes(user.id());
        var moved = new HashMap<Path, Path>();
        for (var doc : docs) {
            Path file = root.resolve(doc.post().source());
            if (!file.startsWith(from)) continue;
            if (doc.post().visibility() == Visibility.PUBLIC) throw new ResponseStatusException(FORBIDDEN);
            moved.put(file, to.resolve(from.relativize(file)));
        }
        if (Files.isRegularFile(from) && !moved.containsKey(from)) throw new ResponseStatusException(CONFLICT);
        // 为省略目录的双链建立唯一文件名索引。
        var aliases = new HashMap<String, Path>();
        var ambiguous = new HashSet<String>();
        for (var doc : docs) {
            String leaf = Path.of(doc.post().source()).getFileName().toString();
            String stem = leaf.substring(0, leaf.length() - 3);
            if (aliases.put(stem, root.resolve(doc.post().source())) != null) ambiguous.add(stem);
        }
        ambiguous.forEach(aliases::remove);
        if (copy) {
            copyTree(root, from, to, moved, aliases);
            return;
        }
        List<Change> changes = new ArrayList<>();
        for (var doc : docs) {
            Path file = root.resolve(doc.post().source());
            String before = Files.readString(file);
            String after = rewrite(before, file, moved.getOrDefault(file, file), moved, root, aliases);
            if (file.equals(from) && !from.getFileName().equals(to.getFileName())) after = preserveTitle(after, doc.post().title());
            if (!after.equals(before)) {
                if (doc.post().visibility() == Visibility.PUBLIC) throw new ResponseStatusException(FORBIDDEN);
                changes.add(new Change(file, before, after));
            }
        }
        var written = new ArrayList<Change>();
        boolean[] renamed = {false};
        try {
            tx.executeWithoutResult(status -> {
                moved.forEach((oldPath, newPath) -> db.update(
                        "UPDATE posts SET source_path = ? WHERE owner_id = ? AND source_path = ?",
                        relative(root, newPath), user.id(), relative(root, oldPath)));
                try {
                    for (Change c : changes) {
                        replace(c.path(), c.before(), c.after());
                        written.add(c);
                    }
                    Files.move(from, to);
                    renamed[0] = true;
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });
        } catch (RuntimeException ex) {
            if (renamed[0]) Files.move(to, from);
            for (var c : written) replace(c.path(), c.after(), c.before());
            throw new ResponseStatusException(CONFLICT, null, ex);
        }
    }

    private static void copyTree(Path root, Path from, Path to, Map<Path, Path> moved,
                                 Map<String, Path> aliases) throws IOException {
        List<Path> entries;
        try (var walk = Files.walk(from)) {
            entries = walk.toList();
        }
        var created = new ArrayDeque<Path>();
        try {
            for (var file : entries) {
                if (file.getFileName().toString().startsWith(".") || !file.toRealPath().equals(file)
                        || Files.isSymbolicLink(file)) throw new ResponseStatusException(BAD_REQUEST);
                Path target = to.resolve(from.relativize(file));
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectory(target);
                    created.push(target);
                } else {
                    if (!moved.containsKey(file)) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
                    String text = rewrite(Files.readString(file), file, target, moved, root, aliases);
                    Files.createFile(target);
                    created.push(target);
                    Files.writeString(target, text);
                }
            }
        } catch (IOException | RuntimeException ex) {
            for (Path path : created) Files.deleteIfExists(path);
            throw ex;
        }
    }

    private static void replace(Path path, String expected, String updated) throws IOException {
        Path temp = Files.createTempFile(path.getParent(), ".rename-", ".tmp");
        try {
            Files.writeString(temp, updated);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !Files.readString(path).equals(expected))
                throw new ResponseStatusException(CONFLICT);
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private String preserveTitle(String raw, String title) throws IOException {
        String bom = raw.startsWith("\uFEFF") ? "\uFEFF" : "";
        String text = raw.substring(bom.length());
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        String line = "title: " + json.writeValueAsString(title) + nl;
        if (!text.startsWith("---" + nl)) return bom + "---" + nl + line + "visibility: private" + nl + "---" + nl + text;
        int start = 3 + nl.length();
        Matcher end = Pattern.compile("(?m)^---[ \\t]*$").matcher(text);
        if (!end.find(start)) throw new ResponseStatusException(CONFLICT);
        String header = text.substring(start, end.start());
        if (Pattern.compile("(?m)^[\"']?title[\"']?\\s*:").matcher(header).find()) return raw;
        return bom + "---" + nl + line + text.substring(start);
    }

    private static String relative(Path parent, Path file) {
        return parent.relativize(file).toString().replace('\\', '/');
    }

    private static final Pattern LINKS = Pattern.compile(
            "(?ms)\\A\\uFEFF?---\\R.*?^---[ \\t]*$|^```.*?^```|^~~~.*?^~~~|`[^`\\n]*`"
            + "|\\[\\[([^\\]#|\\n]+)|\\[[^\\]\\n]*\\]\\(<?([^<>?#)\\n]+?\\.md)(?=[?#>)])");

    private static String rewrite(String raw, Path file, Path next, Map<Path, Path> moved, Path root, Map<String, Path> aliases) {
        return LINKS.matcher(raw).replaceAll(match -> {
            boolean wiki = match.group(1) != null;
            String target = match.group(wiki ? 1 : 2);
            String original = match.group();
            if (target == null || target.contains(":") || target.startsWith("/")) return Matcher.quoteReplacement(original);
            boolean stem = wiki && !target.endsWith(".md");
            String name = target + (stem ? ".md" : "");
            try {
                Path base = wiki ? root : file.getParent();
                Path old = base.resolve(name).normalize();
                boolean shortName = wiki && !target.contains("/");
                if (shortName && !moved.containsKey(old)) {
                    Path alias = aliases.get(name.substring(0, name.length() - 3));
                    if (alias != null) old = alias;
                }
                Path replacement = moved.get(old);
                if (replacement == null && !wiki && !file.getParent().equals(next.getParent())
                        && old.startsWith(root) && Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS)) replacement = old;
                if (replacement == null) return Matcher.quoteReplacement(original);
                String path = shortName ? replacement.getFileName().toString()
                        : relative(wiki ? root : next.getParent(), replacement);
                if (stem) path = path.substring(0, path.length() - 3);
                return Matcher.quoteReplacement(original.substring(0, original.length() - target.length()) + path);
            } catch (InvalidPathException ex) {
                return Matcher.quoteReplacement(original);
            }
        });
    }
}
