package com.yubai.blog.content;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

@Service
@Profile("mysql")
class LibraryFileIndex {
    private final JdbcTemplate db;
    private final MarkdownParser parser;

    LibraryFileIndex(JdbcTemplate db, MarkdownParser parser) {
        this.db = db;
        this.parser = parser;
    }

    boolean contains(long owner, String slug) {
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM library_file_index WHERE owner_id = ? AND slug = ?)",
                Boolean.class, owner, slug));
    }

    static String stamp(BasicFileAttributes attrs) {
        return attrs.size() + ":" + attrs.lastModifiedTime();
    }

    private record Row(String path, String slug, String stamp) {}

    // 与版本检测共用文件清单。只有新增、变动的文件才需要读取标头。
    @Transactional(rollbackFor = IOException.class)
    public void reconcile(long owner, Path root, Map<String, String> files) throws IOException {
        var known = new HashMap<String, String>();
        db.query("SELECT source_path, file_stamp FROM library_file_index WHERE owner_id = ?",
                rs -> { known.put(rs.getString(1), rs.getString(2)); }, owner);
        var changed = new ArrayList<Row>();
        for (var entry : files.entrySet()) {
            String path = entry.getKey();
            if (path.endsWith("/") || entry.getValue().equals(known.remove(path))) continue;
            Path file = root.resolve(path);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file))
                throw new IOException("Library changed during indexing");
            String slug = parser.readSlug(file);
            changed.add(new Row(path, slug, entry.getValue()));
        }
        if (!known.isEmpty()) db.batchUpdate(
                "DELETE FROM library_file_index WHERE owner_id = ? AND source_path = ?",
                known.keySet(), 500, (stmt, path) -> {
                    stmt.setLong(1, owner);
                    stmt.setString(2, path);
                });
        if (!changed.isEmpty()) upsert(owner, changed);
    }

    void record(long owner, String source, String slug, Path file) throws IOException {
        var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        upsert(owner, List.of(new Row(source, slug, stamp(attrs))));
    }

    private void upsert(long owner, List<Row> rows) {
        db.batchUpdate("""
                INSERT INTO library_file_index(owner_id, source_path, slug, file_stamp)
                VALUES (?, ?, ?, ?) AS incoming
                ON DUPLICATE KEY UPDATE slug = incoming.slug, file_stamp = incoming.file_stamp
                """, rows, 500, (stmt, row) -> {
            stmt.setLong(1, owner);
            stmt.setString(2, row.path());
            stmt.setString(3, row.slug());
            stmt.setString(4, row.stamp());
        });
    }
}
