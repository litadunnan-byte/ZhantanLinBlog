package com.yubai.blog;

import com.yubai.blog.account.AccountService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("mysql")
@EnabledIfSystemProperty(named = "blog.mysql.test", matches = "true")
@Transactional
class AccountIntegrationTest {
    @Autowired AccountService accounts;
    @Autowired JdbcTemplate db;

    private final String login = "test-" + UUID.randomUUID();
    private final String password = UUID.randomUUID().toString();

    private long admin() {
        return db.queryForList("SELECT user_id FROM user_roles WHERE role_code = 'ADMIN'", Long.class)
                .stream().findFirst().orElseGet(() ->
                        accounts.initializeAdmin("admin-" + login, "测试站长", password).id());
    }

    @Test
    void authorLifecycle() {
        long admin = admin();
        var author = accounts.createAuthor(admin, login, "作者", password, true);
        assertThat(author.role()).isEqualTo(AccountService.Role.AUTHOR);
        assertThat(author.reviewRequired()).isTrue();
        assertThat(accounts.listAccounts(admin)).contains(author);
        assertThat(accounts.verify(login, password)).contains(author);
        assertThat(accounts.verify(login, "incorrect")).isEmpty();
        assertThat(db.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, author.id()))
                .doesNotContain(password);
        var updated = accounts.updateProfile(author.id(), "新昵称", "测试简介");
        assertThat(updated.nickname()).isEqualTo("新昵称");
        assertThat(updated.bio()).isEqualTo("测试简介");
        accounts.configureAuthor(admin, author.id(), false, true);
        assertThat(accounts.verify(login, password)).isEmpty();
        var enabled = accounts.configureAuthor(admin, author.id(), true, false);
        assertThat(enabled.reviewRequired()).isFalse();
        assertThat(accounts.verify(login, password)).contains(enabled);
    }

    @Test
    void authorCannotManageUsers() {
        var author = accounts.createAuthor(admin(), login, "作者", password, true);
        assertThatIllegalStateException().isThrownBy(() -> accounts.listAccounts(author.id()));
        assertThatIllegalStateException().isThrownBy(() ->
                accounts.createAuthor(author.id(), "another-" + login, "作者", password, false));
    }

    @Test
    void cannotReplaceAdminOrDisableItAsAnAuthor() {
        long admin = admin();
        assertThatIllegalArgumentException().isThrownBy(() -> accounts.configureAuthor(admin, admin, false, true));
        assertThatIllegalStateException().isThrownBy(() -> accounts.initializeAdmin(login, "重复", password));
    }

    @Test
    void duplicateUsernameIsRejected() {
        long admin = admin();
        accounts.createAuthor(admin, login, "作者", password, true);
        assertThatThrownBy(() -> accounts.createAuthor(admin, login, "重复", password, true))
                .isInstanceOf(DuplicateKeyException.class);
    }
}
