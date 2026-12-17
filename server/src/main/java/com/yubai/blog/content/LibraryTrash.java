package com.yubai.blog.content;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.springframework.http.HttpStatus.*;

@Service
@Profile("mysql")
class LibraryTrash {
    private final MarkdownParser parser;
    private final ObjectMapper json;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    LibraryTrash(MarkdownParser parser, ObjectMapper json, JdbcTemplate db, TransactionTemplate tx) {
        this.parser = parser;
        this.json = json;
        this.db = db;
        this.tx = tx;
    }

    record Entry(String path, String deletedAt) {}

    record Item(UUID id, String path, String deletedAt) {}

    private Item readItem(Path bin, UUID id) throws IOException {
        Path entry = bin.resolve(id.toString());
        Path metadata = entry.resolve("entry.json");
        if (!Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS) || !entry.toRealPath().equals(entry)
                || !Files.isRegularFile(metadata, LinkOption.NOFOLLOW_LINKS))
            throw new ResponseStatusException(NOT_FOUND);
        Entry info = json.readValue(Files.readString(metadata), Entry.class);
        if (info.path() == null || info.deletedAt() == null) throw new ResponseStatusException(CONFLICT);
        String relative = info.path().endsWith("/") ? info.path().substring(0, info.path().length() - 1) : info.path();
        for (String part : relative.split("/", -1)) PrivateDraftController.validate(part);
        return new Item(id, info.path(), info.deletedAt());
    }

    List<Item> list(Path bin) throws IOException {
        var items = new ArrayList<Item>();
        try (var entries = Files.newDirectoryStream(bin)) {
            for (Path entry : entries) {
                if (!Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS) || !entry.toRealPath().equals(entry)
                        || Files.notExists(entry.resolve("original"), LinkOption.NOFOLLOW_LINKS)) continue;
                UUID id;
                try {
                    id = UUID.fromString(entry.getFileName().toString());
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                items.add(readItem(bin, id));
            }
        }
        items.sort(Comparator.comparing(Item::deletedAt).reversed().thenComparing(Item::path));
        return items;
    }

    void purge(Path bin, UUID id) throws IOException {
        Item item = readItem(bin, id);
        Path entry = bin.resolve(id.toString());
        Path original = entry.resolve("original");
        if (item.path().endsWith("/") ? !Files.isDirectory(original, LinkOption.NOFOLLOW_LINKS)
                : !Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS))
            throw new ResponseStatusException(CONFLICT);
        // 只清理选中项的原件和清单。检查每层目录后才进入，避免跟随链接或联接点。
        var pending = new ArrayDeque<>(List.of(original));
        var removal = new ArrayDeque<Path>();
        while (!pending.isEmpty()) {
            Path path = pending.pop();
            if (Files.isSymbolicLink(path) || !path.toRealPath().equals(path)
                    || path.getFileName().toString().startsWith("."))
                throw new ResponseStatusException(CONFLICT);
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                try (var children = Files.newDirectoryStream(path)) {
                    children.forEach(pending::push);
                }
            } else if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    || !(path.equals(original) ? item.path() : path.toString()).toLowerCase(Locale.ROOT).endsWith(".md")) {
                throw new ResponseStatusException(CONFLICT);
            }
            removal.push(path);
        }
        for (Path path : removal) Files.delete(path);
        Files.delete(entry.resolve("entry.json"));
        Files.delete(entry);
    }

    private record Step(Path source, Path target) {}

    private Path restoreInto(Path source, Path target, Deque<Step> undo) throws IOException {
        boolean folder = Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS);
        if (folder && Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            if (!target.toRealPath().equals(target)) throw new ResponseStatusException(CONFLICT);
            try (var children = Files.list(source)) {
                for (Path child : children.sorted().toList())
                    restoreInto(child, target.resolve(child.getFileName()), undo);
            }
            Files.delete(source); // 只删除已经合并完毕的空目录
            undo.push(new Step(source, null));
        } else {
            String name = target.getFileName().toString();
            String stem = folder ? name : name.substring(0, name.length() - 3);
            for (int i = 2; Files.exists(target, LinkOption.NOFOLLOW_LINKS); i++)
                target = target.resolveSibling(stem + " " + i + name.substring(stem.length()));
            Files.move(source, target);
            undo.push(new Step(source, target));
        }
        return target;
    }

    String restore(Path root, Path bin, UUID id) throws IOException {
        Item item = readItem(bin, id);
        Path entry = bin.resolve(id.toString());
        Path original = entry.resolve("original");
        boolean folder = item.path().endsWith("/");
        String[] parts = item.path().split("/");
        String name = parts[parts.length - 1];
        if (folder ? !Files.isDirectory(original, LinkOption.NOFOLLOW_LINKS)
                   : !Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS))
            throw new ResponseStatusException(CONFLICT);
        // 回收站内容可能在应用外被修改，恢复前重新检查整棵目录。
        try (var walk = Files.walk(original)) {
            for (Path file : walk.toList()) {
                if (Files.isSymbolicLink(file) || !file.toRealPath().equals(file))
                    throw new ResponseStatusException(FORBIDDEN);
                String leaf = file.equals(original) ? name : file.getFileName().toString();
                if (leaf.startsWith(".")) throw new ResponseStatusException(FORBIDDEN);
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                        || !leaf.toLowerCase(Locale.ROOT).endsWith(".md"))
                    throw new ResponseStatusException(CONFLICT);
                String path = folder ? item.path() + original.relativize(file).toString().replace('\\', '/') : item.path();
                if (parser.parse(Files.readString(file), leaf, LocalDate.now(), path).post().visibility() != Visibility.PRIVATE)
                    throw new ResponseStatusException(FORBIDDEN);
            }
        }
        Path parent = root;
        for (int i = 0; i < parts.length - 1; i++) {
            parent = parent.resolve(parts[i]);
            if (Files.notExists(parent, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(parent);
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) || !parent.toRealPath().equals(parent))
                throw new ResponseStatusException(CONFLICT);
        }
        Path target;
        var undo = new ArrayDeque<Step>();
        try {
            target = restoreInto(original, parent.resolve(name), undo);
        } catch (IOException | RuntimeException ex) {
            for (Step step : undo) {
                try {
                    if (step.target() == null) Files.createDirectory(step.source());
                    else Files.move(step.target(), step.source());
                } catch (IOException rollback) {
                    ex.addSuppressed(rollback);
                }
            }
            throw new ResponseStatusException(CONFLICT, null, ex);
        }
        try {
            Files.delete(entry.resolve("entry.json"));
            Files.delete(entry);
        } catch (IOException cleanup) {
            // 原件已恢复，列表会跳过没有 original 的残留目录。
            System.getLogger(LibraryTrash.class.getName()).log(System.Logger.Level.WARNING, "回收站元数据清理失败 " + id);
        }
        return root.relativize(target).toString().replace('\\', '/') + (folder ? "/" : "");
    }

    void move(long owner, Path root, Path bin, List<Path> sources,
              PrivateDraftController.TrashRequest request) throws IOException {
        Set<String> files = new HashSet<>();
        for (Path source : sources) {
            try (var walk = Files.walk(source)) {
                for (Path item : walk.toList()) {
                    String name = item.getFileName().toString();
                    if (name.startsWith(".") || Files.isSymbolicLink(item) || !item.toRealPath().equals(item))
                        throw new ResponseStatusException(BAD_REQUEST);
                    if (Files.isDirectory(item, LinkOption.NOFOLLOW_LINKS)) continue;
                    if (!Files.isRegularFile(item, LinkOption.NOFOLLOW_LINKS)
                            || !name.toLowerCase(Locale.ROOT).endsWith(".md"))
                        throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
                    String path = root.relativize(item).toString().replace('\\', '/');
                    var doc = parser.parse(Files.readString(item), name, LocalDate.now(), path);
                    if (doc.post().visibility() != Visibility.PRIVATE) throw new ResponseStatusException(FORBIDDEN);
                    files.add(path);
                }
            }
        }
        if (!files.equals(request.files())) throw new ResponseStatusException(CONFLICT);

        // 每个项目独立保存，便于日后单独恢复。先写清单，再移动原件。
        var entries = new ArrayList<Path>();
        String now = Instant.now().toString();
        try {
            tx.executeWithoutResult(status -> {
                for (String path : files)
                    db.update("DELETE FROM posts WHERE owner_id = ? AND BINARY source_path = ?", owner, path);
                try {
                    for (int i = 0; i < sources.size(); i++) {
                        Path entry = Files.createDirectory(bin.resolve(UUID.randomUUID().toString()));
                        entries.add(entry);
                        Files.writeString(entry.resolve("entry.json"),
                                json.writeValueAsString(new Entry(request.paths().get(i), now)), StandardOpenOption.CREATE_NEW);
                        Files.move(sources.get(i), entry.resolve("original"));
                    }
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });
        } catch (RuntimeException ex) {
            for (int i = entries.size() - 1; i >= 0; i--) {
                Path entry = entries.get(i);
                try {
                    Path original = entry.resolve("original");
                    if (!Files.notExists(original)) Files.move(original, sources.get(i));
                    Files.deleteIfExists(entry.resolve("entry.json"));
                    Files.delete(entry);
                } catch (IOException rollback) {
                    ex.addSuppressed(rollback);
                }
            }
            throw new ResponseStatusException(CONFLICT, null, ex);
        }
    }
}
