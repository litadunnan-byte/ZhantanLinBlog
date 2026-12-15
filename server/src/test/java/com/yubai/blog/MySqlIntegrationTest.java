package com.yubai.blog;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("mysql")
@EnabledIfSystemProperty(named = "blog.mysql.test", matches = "true")
class MySqlIntegrationTest {
    private final String tag = "读写验证📚-" + UUID.randomUUID();

    @Test
    @Transactional
    void migratesAndRoundTripsUnicode(@Autowired JdbcTemplate db, @Autowired Flyway flyway) {
        flyway.validate();
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(db.queryForList("SELECT code FROM roles", String.class)).contains("ADMIN", "AUTHOR");

        db.update("INSERT INTO tags (name) VALUES (?)", tag);
        assertThat(db.queryForObject("SELECT name FROM tags WHERE name = ?", String.class, tag))
                .isEqualTo(tag);
    }

    @AfterTransaction
    void verifiesRollback(@Autowired JdbcTemplate db) {
        assertThat(db.queryForObject("SELECT COUNT(*) FROM tags WHERE name = ?", Integer.class, tag))
                .isZero();
    }
}
