package com.yubai.blog;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("files")
class FileModeTest {
    @Test
    void fileModeNeedsNoDatabase(@Autowired ApplicationContext context) {
        assertThat(context.getBeansOfType(DataSource.class)).isEmpty();
    }
}
