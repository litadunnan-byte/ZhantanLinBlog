package com.yubai.blog.content;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yubai.blog.account.Access;
import com.yubai.blog.account.AccountService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import jakarta.servlet.http.HttpSession;
import java.security.MessageDigest;
import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.UUID;

import static com.yubai.blog.account.AccountService.Role.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@Profile("mysql")
class PrivateDraftController {
    private final ContentProperties properties;
    private final ObjectMapper json;

    PrivateDraftController(ContentProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    record Folder(String parent, String name) {}

    @GetMapping("/api/library/folders")
    @Access(roles = {ADMIN, AUTHOR})
    public java.util.List<String> folders(@RequestAttribute("currentAccount") AccountService.Account user)
            throws IOException {
        Path root = properties.resolvedContentDir().toRealPath();
        if (user.role() == AUTHOR) {
            Path authors = root.resolve(".authors");
            if (!Files.isDirectory(authors, LinkOption.NOFOLLOW_LINKS) || !authors.toRealPath().equals(authors))
                return java.util.List.of();
            root = authors.resolve(Long.toString(user.id()));
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) || !root.toRealPath().equals(root))
                return java.util.List.of();
        }
        var result = new java.util.ArrayList<String>();
        collect(root, root, result);
        return result;
    }

    private void collect(Path root, Path parent, java.util.List<String> result) throws IOException {
        try (var children = Files.newDirectoryStream(parent)) {
            for (Path child : children) {
                if (child.getFileName().toString().startsWith(".")
                        || !Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)
                        || !child.toRealPath().equals(child)) continue;
                result.add(root.relativize(child).toString().replace('\\', '/') + "/");
                collect(root, child, result);
            }
        }
    }

    @PostMapping("/api/library/folders")
    @Access(roles = {ADMIN, AUTHOR})
    @ResponseStatus(CREATED)
    public String createFolder(@RequestAttribute("currentAccount") AccountService.Account user,
                               @RequestBody Folder input) throws IOException {
        String folder = "/".equals(input.parent()) ? "" : input.parent();
        if (folder == null || (!folder.isEmpty() && !folder.endsWith("/")) || input.name() == null)
            throw new ResponseStatusException(BAD_REQUEST);
        validate(input.name());
        try {
            Files.createDirectory(resolveFolder(user, folder).resolve(input.name()));
            return folder + input.name() + "/";
        } catch (FileAlreadyExistsException ex) {
            throw new ResponseStatusException(CONFLICT);
        }
    }

    private Path resolveFolder(AccountService.Account user, String folder) throws IOException {
        Path root = properties.resolvedContentDir().toRealPath();
        if (user.role() == AUTHOR) {
            root = authorDirectory(authorDirectory(root, ".authors"), Long.toString(user.id()));
        }
        Path parent = root;
        if (!folder.isEmpty()) {
            for (String part : folder.substring(0, folder.length() - 1).split("/", -1)) {
                validate(part);
                parent = parent.resolve(part);
                if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
                        || !parent.toRealPath().equals(parent)) throw new ResponseStatusException(BAD_REQUEST);
            }
        }
        return parent;
    }

    record Draft(String title, String folder, String body, String revision) {}
    record Saved(String source, String revision) {}
    private record Edit(long user, Path file, String header, byte[] digest) {}

    @PostMapping("/api/library/drafts")
    @Access(roles = {ADMIN, AUTHOR})
    public synchronized Saved write(@RequestAttribute("currentAccount") AccountService.Account user,
                                    @RequestBody Draft draft, HttpSession session) {
        String title = draft.title() == null ? "" : draft.title().strip();
        if (title.isBlank()) title = "未命名";
        if (title.length() > 255 || title.matches("(?s).*\\p{Cc}.*")) throw new ResponseStatusException(BAD_REQUEST);
        String name = title.replaceAll("[<>:\"/\\\\|?*]", "_").replaceAll("^\\.+|[. ]+$", "");
        if (name.isBlank()) name = "未命名";
        if (name.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?")) name = "_" + name;
        validate(name);
        String folder = draft.folder() == null || draft.folder().equals("/") ? "" : draft.folder();
        if (!folder.isEmpty() && !folder.endsWith("/")) throw new ResponseStatusException(BAD_REQUEST);
        String source = folder + name + ".md";
        if (source.length() > 512) throw new ResponseStatusException(BAD_REQUEST);
        try {
            Path parent = resolveFolder(user, folder);
            String revision = draft.revision();
            Edit previous = null;
            if (revision != null) {
                if (revision.length() != 36 || !(session.getAttribute("edit-" + revision) instanceof Edit edit)
                        || edit.user() != user.id() || !edit.file().getParent().equals(parent)) {
                    throw new ResponseStatusException(CONFLICT);
                }
                previous = edit;
            }
            String header = previous == null ? "\nslug: " + UUID.randomUUID()
                    + "\ndate: " + LocalDate.now() + "\nvisibility: private\n---\n\n" : previous.header();
            byte[] bytes = ("---\ntitle: " + json.writeValueAsString(title) + header
                    + (draft.body() == null ? "" : draft.body())).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            Path file;
            if (previous == null) {
                file = parent.resolve(name + ".md");
                for (int i = 2; Files.exists(file, LinkOption.NOFOLLOW_LINKS); i++) {
                    file = parent.resolve(name + " " + i + ".md");
                }
                Files.write(file, bytes, StandardOpenOption.CREATE_NEW);
            } else {
                file = previous.file();
                Path tmp = Files.createTempFile(parent, ".draft-", ".tmp");
                try {
                    Files.write(tmp, bytes);
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                            || !MessageDigest.isEqual(previous.digest(), digest(Files.readAllBytes(file)))) {
                        throw new ResponseStatusException(CONFLICT);
                    }
                    Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(tmp);
                }
                session.removeAttribute("edit-" + revision);
            }
            String next = UUID.randomUUID().toString();
            session.setAttribute("edit-" + next, new Edit(user.id(), file, header, digest(bytes)));
            return new Saved(folder + file.getFileName(), next);
        } catch (FileAlreadyExistsException ex) {
            throw new ResponseStatusException(CONFLICT);
        } catch (IOException ex) {
            throw new ResponseStatusException(INTERNAL_SERVER_ERROR);
        }
    }

    private static byte[] digest(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Path authorDirectory(Path parent, String name) throws IOException {
        Path path = parent.resolve(name);
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(path);
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || !path.toRealPath().equals(path)) {
            throw new ResponseStatusException(FORBIDDEN);
        }
        return path;
    }

    private static void validate(String part) {
        if (part.isBlank() || part.startsWith(".") || part.endsWith(".") || !part.equals(part.strip())
                || part.matches("(?s).*[\\p{Cc}<>:\"/\\\\|?*].*")
                || part.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?")) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
    }
}
