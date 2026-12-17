package com.yubai.blog.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@Component
@Profile("mysql & init-admin")
@ConditionalOnNotWebApplication
class AdminInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminInitializer.class);
    private final AccountService accounts;

    AdminInitializer(AccountService accounts) {
        this.accounts = accounts;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        Path config = Path.of(".env.admin");
        List<String> lines = Files.readAllLines(config);
        String username = read(lines, "ADMIN_USERNAME");
        String nickname = read(lines, "ADMIN_NICKNAME");
        String password = read(lines, "ADMIN_PASSWORD");
        var account = accounts.initializeAdmin(username, nickname, password);
        var verified = accounts.verify(username, password).orElseThrow();
        if (!verified.equals(account) || verified.role() != AccountService.Role.ADMIN) {
            throw new IllegalStateException("管理员校验失败");
        }
        if (!Files.readAllLines(config).equals(lines)) {
            throw new IllegalStateException("管理员已创建，但配置文件已变化，请手动清除临时密码");
        }
        Files.write(config, lines.stream()
                .map(line -> line.startsWith("ADMIN_PASSWORD=") ? "ADMIN_PASSWORD=" : line).toList());
        log.info("Admin created and verified; temporary password cleared.");
    }

    private static String read(List<String> lines, String key) {
        String prefix = key + "=";
        List<String> values = lines.stream().filter(line -> line.startsWith(prefix)).toList();
        if (values.size() != 1) throw new IllegalArgumentException("缺少或重复配置 " + key);
        return values.get(0).substring(prefix.length());
    }
}
