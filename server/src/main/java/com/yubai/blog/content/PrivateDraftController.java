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
    private final MarkdownParser parser;
    private final LibraryRename rename;
    private final LibraryTrash trash;
    private final ContentService content;

    PrivateDraftController(ContentProperties properties, ObjectMapper json, MarkdownParser parser,
                           LibraryRename rename, LibraryTrash trash, ContentService content) {
        this.content = content;
        this.trash = trash;
        this.rename = rename;
        this.parser = parser;
        this.properties = properties;
        this.json = json;
    }

    record Folder(String parent, String name) {}

    @GetMapping("/api/library/folders")
    @Access(roles = {ADMIN, AUTHOR})
    public java.util.List<String> folders(@RequestAttribute("currentAccount") AccountService.Account user)
            throws IOException {
        return scan(user, false);
    }

    @GetMapping("/api/library/version")
    @Access(roles = {ADMIN, AUTHOR})
    public String version(@RequestAttribute("currentAccount") AccountService.Account user) throws IOException {
        var entries = new java.util.ArrayList<>(scan(user, true));
        entries.sort(String::compareTo);
        return java.util.HexFormat.of().formatHex(digest(json.writeValueAsBytes(entries)));
    }

    private java.util.List<String> scan(AccountService.Account user, boolean includeFiles) throws IOException {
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
        collect(root, root, result, includeFiles);
        return result;
    }

    private void collect(Path root, Path parent, java.util.List<String> result, boolean includeFiles) throws IOException {
        try (var children = Files.newDirectoryStream(parent)) {
            for (Path child : children) {
                String name = child.getFileName().toString();
                if (name.startsWith(".") || Files.isSymbolicLink(child)) continue;
                String path = root.relativize(child).toString().replace('\\', '/');
                if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                    if (!child.toRealPath().equals(child)) continue;
                    result.add(path + "/");
                    collect(root, child, result, includeFiles);
                } else if (includeFiles && name.toLowerCase(java.util.Locale.ROOT).endsWith(".md")) {
                    var attrs = Files.readAttributes(child, java.nio.file.attribute.BasicFileAttributes.class,
                            LinkOption.NOFOLLOW_LINKS);
                    if (attrs.isRegularFile()) result.add(path + "\0" + attrs.size() + "\0" + attrs.lastModifiedTime());
                }
            }
        }
    }

    @PostMapping("/api/library/folders")
    @Access(roles = {ADMIN, AUTHOR})
    @ResponseStatus(CREATED)
    public synchronized String createFolder(@RequestAttribute("currentAccount") AccountService.Account user,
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

    private Path trashBin(AccountService.Account user) throws IOException {
        return authorDirectory(authorDirectory(properties.resolvedContentDir().toRealPath(), ".trash"),
                Long.toString(user.id()));
    }

    @GetMapping("/api/library/trash")
    @Access(roles = {ADMIN, AUTHOR})
    public synchronized java.util.List<LibraryTrash.Item> trashItems(
            @RequestAttribute("currentAccount") AccountService.Account user) throws IOException {
        return trash.list(trashBin(user));
    }

    record TrashItem(UUID id) {}

    @PostMapping("/api/library/trash/restore")
    @Access(roles = {ADMIN, AUTHOR})
    public synchronized String restore(@RequestAttribute("currentAccount") AccountService.Account user,
                                       @RequestBody TrashItem input) throws IOException {
        if (input.id() == null) throw new ResponseStatusException(BAD_REQUEST);
        return trash.restore(resolveFolder(user, ""), trashBin(user), input.id());
    }

    @PostMapping("/api/library/trash/purge")
    @Access(roles = {ADMIN, AUTHOR})
    @ResponseStatus(NO_CONTENT)
    public synchronized void purge(@RequestAttribute("currentAccount") AccountService.Account user,
                                   @RequestBody TrashItem input) throws IOException {
        if (input.id() == null) throw new ResponseStatusException(BAD_REQUEST);
        trash.purge(trashBin(user), input.id());
    }

    record TrashRequest(java.util.List<String> paths, java.util.Set<String> files) {}

    @PostMapping("/api/library/trash")
    @Access(roles = {ADMIN, AUTHOR})
    @ResponseStatus(NO_CONTENT)
    public synchronized void moveToTrash(@RequestAttribute("currentAccount") AccountService.Account user,
                                         @RequestBody TrashRequest input) throws IOException {
        if (input.paths() == null || input.paths().isEmpty() || input.files() == null)
            throw new ResponseStatusException(BAD_REQUEST);
        Path root = resolveFolder(user, "");
        var sources = new java.util.ArrayList<Path>();
        for (String path : input.paths()) {
            if (path == null || path.startsWith("/")) throw new ResponseStatusException(BAD_REQUEST);
            boolean folder = path.endsWith("/");
            String relative = folder ? path.substring(0, path.length() - 1) : path;
            int start = relative.lastIndexOf('/') + 1;
            String name = relative.substring(start);
            validate(name);
            Path source = resolveFolder(user, relative.substring(0, start)).resolve(name);
            if (folder ? !Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)
                       : !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS))
                throw new ResponseStatusException(CONFLICT);
            if (sources.stream().anyMatch(p -> source.startsWith(p) || p.startsWith(source)))
                throw new ResponseStatusException(BAD_REQUEST);
            sources.add(source);
        }
        trash.move(user.id(), root, trashBin(user), sources, input);
    }

    record Transfer(String source, String destination, boolean copy) {}

    @PostMapping("/api/library/transfer")
    @Access(roles = {ADMIN, AUTHOR})
    public synchronized String transfer(@RequestAttribute("currentAccount") AccountService.Account user,
                                        @RequestBody Transfer input) throws IOException {
        String source = input.source();
        String destination = "/".equals(input.destination()) ? "" : input.destination();
        if (source == null || source.startsWith("/") || destination == null
                || (!destination.isEmpty() && !destination.endsWith("/"))) throw new ResponseStatusException(BAD_REQUEST);
        boolean folder = source.endsWith("/");
        String relative = folder ? source.substring(0, source.length() - 1) : source;
        int start = relative.lastIndexOf('/') + 1;
        String name = relative.substring(start);
        validate(name);
        if (!folder && !name.toLowerCase(java.util.Locale.ROOT).endsWith(".md"))
            throw new ResponseStatusException(BAD_REQUEST);
        Path root = resolveFolder(user, "");
        Path from = resolveFolder(user, relative.substring(0, start)).resolve(name);
        Path parent = resolveFolder(user, destination);
        if (!(folder ? Files.isDirectory(from, LinkOption.NOFOLLOW_LINKS)
                : Files.isRegularFile(from, LinkOption.NOFOLLOW_LINKS)) || !from.toRealPath().equals(from))
            throw new ResponseStatusException(NOT_FOUND);
        if (parent.startsWith(from)) throw new ResponseStatusException(BAD_REQUEST);
        Path to = parent.resolve(name);
        if (input.copy()) {
            String stem = folder ? name : name.substring(0, name.length() - 3);
            for (int i = 2; Files.exists(to, LinkOption.NOFOLLOW_LINKS); i++)
                to = parent.resolve(stem + " " + i + (folder ? "" : ".md"));
        } else if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
            throw new ResponseStatusException(CONFLICT);
        }
        rename.transfer(user, root, from, to, input.copy());
        return destination + to.getFileName() + (folder ? "/" : "");
    }

    record Rename(String source, String name) {}

    @PostMapping("/api/library/rename")
    @Access(roles = {ADMIN, AUTHOR})
    public synchronized String rename(@RequestAttribute("currentAccount") AccountService.Account user,
                                      @RequestBody Rename input) throws IOException {
        String source = input.source();
        if (source == null || source.startsWith("/") || input.name() == null) throw new ResponseStatusException(BAD_REQUEST);
        boolean folder = source.endsWith("/");
        String relative = folder ? source.substring(0, source.length() - 1) : source;
        if (!folder && !relative.toLowerCase(java.util.Locale.ROOT).endsWith(".md"))
            throw new ResponseStatusException(BAD_REQUEST);
        int index = relative.lastIndexOf('/') + 1;
        String prefix = relative.substring(0, index);
        String leaf = relative.substring(index);
        validate(leaf);
        String name = folder ? input.name() : input.name().replaceFirst("(?i)[.]md$", "");
        validate(name);
        if (!folder) name += leaf.substring(leaf.length() - 3);
        Path root = resolveFolder(user, "");
        Path parent = resolveFolder(user, prefix);
        Path from = parent.resolve(leaf);
        Path to = parent.resolve(name);
        if (!(folder ? Files.isDirectory(from, LinkOption.NOFOLLOW_LINKS)
                : Files.isRegularFile(from, LinkOption.NOFOLLOW_LINKS)) || !from.toRealPath().equals(from))
            throw new ResponseStatusException(NOT_FOUND);
        if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) throw new ResponseStatusException(CONFLICT);
        rename.apply(user, root, from, to);
        return prefix + name + (folder ? "/" : "");
    }

    record ImportFile(String folder, String name, String content) {}

    @PostMapping("/api/library/import")
    @Access(roles = {ADMIN, AUTHOR})
    @ResponseStatus(CREATED)
    public synchronized String importFile(@RequestAttribute("currentAccount") AccountService.Account user,
                                          @RequestBody ImportFile input) throws IOException {
        String folder = "/".equals(input.folder()) ? "" : input.folder();
        String name = input.name();
        if (folder == null || (!folder.isEmpty() && !folder.endsWith("/")) || input.content() == null
                || name == null || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".md"))
            throw new ResponseStatusException(BAD_REQUEST);
        validate(name);
        Path parent = resolveFolder(user, folder);
        String stem = name.substring(0, name.length() - 3);
        String filename = name;
        for (int i = 2; Files.exists(parent.resolve(filename), LinkOption.NOFOLLOW_LINKS); i++)
            filename = stem + " " + i + name.substring(stem.length());
        String source = folder + filename;
        if (source.length() > 512) throw new ResponseStatusException(BAD_REQUEST);
        LocalDate today = LocalDate.now();
        var documents = user.role() == ADMIN ? content.originals() : content.authorNotes(user.id());
        var usedSlugs = documents.stream().map(doc -> doc.post().slug()).collect(java.util.stream.Collectors.toSet());
        String raw = MarkdownImport.prepare(name, input.content(), today, usedSlugs);
        var post = parser.parse(raw, filename, today, source).post();
        if (post.visibility() != Visibility.PRIVATE || post.title().length() > 255 || post.slug().length() > 255)
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        Path temp = Files.createTempFile(parent, ".import-", ".tmp");
        try {
            Files.writeString(temp, raw);
            Files.move(temp, parent.resolve(filename));
        } catch (FileAlreadyExistsException ex) {
            throw new ResponseStatusException(CONFLICT);
        } finally {
            Files.deleteIfExists(temp);
        }
        return source;
    }

    record Draft(String title, String folder, String body, String revision) {}
    record Saved(String source, String revision, long modifiedAt) {}
    private record Edit(long user, Path file, String header, String title, byte[] digest) {}
    record OpenRequest(String source) {}
    record Opened(String title, String body, String revision) {}

    @PostMapping("/api/library/edit")
    @Access(roles = {ADMIN, AUTHOR})
    public Opened open(@RequestAttribute("currentAccount") AccountService.Account user,
                       @RequestBody OpenRequest input, HttpSession session) throws IOException {
        String source = input.source();
        if (source == null || source.startsWith("/") || !source.toLowerCase(java.util.Locale.ROOT).endsWith(".md"))
            throw new ResponseStatusException(BAD_REQUEST);
        int start = source.lastIndexOf('/') + 1;
        String filename = source.substring(start);
        validate(filename);
        Path file = resolveFolder(user, source.substring(0, start)).resolve(filename);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new ResponseStatusException(NOT_FOUND);
        String raw = Files.readString(file);
        var doc = parser.parse(raw, filename, LocalDate.now(), source);
        if (doc.post().visibility() != Visibility.PRIVATE) throw new ResponseStatusException(FORBIDDEN);
        String normalized = raw.replaceFirst("^\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        String header = normalized.substring(0, normalized.length() - doc.body().length());
        String revision = UUID.randomUUID().toString();
        session.setAttribute("edit-" + revision, new Edit(user.id(), file, header, doc.post().title(),
                digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        return new Opened(doc.post().title(), doc.body(), revision);
    }

    private String header(Edit previous, String title) throws IOException {
        String line = "title: " + json.writeValueAsString(title);
        if (previous == null) return "---\n" + line + "\nslug: " + UUID.randomUUID()
                + "\ndate: " + LocalDate.now() + "\nvisibility: private\n---\n\n";
        String original = previous.header();
        if (original.isEmpty()) return "---\n" + line + "\nvisibility: private\n---\n\n";
        if (!original.endsWith("\n")) original += "\n";
        if (previous.title().equals(title)) return original;
        var match = java.util.regex.Pattern.compile("(?m)^title:[ \\t]*(.*)$").matcher(original);
        if (!match.find()) return "---\n" + line + "\n" + original.substring(4);
        if (match.group(1).matches("[|>].*")) throw new ResponseStatusException(BAD_REQUEST);
        return original.substring(0, match.start()) + line + original.substring(match.end());
    }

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
            String header = header(previous, title);
            String raw = header + (draft.body() == null ? "" : draft.body());
            var parsed = parser.parse(raw, name + ".md", LocalDate.now(), source);
            if (parsed.post().visibility() != Visibility.PRIVATE || !title.equals(parsed.post().title()))
                throw new ResponseStatusException(BAD_REQUEST);
            byte[] bytes = raw.getBytes(java.nio.charset.StandardCharsets.UTF_8);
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
            session.setAttribute("edit-" + next, new Edit(user.id(), file, header, title, digest(bytes)));
            return new Saved(folder + file.getFileName(), next, Files.getLastModifiedTime(file).toMillis());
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

    static void validate(String part) {
        if (part.isBlank() || part.startsWith(".") || part.endsWith(".") || !part.equals(part.strip())
                || part.matches("(?s).*[\\p{Cc}<>:\"/\\\\|?*].*")
                || part.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?")) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
    }
}
