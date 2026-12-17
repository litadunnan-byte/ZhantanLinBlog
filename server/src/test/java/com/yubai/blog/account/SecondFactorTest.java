package com.yubai.blog.account;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static com.yubai.blog.account.SecondFactor.Result.*;
import static org.assertj.core.api.Assertions.assertThat;

class SecondFactorTest {
    @Test
    void optionalFactorUsesRfc6238VectorAndRejectsReuse() {
        var env = new MockEnvironment().withProperty("BLOG_TOTP_7", "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        var factor = new SecondFactor(env);
        assertThat(factor.verify(1, null, 59)).isEqualTo(OK);
        assertThat(factor.verify(7, null, 59)).isEqualTo(REQUIRED);
        assertThat(factor.verify(7, "000000", 59)).isEqualTo(INVALID);
        assertThat(factor.verify(7, "287082", 59)).isEqualTo(OK);
        assertThat(factor.verify(7, "287082", 60)).isEqualTo(INVALID);
    }
}
