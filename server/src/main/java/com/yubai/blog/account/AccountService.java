package com.yubai.blog.account;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

@Service
@Profile("mysql")
public class AccountService {
    public enum Role { ADMIN, AUTHOR }

    public record Account(long id, String username, String nickname, String bio,
                          Role role, boolean active, boolean reviewRequired, long sessionVersion) {}

    private static final String SELECT = """
            SELECT u.id, u.username, p.nickname, p.bio, r.role_code, u.status, u.review_required, u.session_version
            FROM users u JOIN user_profiles p ON p.user_id = u.id
            JOIN user_roles r ON r.user_id = u.id
            """;
    private static final String ENCODING = "{pbkdf2@SpringSecurity_v5_8}";
    private final Pbkdf2PasswordEncoder encoder = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final JdbcTemplate db;

    public AccountService(JdbcTemplate db) {
        this.db = db;
    }

    // 通过角色行锁串行化首次初始化，重复执行不能覆盖已有站长。
    @Transactional
    public Account initializeAdmin(String username, String nickname, String password) {
        db.queryForObject("SELECT code FROM roles WHERE code = 'ADMIN' FOR UPDATE", String.class);
        if (db.queryForObject("SELECT COUNT(*) FROM user_roles WHERE role_code = 'ADMIN'", Long.class) > 0) {
            throw new IllegalStateException("管理员已存在，已停止初始化");
        }
        return create(username, nickname, password, Role.ADMIN, false);
    }

    @Transactional
    public Account createAuthor(long operatorId, String username, String nickname, String password,
                                boolean reviewRequired) {
        requireAdmin(operatorId);
        return create(username, nickname, password, Role.AUTHOR, reviewRequired);
    }

    private Account create(String username, String nickname, String password, Role role, boolean review) {
        String login = required(username, 64);
        String displayName = required(nickname, 80);
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("密码不能为空");
        }
        db.update("INSERT INTO users (username, password_hash, review_required) VALUES (?, ?, ?)",
                login, ENCODING + encoder.encode(password), review);
        long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        db.update("INSERT INTO user_profiles (user_id, nickname) VALUES (?, ?)", id, displayName);
        db.update("INSERT INTO user_roles (user_id, role_code) VALUES (?, ?)", id, role.name());
        return get(id);
    }

    @Transactional
    public Account updateProfile(long currentUserId, String nickname, String bio) {
        requireActive(currentUserId);
        if (bio != null && bio.length() > 1000) throw new IllegalArgumentException("简介过长");
        db.update("UPDATE user_profiles SET nickname = ?, bio = ? WHERE user_id = ?",
                required(nickname, 80), bio, currentUserId);
        return get(currentUserId);
    }

    @Transactional
    public Account configureAuthor(long operatorId, long authorId, boolean active, boolean reviewRequired) {
        requireAdmin(operatorId);
        if (get(authorId).role() != Role.AUTHOR) throw new IllegalArgumentException("只能配置投稿作者");
        db.update("UPDATE users SET session_version = session_version + IF(?, 0, 1), status = ?, review_required = ? WHERE id = ?",
                active, active ? "ACTIVE" : "DISABLED", reviewRequired, authorId);
        return get(authorId);
    }

    public List<Account> listAccounts(long operatorId) {
        requireAdmin(operatorId);
        return accounts(" ORDER BY u.id");
    }

    public Optional<Account> activeAccount(long id) {
        return accounts(" WHERE u.id = ? AND u.status = 'ACTIVE'", id).stream().findFirst();
    }

    public Optional<Account> verify(String username, String password) {
        if (username == null || password == null) return Optional.empty();
        return accounts(" WHERE u.username = ?", username.strip()).stream()
                .filter(Account::active)
                .filter(account -> {
                    String hash = db.queryForObject("SELECT password_hash FROM users WHERE id = ?",
                            String.class, account.id());
                    return hash != null && hash.startsWith(ENCODING)
                            && encoder.matches(password, hash.substring(ENCODING.length()));
                }).findFirst();
    }

    private List<Account> accounts(String clause, Object... args) {
        return db.query(SELECT + clause, (rs, row) -> new Account(
                rs.getLong("id"), rs.getString("username"), rs.getString("nickname"),
                rs.getString("bio"), Role.valueOf(rs.getString("role_code")),
                "ACTIVE".equals(rs.getString("status")), rs.getBoolean("review_required"), rs.getLong("session_version")), args);
    }

    private Account get(long id) {
        return accounts(" WHERE u.id = ?", id).stream().findFirst()
                .orElseThrow(() -> new NoSuchElementException("账号不存在"));
    }

    private Account requireActive(long id) {
        Account account = get(id);
        if (!account.active()) throw new IllegalStateException("账号已停用");
        return account;
    }

    private void requireAdmin(long id) {
        if (requireActive(id).role() != Role.ADMIN) throw new IllegalStateException("需要管理员权限");
    }

    private static String required(String value, int limit) {
        if (value == null || value.isBlank() || value.strip().length() > limit) {
            throw new IllegalArgumentException("用户名或昵称为空或过长");
        }
        return value.strip();
    }
}
