package com.yubai.blog.content;

import com.yubai.blog.account.Access;
import com.yubai.blog.account.AccountService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static com.yubai.blog.account.AccountService.Role.*;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

@RestController
@Profile("mysql")
@RequestMapping("/api/library")
class LibraryController {
    private final ContentService content;

    private final JdbcTemplate db;

    LibraryController(ContentService content, JdbcTemplate db) {
        this.db = db;
        this.content = content;
    }

    record Note(String source, String title, Visibility visibility, LocalDate updated, long modifiedAt,
                String category, List<String> tags, String excerpt, String body, String cover) {}

    @GetMapping
    @Access(roles = AccountService.Role.ADMIN)
    public List<Note> notes() {
        return list(content.originals());
    }

    @GetMapping("/mine")
    @Access(roles = AUTHOR)
    public List<Note> mine(@RequestAttribute("currentAccount") AccountService.Account user) {
        return list(content.authorNotes(user.id()));
    }

    private List<Note> list(List<MarkdownDocument> documents) {
        return documents.stream()
                .map(d -> new Note(d.post().source(), d.post().title(), d.post().visibility(),
                        d.updated(), d.modifiedAt().toEpochMilli(), d.post().category(), d.post().tags(),
                        d.post().excerpt(), d.body(), d.post().cover()))
                .sorted(Comparator.comparing(Note::updated).reversed())
                .toList();
    }

    record Activity(List<String> recent, List<String> favorites) {}

    @PostMapping("/recovery-key")
    @Access(roles = {ADMIN, AUTHOR})
    @Transactional
    public org.springframework.http.ResponseEntity<byte[]> recoveryKey(
            @RequestAttribute("currentAccount") AccountService.Account user,
            @RequestParam long accountId) {
        if (accountId != user.id()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        db.update("INSERT INTO draft_recovery_keys(owner_id, key_bytes) VALUES (?, ?) " +
                "ON DUPLICATE KEY UPDATE owner_id = owner_id", user.id(), key);
        byte[] stored = db.queryForObject("SELECT key_bytes FROM draft_recovery_keys WHERE owner_id = ?",
                byte[].class, user.id());
        return org.springframework.http.ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore()).body(stored);
    }
    record Change(String source, Boolean favorite) {}

    @GetMapping("/activity")
    @Access(roles = {ADMIN, AUTHOR})
    public Activity activity(@RequestAttribute("currentAccount") AccountService.Account user) {
        long id = user.id();
        return new Activity(db.queryForList("""
                SELECT p.source_path FROM reading_history h JOIN posts p ON p.id = h.post_id
                WHERE h.user_id = ? AND p.owner_id = ? ORDER BY h.read_at DESC, p.id DESC LIMIT 50
                """, String.class, id, id),
                db.queryForList("""
                SELECT p.source_path FROM favorites f JOIN posts p ON p.id = f.post_id
                WHERE f.user_id = ? AND p.owner_id = ?
                """, String.class, id, id));
    }

    @PostMapping("/activity")
    @Access(roles = {ADMIN, AUTHOR})
    @Transactional
    public Activity change(@RequestAttribute("currentAccount") AccountService.Account user,
                           @RequestBody Change change) {
        long id = user.id();
        var documents = user.role() == ADMIN ? content.originals() : content.authorNotes(id);
        var doc = documents.stream().filter(d -> d.post().source().equals(change.source()))
                .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var post = doc.post();
        db.update("""
                INSERT INTO posts(owner_id, source_path, slug, title, article_date, source_modified_at)
                VALUES (?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE id = id
                """, id, post.source(), post.slug(), post.title(), post.date(), java.sql.Timestamp.from(doc.modifiedAt()));
        Long key = db.queryForObject("SELECT id FROM posts WHERE owner_id = ? AND BINARY source_path = ?",
                Long.class, id, post.source());
        if (change.favorite() == null) {
            db.update("""
                    INSERT INTO reading_history(user_id, post_id) VALUES (?, ?)
                    ON DUPLICATE KEY UPDATE read_at = CURRENT_TIMESTAMP(3)
                    """, id, key);
        } else if (change.favorite()) {
            db.update("INSERT INTO favorites(user_id, post_id) VALUES (?, ?) ON DUPLICATE KEY UPDATE post_id = post_id", id, key);
        } else {
            db.update("DELETE FROM favorites WHERE user_id = ? AND post_id = ?", id, key);
        }
        return activity(user);
    }
}
