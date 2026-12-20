package com.yubai.blog.content;

import com.yubai.blog.account.Access;
import com.yubai.blog.account.AccountService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.*;
import java.nio.file.*;
import java.util.*;

import static com.yubai.blog.account.AccountService.Role.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@Profile("mysql")
@RequestMapping("/api/library/images")
class PrivateImageController {
    private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile(
            "[0-9a-f-]{36}([.](png|jpeg|gif|webp)){1,2}");
    private static final int LIMIT = 10 * 1024 * 1024;
    private final Path root;
    private final PrivateDraftController drafts;

    PrivateImageController(@Value("${blog.media-dir:../media}") String directory, PrivateDraftController drafts) {
        this.drafts = drafts;
        root = Path.of(directory).toAbsolutePath().normalize();
    }

    private Path folder(AccountService.Account account, long owner, UUID article) {
        if (account.id() != owner) throw new ResponseStatusException(FORBIDDEN);
        Path parent = root.resolve(Long.toString(owner));
        Path path = parent.resolve(article.toString());
        if (Files.isSymbolicLink(parent) || Files.isSymbolicLink(path))
            throw new ResponseStatusException(FORBIDDEN);
        return path;
    }

    private String format(byte[] data) {
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var readers = ImageIO.getImageReaders(stream);
            if (readers.hasNext()) {
                var reader = readers.next();
                try {
                    String type = reader.getFormatName().toLowerCase(Locale.ROOT);
                    if (Set.of("jpeg", "png", "gif", "webp").contains(type)) {
                        reader.setInput(stream);
                        if ((long) reader.getWidth(0) * reader.getHeight(0) > 40000000)
                            throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
                        reader.read(0);
                        return type;
                    }
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(UNSUPPORTED_MEDIA_TYPE);
        }
        throw new ResponseStatusException(UNSUPPORTED_MEDIA_TYPE);
    }

    record Item(String url, long size, long modifiedAt, long originalSize, Set<ImageReferences.Reference> references) {}
    record Candidate(String url, long size, long modifiedAt, long originalSize) {}
    record Cleanup(long accountId, List<Candidate> items, String confirmation) {}

    @GetMapping
    @Access(roles = {ADMIN, AUTHOR})
    public ResponseEntity<List<Item>> gallery(@RequestAttribute("currentAccount") AccountService.Account account,
                                              @RequestParam long accountId) throws IOException {
        if (account.id() != accountId) throw new ResponseStatusException(FORBIDDEN);
        synchronized (drafts) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inventory(account));
        }
    }

    private synchronized List<Item> inventory(AccountService.Account account) throws IOException {
        long accountId = account.id();
        var references = ImageReferences.scan(drafts, account);
        Path parent = root.resolve(Long.toString(accountId));
        List<Item> items = new ArrayList<>();
        if (Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) {
            try (var dirs = Files.newDirectoryStream(parent)) {
                for (Path dir : dirs) {
                    String article = dir.getFileName().toString();
                    if (!article.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                            || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
                            || !dir.toRealPath().equals(dir)) continue;
                    Map<String, Item> group = new HashMap<>();
                    try (var files = Files.newDirectoryStream(dir)) {
                        for (Path file : files) {
                            String name = file.getFileName().toString();
                            if (!NAME.matcher(name).matches()) continue;
                            var attr = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class,
                                    LinkOption.NOFOLLOW_LINKS);
                            String url = "/api/library/images/" + accountId + "/" + article + "/" + name;
                            if (attr.isRegularFile()) group.put(name, new Item(url,
                                    attr.size(), attr.lastModifiedTime().toMillis(), 0, references.find(url)));
                        }
                    }
                    for (String name : List.copyOf(group.keySet())) {
                        if (name.lastIndexOf('.') <= 36) continue;
                        Item original = group.remove(name.substring(0, name.lastIndexOf('.')));
                        Item item = group.get(name);
                        if (original != null) group.put(name, new Item(item.url(), item.size(),
                                Math.max(item.modifiedAt(), original.modifiedAt()), original.size(), item.references()));
                    }
                    items.addAll(group.values());
                }
            }
        }
        items.sort(Comparator.comparingLong(Item::modifiedAt).reversed().thenComparing(Item::url));
        return items;
    }

    @PostMapping("/cleanup")
    @Access(roles = {ADMIN, AUTHOR})
    public ResponseEntity<Void> cleanup(@RequestAttribute("currentAccount") AccountService.Account account,
                                         @RequestBody Cleanup request) throws IOException {
        if (request.accountId() != account.id()) throw new ResponseStatusException(FORBIDDEN);
        if (!"永久删除".equals(request.confirmation()) || request.items() == null || request.items().isEmpty()
                || request.items().stream().anyMatch(Objects::isNull)) throw new ResponseStatusException(BAD_REQUEST);
        // 与正文保存、移动和回收站操作共用锁。只使用本次重新枚举出的路径。
        synchronized (drafts) {
            Map<String, Item> current = new HashMap<>();
            for (var item : inventory(account)) current.put(item.url(), item);
            Set<Path> files = new LinkedHashSet<>();
            for (var selected : request.items()) {
                Item item = current.remove(selected.url());
                if (item == null || !item.references().isEmpty() || item.size() != selected.size()
                        || item.originalSize() != selected.originalSize() || item.modifiedAt() != selected.modifiedAt())
                    throw new ResponseStatusException(CONFLICT);
                String relative = item.url().substring("/api/library/images/".length());
                files.add(root.resolve(relative));
                if (item.originalSize() > 0) files.add(root.resolve(relative.substring(0, relative.lastIndexOf('.'))));
            }
            for (Path file : files) {
                if (!file.toRealPath().equals(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    throw new ResponseStatusException(CONFLICT);
            }
            for (Path file : files) Files.delete(file);
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/{owner}/{article}", consumes = "application/octet-stream")
    @Access(roles = {ADMIN, AUTHOR})
    public Map<String, String> upload(@RequestAttribute("currentAccount") AccountService.Account account,
                                      @PathVariable long owner, @PathVariable UUID article,
                                      HttpServletRequest request) throws IOException {
        Path dir = folder(account, owner, article);
        if (request.getContentLengthLong() > LIMIT) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        byte[] bytes = request.getInputStream().readNBytes(LIMIT + 1);
        if (bytes.length > LIMIT) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        return store(dir, owner, article, bytes, null);
    }

    @PostMapping(value = "/{owner}/{article}", consumes = "multipart/form-data")
    @Access(roles = {ADMIN, AUTHOR})
    public Map<String, String> pair(@RequestAttribute("currentAccount") AccountService.Account account,
                                    @PathVariable long owner, @PathVariable UUID article,
                                    @RequestParam MultipartFile image, @RequestParam MultipartFile original)
            throws IOException {
        Path dir = folder(account, owner, article);
        if (image.getSize() > LIMIT || original.getSize() > LIMIT)
            throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        return store(dir, owner, article, image.getBytes(), original.getBytes());
    }

    private synchronized Map<String, String> store(Path dir, long owner, UUID article, byte[] bytes, byte[] original)
            throws IOException {
        String type = format(bytes);
        String id = UUID.randomUUID().toString();
        // 保留原图时，以原图文件名加处理后的扩展名关联两个版本。
        String base = original == null ? id : id + "." + format(original);
        String name = base + "." + type;
        Files.createDirectories(dir);
        if (original != null) Files.write(dir.resolve(base), original, StandardOpenOption.CREATE_NEW);
        try {
            Files.write(dir.resolve(name), bytes, StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            if (original != null) Files.deleteIfExists(dir.resolve(base));
            throw failure;
        }
        return Map.of("url", "/api/library/images/" + owner + "/" + article + "/" + name);
    }

    @GetMapping("/{owner}/{article}/{name}")
    @Access(roles = {ADMIN, AUTHOR})
    public ResponseEntity<byte[]> read(@RequestAttribute("currentAccount") AccountService.Account account,
                                        @PathVariable long owner, @PathVariable UUID article,
                                        @PathVariable String name) throws IOException {
        Path dir = folder(account, owner, article);
        if (!NAME.matcher(name).matches()) throw new ResponseStatusException(NOT_FOUND);
        Path file = dir.resolve(name);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new ResponseStatusException(NOT_FOUND);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.valueOf("image/" + name.substring(name.lastIndexOf('.') + 1)))
                .body(Files.readAllBytes(file));
    }
}
