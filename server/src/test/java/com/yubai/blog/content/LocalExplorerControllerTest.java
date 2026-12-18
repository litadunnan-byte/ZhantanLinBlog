package com.yubai.blog.content;

import com.yubai.blog.account.AccountService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.*;

class LocalExplorerControllerTest {
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void opensOnlyLocalLibraryTargets(@TempDir Path root) throws IOException {
        var library = new PrivateDraftController(new ContentProperties(root.toString()), null, null, null, null, null);
        var calls = new ArrayList<Path>();
        var controller = new LocalExplorerController(library, true) {
            @Override void launch(Path target, boolean select) {
                assertThat(select).isEqualTo(Files.isRegularFile(target));
                calls.add(target);
            }
        };
        var admin = new AccountService.Account(1, "admin", "Admin", "", AccountService.Role.ADMIN, true, false, 1);
        var request = new MockHttpServletRequest();
        request.setLocalAddr("127.0.0.1");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("Origin", "http://127.0.0.1:5173");
        assertThat(new LocalExplorerController(library, false).available(request)).isFalse();
        var folder = Files.createDirectory(root.toRealPath().resolve("本机 笔记"));
        var file = Files.writeString(folder.resolve("总纲.md"), "test");
        for (String path : new String[]{"/", "本机 笔记/", "本机 笔记/总纲.md"})
            controller.reveal(request, admin, new PrivateDraftController.OpenRequest(path));
        for (String path : new String[]{"../", ".authors/", "/other/", "unknown.md", "a.exe", "C:/", ".trash/"})
            assertThatThrownBy(() -> controller.reveal(request, admin, new PrivateDraftController.OpenRequest(path)))
                    .isInstanceOf(ResponseStatusException.class);
        request.setRemoteAddr("192.0.2.1");
        assertThat(controller.available(request)).isFalse();
        request.setRemoteAddr("127.0.0.1");
        request.removeHeader("Origin");
        request.addHeader("Origin", "https://example.com");
        assertThatThrownBy(() -> controller.reveal(request, admin, new PrivateDraftController.OpenRequest("/")))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(calls).containsExactly(root.toRealPath(), folder, file);
    }
}
