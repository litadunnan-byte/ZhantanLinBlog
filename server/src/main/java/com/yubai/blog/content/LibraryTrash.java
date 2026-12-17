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
