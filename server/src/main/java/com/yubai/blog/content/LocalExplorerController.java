package com.yubai.blog.content;

import com.yubai.blog.account.Access;
import com.yubai.blog.account.AccountService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.*;
import java.util.Locale;

import static com.yubai.blog.account.AccountService.Role.ADMIN;
import static org.springframework.http.HttpStatus.*;

@RestController
@Profile("mysql")
@RequestMapping("/api/library/explorer")
class LocalExplorerController {
    private final PrivateDraftController library;
    private final Path explorer;

    LocalExplorerController(PrivateDraftController library, @Value("${blog.local-explorer:false}") boolean enabled) {
        this.library = library;
        String windows = System.getenv("SystemRoot");
        explorer = enabled && windows != null && System.getProperty("os.name").startsWith("Windows")
                ? Path.of(windows, "explorer.exe") : null;
    }

    @GetMapping
    @Access(roles = ADMIN)
    public boolean available(HttpServletRequest request) {
        return explorer != null && Files.isRegularFile(explorer)
                && "127.0.0.1".equals(request.getLocalAddr()) && "127.0.0.1".equals(request.getRemoteAddr())
                && request.getHeader("Forwarded") == null && request.getHeader("X-Forwarded-For") == null;
    }

    @PostMapping
    @Access(roles = ADMIN)
    @ResponseStatus(NO_CONTENT)
    public void reveal(HttpServletRequest request, @RequestAttribute("currentAccount") AccountService.Account user,
                       @RequestBody PrivateDraftController.OpenRequest input) throws IOException {
        String origin = request.getHeader("Origin");
        if (!available(request) || origin == null || !origin.matches("https?://(127[.]0[.]0[.]1|localhost)(:[0-9]+)?"))
            throw new ResponseStatusException(FORBIDDEN);
        String source = input.source();
        if (source == null || source.isBlank() || (source.startsWith("/") && !source.equals("/")))
            throw new ResponseStatusException(BAD_REQUEST);
        if (source.endsWith("/")) {
            launch(library.resolveFolder(user, source.equals("/") ? "" : source), false);
            return;
        }
        if (!source.toLowerCase(Locale.ROOT).endsWith(".md")) throw new ResponseStatusException(BAD_REQUEST);
        int start = source.lastIndexOf('/') + 1;
        String name = source.substring(start);
        PrivateDraftController.validate(name);
        Path file = library.resolveFolder(user, source.substring(0, start)).resolve(name);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file))
            throw new ResponseStatusException(NOT_FOUND);
        launch(file, true);
    }

    void launch(Path target, boolean select) throws IOException {
        var command = new ProcessBuilder(explorer.toString());
        if (select) command.command().add("/select,");
        command.command().add(target.toString());
        command.start();
    }
}
