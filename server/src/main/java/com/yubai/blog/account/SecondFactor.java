package com.yubai.blog.account;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Map;

@Component
class SecondFactor {
    private final Environment environment;
    private final Map<Long, Long> accepted = new HashMap<>();

    SecondFactor(Environment environment) {
        this.environment = environment;
    }

    enum Result { OK, REQUIRED, INVALID }

    synchronized Result verify(long id, String code, long seconds) {
        String key = environment.getProperty("BLOG_TOTP_" + id);
        if (key == null) return Result.OK;
        if (code == null || code.isBlank()) return Result.REQUIRED;
        if (!key.matches("[A-Z2-7]{32}") || !code.matches("[0-9]{6}")) return Result.INVALID;
        long step = seconds / 30;
        long previous = accepted.getOrDefault(id, -1L);
        for (long i = step - 1; i <= step + 1; i++) {
            if (i > previous && generate(key, i) == Integer.parseInt(code)) {
                accepted.put(id, i);
                return Result.OK;
            }
        }
        return Result.INVALID;
    }

    // 32 个 Base32 字符对应 160 位密钥。
    private static int generate(String key, long step) {
        byte[] bytes = new byte[20];
        int buffer = 0, bits = 0, index = 0;
        for (char c : key.toCharArray()) {
            buffer = (buffer << 5) | "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(c);
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                bytes[index++] = (byte) (buffer >>> bits);
            }
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(bytes, "HmacSHA1"));
            byte[] digest = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = digest[digest.length - 1] & 15;
            return (ByteBuffer.wrap(digest).getInt(offset) & Integer.MAX_VALUE) % 1_000_000;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
