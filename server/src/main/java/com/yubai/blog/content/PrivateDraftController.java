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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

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
    private final LibraryFileIndex index;

    PrivateDraftController(ContentProperties properties, ObjectMapper json, MarkdownParser parser,
                           LibraryRename rename, LibraryTrash trash, LibraryFileIndex index) {
        this.index = index;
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
        Path root = resolveFolder(user, "");
        var entries = new LinkedHashMap<String, String>();
        collect(root, root, entries, false);
        return java.util.List.copyOf(entries.keySet());
    }

    private final Map<Long, String> indexedVersions = new HashMap<>();
    private record Batch(UUID id, long started) {}
    private final Map<Long, Batch> batches = new HashMap<>();

    @GetMapping("/api/library/version")
    @Access(roles = {ADMIN, AUTHOR})
    public synchronized String version(@RequestAttribute("currentAccount") AccountService.Account user) throws IOException {
        return synchronizeIndex(user, false);
    }

    private String synchronizeIndex(AccountService.Account user, boolean force) throws IOException {
        Path root = resolveFolder(user, "");
        var entries = new TreeMap<String, String>();
        collect(root, root, entries, true);
        String version = java.util.HexFormat.of().formatHex(digest(json.writeValueAsBytes(entries)));
        if (force || !version.equals(indexedVersions.get(user.id()))) {
            index.reconcile(user.id(), root, entries);
            indexedVersions.put(user.id(), version);
        }
        return version;
    }

    // 原件已经保存或移动后，索引更新失败不能让前端误以为文件操作失败。
    // 使当前批次失效，下一次轮询或导入必须先成功重建索引。
    private void afterFileChange(AccountService.Account user) {
        indexedVersions.remove(user.id());
        batches.remove(user.id());
        try {
            synchronizeIndex(user, true);
        } catch (IOException | org.springframework.dao.DataAccessException ex) {
            logIndexFailure(user.id(), ex);
        }
    }

    private void logIndexFailure(long owner, Exception ex) {
        System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                "文件已写入，索引将在下次同步重试，账号 " + owner, ex);
    }

    private void collect(Path root, Path parent, Map<String, String> result, boolean includeFiles) throws IOException {
        try (var children = Files.newDirectoryStream(parent)) {
            for (Path child : children) {
                String name = child.getFileName().toString();
                if (name.startsWith(".") || Files.isSymbolicLink(child)) continue;
                String path = root.relativize(child).toString().replace('\\', '/');
                if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                    if (!child.toRealPath().equals(child)) continue;
                    result.put(path + "/", "");
                    collect(root, child, result, includeFiles);
                } else if (includeFiles && name.toLowerCase(java.util.Locale.ROOT).endsWith(".md")) {
                    var attrs = Files.readAttributes(child, java.nio.file.attribute.BasicFileAttributes.class,
                            LinkOption.NOFOLLOW_LINKS);
                    if (attrs.isRegularFile()) result.put(path, LibraryFileIndex.stamp(attrs));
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

    Path resolveFolder(AccountService.Account user, String folder) throws IOException {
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
        String restored = trash.restore(resolveFolder(user, ""), trashBin(user), input.id());
        afterFileChange(user);
        return restored;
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
        afterFileChange(user);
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
        afterFileChange(user);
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
        afterFileChange(user);
        return prefix + name + (folder ? "/" : "");
    }

    record ImportFile(String folder, String name, String content, UUID batchId, String subfolder) {}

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
        String subfolder = input.subfolder() == null ? "" : input.subfolder();
        if (folder.length() + subfolder.length() + name.length() > 512)
            throw new ResponseStatusException(BAD_REQUEST);
        String[] parts = subfolder.isEmpty() ? new String[0] : subfolder.split("/", -1);
        for (String part : parts) validate(part);
        if (parts.length > 0) folder += subfolder + "/";
        LocalDate today = LocalDate.now();
        // 同一次多选只核对一次目录，单独请求及超时批次重新核对。
        Batch batch = batches.get(user.id());
        long now = System.nanoTime();
        if (input.batchId() == null || batch == null || !input.batchId().equals(batch.id())
                || now - batch.started() > TimeUnit.MINUTES.toNanos(1)) {
            synchronizeIndex(user, true);
            batches.put(user.id(), new Batch(input.batchId(), now));
        }
        String raw = MarkdownImport.prepare(name, input.content(), today, slug -> index.contains(user.id(), slug));
        var post = parser.parse(raw, name, today, folder + name).post();
        if (post.visibility() != Visibility.PRIVATE || post.title().length() > 255 || post.slug().length() > 255)
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        for (String part : parts) {
            parent = parent.resolve(part);
            if (Files.notExists(parent, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(parent);
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) || !parent.toRealPath().equals(parent))
                throw new ResponseStatusException(CONFLICT);
        }
        String stem = name.substring(0, name.length() - 3);
        String filename = name;
        for (int i = 2; Files.exists(parent.resolve(filename), LinkOption.NOFOLLOW_LINKS); i++)
            filename = stem + " " + i + name.substring(stem.length());
        String source = folder + filename;
        if (source.length() > 512) throw new ResponseStatusException(BAD_REQUEST);
        Path temp = Files.createTempFile(parent, ".import-", ".tmp");
        try {
            Files.writeString(temp, raw);
            index.record(user.id(), source, post.slug(), temp);
            try {
                Files.move(temp, parent.resolve(filename));
            } catch (IOException ex) {
                batches.remove(user.id());
                indexedVersions.remove(user.id());
                synchronizeIndex(user, true);
                throw ex;
            }
            indexedVersions.remove(user.id());
        } catch (FileAlreadyExistsException ex) {
            throw new ResponseStatusException(CONFLICT);
        } finally {
            Files.deleteIfExists(temp);
        }
        return source;
    }

    record Draft(String title, String folder, String body, String revision, Long accountId, UUID creationId, String cover) {}
    record Saved(String source, String revision, long modifiedAt, UUID mediaId) {}
    private record Edit(long user, Path file, String header, String title, byte[] digest) {}
    record OpenRequest(String source) {}
    record Opened(String title, String body, String revision, UUID mediaId, String cover) {}

    private UUID mediaId(String slug) {
        return UUID.nameUUIDFromBytes(slug.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    record Facets(String source, long modifiedAt, String category, java.util.List<String> tags) {}

    @PostMapping("/api/library/facets")
    @Access(roles = {ADMIN, AUTHOR})
    @ResponseStatus(NO_CONTENT)
    public synchronized void setFacets(@RequestAttribute("currentAccount") AccountService.Account user,
                                       @RequestBody Facets input) throws IOException {
        setFacetBatch(user, java.util.List.of(input));
    }

    private record FacetChange(Path file, String before, String updated) {}

    @PostMapping("/api/library/facets/batch")
    @Access(roles = {ADMIN, AUTHOR})
    @ResponseStatus(NO_CONTENT)
    public synchronized void setFacetBatch(@RequestAttribute("currentAccount") AccountService.Account user,
                                           @RequestBody java.util.List<Facets> inputs) throws IOException {
        if (inputs.isEmpty()) throw new ResponseStatusException(BAD_REQUEST);
        var changes = new java.util.ArrayList<FacetChange>();
        var paths = new java.util.HashSet<Path>();
        for (var input : inputs) {
            if (input == null) throw new ResponseStatusException(BAD_REQUEST);
            var change = prepareFacets(user, input);
            if (!paths.add(change.file())) throw new ResponseStatusException(BAD_REQUEST);
            changes.add(change);
        }
        int written = 0;
        try {
            for (var change : changes) {
                LibraryRename.replace(change.file(), change.before(), change.updated());
                written++;
            }
        } catch (IOException | RuntimeException ex) {
            // 仅回退仍是本次写入版本的文件，保留并发的外部编辑。
            for (int i = written - 1; i >= 0; i--) {
                var change = changes.get(i);
                try {
                    LibraryRename.replace(change.file(), change.updated(), change.before());
                } catch (IOException | RuntimeException rollback) {
                    ex.addSuppressed(rollback);
                }
            }
            throw ex;
        } finally {
            if (written > 0) afterFileChange(user);
        }
    }

    private FacetChange prepareFacets(AccountService.Account user, Facets input) throws IOException {
        String source = input.source();
        if (source == null || source.startsWith("/") || !source.toLowerCase(java.util.Locale.ROOT).endsWith(".md")
                || input.category() == null || input.tags() == null || input.tags().contains(null))
            throw new ResponseStatusException(BAD_REQUEST);
        int start = source.lastIndexOf('/') + 1;
        String name = source.substring(start);
        validate(name);
        Path file = resolveFolder(user, source.substring(0, start)).resolve(name);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file)
                || Files.getLastModifiedTime(file).toMillis() != input.modifiedAt())
            throw new ResponseStatusException(CONFLICT);
        String before = Files.readString(file);
        var post = parser.parse(before, name, LocalDate.now(), source).post();
        if (post.visibility() != Visibility.PRIVATE) throw new ResponseStatusException(FORBIDDEN);
        String category = String.join("/", java.util.Arrays.stream(input.category().split("/"))
                .map(String::strip).filter(part -> !part.isEmpty()).toList());
        if (category.isEmpty()) category = "未分类";
        var tags = input.tags().stream().map(String::strip).filter(t -> !t.isEmpty()).distinct().toList();
        String updated = MarkdownFacets.update(before, json.writeValueAsString(category), json.writeValueAsString(tags));
        var check = parser.parse(updated, name, LocalDate.now(), source).post();
        if (check.visibility() != Visibility.PRIVATE || !check.slug().equals(post.slug())
                || !check.category().equals(category) || !check.tags().equals(tags))
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        return new FacetChange(file, before, updated);
    }

    @PostMapping(value = "/api/library/export", produces = "application/octet-stream")
    @Access(roles = {ADMIN, AUTHOR})
    public org.springframework.http.ResponseEntity<byte[]> exportMarkdown(
            @RequestAttribute("currentAccount") AccountService.Account user,
            @RequestBody OpenRequest input) throws IOException {
        String source = input.source();
        if (source == null || source.startsWith("/") || !source.toLowerCase(java.util.Locale.ROOT).endsWith(".md"))
            throw new ResponseStatusException(BAD_REQUEST);
        int start = source.lastIndexOf('/') + 1;
        String name = source.substring(start);
        validate(name);
        Path file = resolveFolder(user, source.substring(0, start)).resolve(name);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file))
            throw new ResponseStatusException(NOT_FOUND);
        var attachment = org.springframework.http.ContentDisposition.attachment()
                .filename(name, java.nio.charset.StandardCharsets.UTF_8).build();
        return org.springframework.http.ResponseEntity.ok().header("Content-Disposition", attachment.toString())
                .cacheControl(org.springframework.http.CacheControl.noStore()).body(Files.readAllBytes(file));
    }

    private Path noteFile(AccountService.Account user, OpenRequest input) throws IOException {
        String source = input.source();
        if (source == null || source.startsWith("/") || !source.toLowerCase(java.util.Locale.ROOT).endsWith(".md"))
            throw new ResponseStatusException(BAD_REQUEST);
        int start = source.lastIndexOf('/') + 1;
        String filename = source.substring(start);
        validate(filename);
        Path file = resolveFolder(user, source.substring(0, start)).resolve(filename);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new ResponseStatusException(NOT_FOUND);
        if (!file.toRealPath().equals(file)) throw new ResponseStatusException(NOT_FOUND);
        return file;
    }

    @PostMapping("/api/library/properties")
    @Access(roles = {ADMIN, AUTHOR})
    public java.util.Map<String, String> properties(@RequestAttribute("currentAccount") AccountService.Account user,
                                                    @RequestBody OpenRequest input) throws IOException {
        Path file = noteFile(user, input);
        String raw = Files.readString(file);
        var doc = parser.parse(raw, file.getFileName().toString(), LocalDate.now(), input.source());
        return java.util.Map.of("yaml", extractHeader(raw, doc.body()));
    }

    private String extractHeader(String raw, String body) {
        String normalized = raw.replaceFirst("^\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        return normalized.substring(0, normalized.length() - body.length());
    }

    @PostMapping("/api/library/edit")
    @Access(roles = {ADMIN, AUTHOR})
    public Opened open(@RequestAttribute("currentAccount") AccountService.Account user,
                       @RequestBody OpenRequest input, HttpSession session) throws IOException {
        Path file = noteFile(user, input);
        String raw = Files.readString(file);
        var doc = parser.parse(raw, file.getFileName().toString(), LocalDate.now(), input.source());
        if (doc.post().visibility() != Visibility.PRIVATE) throw new ResponseStatusException(FORBIDDEN);
        String header = extractHeader(raw, doc.body());
        String revision = UUID.randomUUID().toString();
        session.setAttribute("edit-" + revision, new Edit(user.id(), file, header, doc.post().title(),
                digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        return new Opened(doc.post().title(), doc.body(), revision, mediaId(doc.post().slug()), doc.post().cover());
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
        if (draft.accountId() != null && draft.accountId() != user.id())
            throw new ResponseStatusException(FORBIDDEN);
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
            // 首次创建的响应若丢失，同一会话内重试仍需校验原文件版本，不能再建一份。
            String creation = revision == null && draft.creationId() != null
                    ? "created-" + user.id() + "-" + draft.creationId() : null;
            if (creation != null) revision = (String) session.getAttribute(creation);
            Edit previous = null;
            if (revision != null) {
                if (revision.length() != 36 || !(session.getAttribute("edit-" + revision) instanceof Edit edit)
                        || edit.user() != user.id() || !edit.file().getParent().equals(parent)) {
                    throw new ResponseStatusException(CONFLICT);
                }
                previous = edit;
            }
            String header = header(previous, title);
            String cover = draft.cover();
            if (cover != null) {
                if (!cover.isEmpty() && (!MarkdownParser.draftCover(cover)
                        || cover.startsWith("/") && !cover.startsWith("/api/library/images/" + user.id() + "/")))
                    throw new ResponseStatusException(BAD_REQUEST);
                header = MarkdownFacets.cover(header, cover.isEmpty() ? "" : json.writeValueAsString(cover));
            }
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
            if (creation != null) session.setAttribute(creation, next);
            String saved = folder + file.getFileName();
            indexedVersions.remove(user.id());
            try {
                index.record(user.id(), saved, parsed.post().slug(), file);
            } catch (IOException | org.springframework.dao.DataAccessException ex) {
                batches.remove(user.id());
                logIndexFailure(user.id(), ex);
            }
            return new Saved(saved, next, Files.getLastModifiedTime(file).toMillis(), mediaId(parsed.post().slug()));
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
