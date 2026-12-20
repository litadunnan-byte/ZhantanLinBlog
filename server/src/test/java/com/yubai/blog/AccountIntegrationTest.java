package com.yubai.blog;

import com.yubai.blog.account.AccountService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.nio.file.Files;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
@EnabledIfSystemProperty(named = "blog.mysql.test", matches = "true")
@Transactional
class AccountIntegrationTest {
    @org.junit.jupiter.api.io.TempDir
    static java.nio.file.Path directory;

    @org.springframework.test.context.DynamicPropertySource
    static void contentDirectory(org.springframework.test.context.DynamicPropertyRegistry properties) {
        properties.add("blog.content-dir", () -> directory.toString());
        properties.add("blog.media-dir", () -> directory.resolve(".media").toString());
    }

    @Autowired AccountService accounts;
    @Autowired JdbcTemplate db;

    private final String login = "test-" + UUID.randomUUID();
    private final String password = UUID.randomUUID().toString();

    private long admin() {
        return db.queryForList("SELECT user_id FROM user_roles WHERE role_code = 'ADMIN'", Long.class)
                .stream().findFirst().orElseGet(() ->
                        accounts.initializeAdmin("admin-" + login, "测试站长", password).id());
    }

    @Test
    void loginAndLogout(@Autowired MockMvc mvc) throws Exception {
        long operator = admin();
        var author = accounts.createAuthor(operator, login, "示例作者", password, true);
        String body = """
                {"username":"%s","password":"%s","remember":true}
                """.formatted(login, password);
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").header("X-Blog-Request", "1")
                        .contentType("application/json").content(body.replace(password, "incorrect")))
                .andExpect(status().isUnauthorized());
        var result = mvc.perform(post("/api/auth/login").header("X-Blog-Request", "1")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value("示例作者"))
                .andExpect(jsonPath("$.role").value("AUTHOR")).andExpect(jsonPath("$.username").doesNotExist())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=604800")))
                .andReturn();
        var session = (MockHttpSession) result.getRequest().getSession(false);
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
        mvc.perform(post("/api/auth/logout").session(session).header("X-Blog-Request", "1"))
                .andExpect(status().isNoContent());
        assertThat(session.isInvalid()).isTrue();
        accounts.configureAuthor(operator, author.id(), false, true);
        mvc.perform(post("/api/auth/login").header("X-Blog-Request", "1")
                        .contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void permissionsFollowAccountChanges(@Autowired MockMvc mvc) throws Exception {
        long operator = admin();
        var author = accounts.createAuthor(operator, login, "Author", password, true);
        mvc.perform(get("/api/admin/accounts")).andExpect(status().isUnauthorized());
        var adminSession = new MockHttpSession();
        adminSession.setAttribute("accountId", operator);
        adminSession.setAttribute("version", accounts.activeAccount(operator).orElseThrow().sessionVersion());
        mvc.perform(get("/api/admin/accounts").session(adminSession))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$[0].id").exists()).andExpect(jsonPath("$[0].username").doesNotExist());
        var result = mvc.perform(post("/api/auth/login").header("X-Blog-Request", "1")
                        .contentType("application/json").content("""
                        {"username":"%s","password":"%s"}
                        """.formatted(login, password)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reviewRequired").value(true)).andReturn();
        var session = (MockHttpSession) result.getRequest().getSession(false);
        mvc.perform(get("/api/library")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/library").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/library").session(adminSession)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$").isArray());
        mvc.perform(get("/api/library/activity")).andExpect(status().isUnauthorized());
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var own = java.nio.file.Files.createDirectories(directory.resolve(".authors/" + author.id()));
        java.nio.file.Files.writeString(directory.resolve("admin.md"), "# Admin");
        var draft = java.nio.file.Files.writeString(own.resolve("draft.md"), "---\nupdated: 2020-01-01\ncategory: Notes/Sub\ntags: [Test]\n---\n# Author");
        long edited = 1760000000123L;
        java.nio.file.Files.setLastModifiedTime(draft, java.nio.file.attribute.FileTime.fromMillis(edited));
        mvc.perform(get("/api/library/mine").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].category").value("Notes/Sub"))
                .andExpect(jsonPath("$[0].tags[0]").value("Test"))
                .andExpect(jsonPath("$[0].modifiedAt").value(edited))
                .andExpect(jsonPath("$[0].source").value("draft.md")).andExpect(jsonPath("$[1]").doesNotExist());
        String source = "admin.md";
        String action = mapper.writeValueAsString(java.util.Map.of("source", source, "favorite", true));
        mvc.perform(post("/api/library/activity").session(session).header("X-Blog-Request", "1")
                .contentType("application/json").content(action)).andExpect(status().isNotFound());
        mvc.perform(post("/api/library/activity").session(adminSession).header("X-Blog-Request", "1")
                .contentType("application/json").content(action)).andExpect(status().isOk())
                .andExpect(jsonPath("$.favorites").value(org.hamcrest.Matchers.hasItem(source)));
        mvc.perform(post("/api/library/activity").session(adminSession).header("X-Blog-Request", "1")
                .contentType("application/json").content(mapper.writeValueAsString(java.util.Map.of("source", source))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recent[0]").value(source));
        mvc.perform(get("/api/library/activity").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.favorites").isEmpty()).andExpect(jsonPath("$.recent").isEmpty());
        mvc.perform(post("/api/library/activity").session(adminSession).header("X-Blog-Request", "1")
                .contentType("application/json").content(mapper.writeValueAsString(java.util.Map.of("source", source, "favorite", false))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.favorites").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(source))));
        mvc.perform(post("/api/library/activity").session(session).header("X-Blog-Request", "1")
                .contentType("application/json").content(action.replace("admin.md", "draft.md")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.favorites[0]").value("draft.md"));
        mvc.perform(get("/api/admin/accounts").session(session)).andExpect(status().isForbidden());
        accounts.configureAuthor(operator, author.id(), true, false);
        mvc.perform(get("/api/auth/me").session(session)).andExpect(jsonPath("$.reviewRequired").value(false));
        accounts.configureAuthor(operator, author.id(), false, true);
        accounts.configureAuthor(operator, author.id(), true, true);
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void trashChecksWholeBatchBeforeMoving(@Autowired MockMvc mvc) throws Exception {
        long id = admin();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var folder = Files.createDirectory(directory.resolve("discard"));
        var file = Files.writeString(directory.resolve("single.md"), "private body");
        var nested = Files.writeString(folder.resolve("child.md"), "---\nvisibility: public\n---\narticle");
        String url = "/api/library/trash";
        String body = """
                {"paths":["single.md","discard/"],"files":["single.md","discard/child.md"]}
                """;
        mvc.perform(post(url).header("X-Blog-Request","1").contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(body.replace("discard/", "../"))).andExpect(status().isBadRequest());
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(body)).andExpect(status().isForbidden());
        assertThat(file).exists();
        Files.writeString(nested, "private child");
        var extra = Files.writeString(folder.resolve("asset.txt"), "keep");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(body)).andExpect(status().isUnprocessableEntity());
        Files.delete(extra);
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(body.replace("child.md","changed.md"))).andExpect(status().isConflict());
        for (String change : new String[]{"{\"source\":\"single.md\"}", "{\"source\":\"single.md\",\"favorite\":true}"})
            mvc.perform(post("/api/library/activity").session(session).header("X-Blog-Request","1")
                    .contentType("application/json").content(change)).andExpect(status().isOk());
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(body)).andExpect(status().isNoContent());
        assertThat(file).doesNotExist();
        assertThat(folder).doesNotExist();
        assertThat(db.queryForList("SELECT source_path FROM library_file_index WHERE owner_id = ?", String.class, id))
                .doesNotContain("single.md", "discard/child.md");
        try (var entries = Files.list(directory.resolve(".trash").resolve(Long.toString(id)))) {
            var originals = new java.util.HashSet<String>();
            for (var entry : entries.toList()) {
                assertThat(entry.resolve("entry.json")).exists();
                var original = entry.resolve("original");
                originals.add(Files.readString(Files.isDirectory(original) ? original.resolve("child.md") : original));
            }
            assertThat(originals).containsExactlyInAnyOrder("private body", "private child");
        }
        mvc.perform(get("/api/library/activity").session(session))
                .andExpect(jsonPath("$.favorites").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("single.md"))))
                .andExpect(jsonPath("$.recent").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("single.md"))));
        mvc.perform(get("/api/library").session(session)).andExpect(content().string(
                org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private child"))));
    }

    @Test
    void restoreOnlyOwnPrivateItemsWithoutOverwriting(@Autowired MockMvc mvc) throws Exception {
        var session = new MockHttpSession();
        var author = accounts.createAuthor(admin(), login, "恢复测试", password, true);
        session.setAttribute("accountId", author.id());
        session.setAttribute("version", accounts.activeAccount(author.id()).orElseThrow().sessionVersion());
        var root = Files.createDirectories(directory.resolve(".authors/" + author.id()));
        var parent = Files.createDirectory(root.resolve("parent"));
        Files.writeString(parent.resolve("memo.md"), "old");
        Files.writeString(Files.createDirectory(root.resolve("box")).resolve("nested.md"), "inside");
        String url = "/api/library/trash";
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content("""
                        {"paths":["parent/memo.md","box/"],"files":["parent/memo.md","box/nested.md"]}
                        """)).andExpect(status().isNoContent());
        Files.delete(parent);
        Files.writeString(Files.createDirectory(root.resolve("box")).resolve("nested.md"), "existing");
        var result = mvc.perform(get(url).session(session)).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].path").value("box/")).andExpect(jsonPath("$[1].deletedAt").isString())
                .andReturn();
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var items = mapper.readTree(result.getResponse().getContentAsByteArray());
        var other = new MockHttpSession();
        other.setAttribute("accountId", admin());
        other.setAttribute("version", accounts.activeAccount(admin()).orElseThrow().sessionVersion());
        String restore = url + "/restore";
        String box = mapper.writeValueAsString(java.util.Map.of("id", items.get(0).get("id")));
        String memo = mapper.writeValueAsString(java.util.Map.of("id", items.get(1).get("id")));
        mvc.perform(post(restore).session(other).header("X-Blog-Request","1").contentType("application/json")
                .content(box)).andExpect(status().isNotFound());
        mvc.perform(post(restore).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(box)).andExpect(status().isOk()).andExpect(content().string("box/"));
        assertThat(Files.readString(root.resolve("box/nested 2.md"))).isEqualTo("inside");
        assertThat(Files.readString(root.resolve("box/nested.md"))).isEqualTo("existing");
        var original = directory.resolve(".trash/" + author.id() + "/" + items.get(1).get("id").asText() + "/original");
        Files.writeString(original, "---\nvisibility: public\n---\nexternal");
        mvc.perform(post(restore).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(memo)).andExpect(status().isForbidden());
        Files.writeString(original, "old");
        mvc.perform(post(restore).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(memo)).andExpect(status().isOk()).andExpect(content().string("parent/memo.md"));
        assertThat(Files.readString(parent.resolve("memo.md"))).isEqualTo("old");
        mvc.perform(get(url).session(session)).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void restoreFolderAfterRestoringOneVolume(@Autowired MockMvc mvc) throws Exception {
        var author = accounts.createAuthor(admin(), login, "目录合并", password, true);
        var session = new MockHttpSession();
        session.setAttribute("accountId", author.id());
        session.setAttribute("version", accounts.activeAccount(author.id()).orElseThrow().sessionVersion());
        var root = Files.createDirectories(directory.resolve(".authors/" + author.id()));
        var folder = Files.createDirectory(root.resolve("利斯塔"));
        for (String name : java.util.List.of("第一卷", "第二卷", "第三卷", "总纲"))
            Files.writeString(folder.resolve(name + ".md"), name);
        String url = "/api/library/trash";
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var volumes = java.util.List.of("利斯塔/第三卷.md", "利斯塔/第二卷.md", "利斯塔/第一卷.md");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(java.util.Map.of("paths", volumes, "files", volumes))))
                .andExpect(status().isNoContent());
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content("""
                        {"paths":["利斯塔/"],"files":["利斯塔/总纲.md"]}
                        """)).andExpect(status().isNoContent());
        var items = mapper.readTree(mvc.perform(get(url).session(session)).andReturn().getResponse().getContentAsByteArray());
        var ids = new java.util.HashMap<String,String>();
        items.forEach(item -> ids.put(item.get("path").asText(), item.get("id").asText()));
        for (String path : java.util.List.of("利斯塔/第三卷.md", "利斯塔/")) {
            mvc.perform(post(url + "/restore").session(session).header("X-Blog-Request","1").contentType("application/json")
                    .content(mapper.writeValueAsBytes(java.util.Map.of("id", ids.get(path)))))
                    .andExpect(status().isOk());
            assertThat(Files.readString(folder.resolve("第三卷.md"))).isEqualTo("第三卷");
        }
        assertThat(Files.readString(folder.resolve("总纲.md"))).isEqualTo("总纲");
        assertThat(root.resolve("利斯塔 2")).doesNotExist();
        assertThat(db.queryForList("SELECT source_path FROM library_file_index WHERE owner_id = ?", String.class, author.id()))
                .containsExactlyInAnyOrder("利斯塔/第三卷.md", "利斯塔/总纲.md");
        mvc.perform(get(url).session(session)).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void purgeOnlySelectedTrashItemOfCurrentAccount(@Autowired MockMvc mvc) throws Exception {
        long owner = accounts.createAuthor(admin(), login, "回收站测试", password, true).id();
        var session = new MockHttpSession();
        session.setAttribute("accountId", owner);
        session.setAttribute("version", accounts.activeAccount(owner).orElseThrow().sessionVersion());
        var root = Files.createDirectories(directory.resolve(".authors/" + owner));
        Files.writeString(Files.createDirectories(root.resolve("box/sub")).resolve("one.md"), "old");
        Files.writeString(root.resolve("keep.md"), "keep");
        String url = "/api/library/trash";
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content("""
                        {"paths":["box/","keep.md"],"files":["box/sub/one.md","keep.md"]}
                        """)).andExpect(status().isNoContent());
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var items = mapper.readTree(mvc.perform(get(url).session(session)).andReturn().getResponse().getContentAsByteArray());
        var id = items.get(0).get("id").asText();
        var entry = directory.resolve(".trash/" + owner + "/" + id);
        var current = Files.writeString(Files.createDirectories(root.resolve("box/sub")).resolve("one.md"), "new");
        String body = mapper.writeValueAsString(java.util.Map.of("id", id));
        String purge = url + "/purge";
        var other = new MockHttpSession();
        other.setAttribute("accountId", admin());
        other.setAttribute("version", accounts.activeAccount(admin()).orElseThrow().sessionVersion());
        mvc.perform(post(purge).header("X-Blog-Request","1").contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(purge).session(other).header("X-Blog-Request","1").contentType("application/json").content(body))
                .andExpect(status().isNotFound());
        var unexpected = Files.writeString(entry.resolve("original/extra.txt"), "unexpected");
        mvc.perform(post(purge).session(session).header("X-Blog-Request","1").contentType("application/json").content(body))
                .andExpect(status().isConflict());
        assertThat(entry.resolve("original/sub/one.md")).exists();
        Files.delete(unexpected);
        mvc.perform(post(purge).session(session).header("X-Blog-Request","1").contentType("application/json").content(body))
                .andExpect(status().isNoContent());
        assertThat(entry).doesNotExist();
        assertThat(Files.readString(current)).isEqualTo("new");
        mvc.perform(get(url).session(session)).andExpect(jsonPath("$[0].path").value("keep.md"));
        mvc.perform(post(purge).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(java.util.Map.of("id", items.get(1).get("id")))))
                .andExpect(status().isNoContent());
        mvc.perform(get(url).session(session)).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void versionTracksOnlyVisibleLibraryFiles(@Autowired MockMvc mvc) throws Exception {
        long id = accounts.createAuthor(admin(), login, "文件同步", password, true).id();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        String url = "/api/library/version";
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        var root = Files.createDirectories(directory.resolve(".authors/" + id));
        var empty = mvc.perform(get(url).session(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(empty).matches("[0-9a-f]{64}");
        Files.writeString(root.resolve(".hidden.md"), "ignore");
        Files.writeString(root.resolve("image.txt"), "ignore");
        Files.writeString(directory.resolve("other-library.md"), "ignore");
        mvc.perform(get(url).session(session)).andExpect(content().string(empty));
        var folder = Files.createDirectory(root.resolve("sub"));
        var withFolder = mvc.perform(get(url).session(session)).andReturn().getResponse().getContentAsString();
        assertThat(withFolder).isNotEqualTo(empty);
        var file = Files.writeString(folder.resolve("one.md"), "body");
        var first = mvc.perform(get(url).session(session)).andReturn().getResponse().getContentAsString();
        assertThat(first).isNotEqualTo(withFolder);
        String select = "SELECT slug FROM library_file_index WHERE owner_id = ?";
        assertThat(db.queryForList(select, String.class, id)).containsExactly("one");
        Files.writeString(file, "---\nslug: External-Update\n---\nnew body");
        mvc.perform(get(url).session(session)).andExpect(content().string(org.hamcrest.Matchers.not(first)));
        assertThat(db.queryForList(select, String.class, id)).containsExactly("external-update");
        Files.delete(file);
        mvc.perform(get(url).session(session)).andExpect(content().string(withFolder));
        assertThat(db.queryForList(select, String.class, id)).isEmpty();
    }

    @Test
    void indexedImportChecksExistingAndSameBatchSlugsPerOwner(@Autowired MockMvc mvc) throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        String existing = UUID.randomUUID().toString();
        String shared = UUID.randomUUID().toString();
        Files.writeString(directory.resolve("admin-only.md"), "---\nslug: " + shared + "\n---\n");
        var adminSession = new MockHttpSession();
        adminSession.setAttribute("accountId", admin());
        adminSession.setAttribute("version", accounts.activeAccount(admin()).orElseThrow().sessionVersion());
        mvc.perform(get("/api/library/version").session(adminSession)).andExpect(status().isOk());

        long id = accounts.createAuthor(admin(), login, "索引测试", password, true).id();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var root = Files.createDirectories(directory.resolve(".authors/" + id));
        Files.writeString(root.resolve("old.md"), "\uFEFF---\r\nslug: " + existing + "\r\n---\r\n");
        var batch = UUID.randomUUID();
        for (String slug : java.util.List.of(existing, shared, shared)) {
            var input = java.util.Map.of("folder", "/", "name", "test.md", "batchId", batch,
                    "content", "---\nslug: " + slug + "\n---\ntext");
            mvc.perform(post("/api/library/import").session(session).header("X-Blog-Request","1")
                    .contentType("application/json").content(mapper.writeValueAsBytes(input)))
                    .andExpect(status().isCreated());
        }
        var slugs = db.queryForList("SELECT slug FROM library_file_index WHERE owner_id = ?", String.class, id);
        assertThat(slugs).hasSize(4).doesNotHaveDuplicates().contains(existing, shared);
        assertThat(Files.readString(root.resolve("test.md"))).doesNotContain(existing);
        assertThat(Files.readString(root.resolve("test 2.md"))).contains(shared);
        assertThat(Files.readString(root.resolve("test 3.md"))).doesNotContain(shared);
        assertThat(db.queryForList("SELECT source_path FROM library_file_index WHERE owner_id = ?", String.class, id))
                .containsExactlyInAnyOrder("old.md", "test.md", "test 2.md", "test 3.md");
    }

    @Test
    void folderImportMergesSafelyAndIndexesNestedFiles(@Autowired MockMvc mvc) throws Exception {
        long id = accounts.createAuthor(admin(), login, "目录导入", password, true).id();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var base = Files.createDirectories(directory.resolve(".authors/" + id + "/笔记"));
        var original = Files.writeString(Files.createDirectories(base.resolve("作品/卷一")).resolve("序.md"), "原稿");
        String slug = UUID.randomUUID().toString();
        var data = new java.util.HashMap<>(java.util.Map.of("folder", "笔记/", "name", "序.md",
                "batchId", UUID.randomUUID().toString(), "content", "---\nslug: " + slug + "\nvisibility: public\n---\n正文"));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        for (String subfolder : java.util.List.of("作品/卷一", "作品/卷二/附录")) {
            data.put("subfolder", subfolder);
            mvc.perform(post("/api/library/import").session(session).header("X-Blog-Request","1")
                    .contentType("application/json").content(mapper.writeValueAsBytes(data))).andExpect(status().isCreated());
        }
        assertThat(Files.readString(original)).isEqualTo("原稿");
        assertThat(Files.readString(base.resolve("作品/卷一/序 2.md"))).contains(slug, "visibility: private");
        assertThat(Files.readString(base.resolve("作品/卷二/附录/序.md"))).doesNotContain(slug).contains("正文");
        assertThat(db.queryForList("SELECT source_path FROM library_file_index WHERE owner_id = ?", String.class, id))
                .containsExactlyInAnyOrder("笔记/作品/卷一/序.md", "笔记/作品/卷一/序 2.md", "笔记/作品/卷二/附录/序.md");
        for (String invalid : java.util.List.of("新目录/../逃逸", "/根", "作品/.trash", "a\\b", "a//b")) {
            data.put("subfolder", invalid);
            mvc.perform(post("/api/library/import").session(session).header("X-Blog-Request","1")
                    .contentType("application/json").content(mapper.writeValueAsBytes(data))).andExpect(status().isBadRequest());
        }
        assertThat(base.resolve("新目录")).doesNotExist();
    }

    @Test
    void changePrivateFacetsWithoutChangingBody(@Autowired MockMvc mvc) throws Exception {
        long id = accounts.createAuthor(admin(), login, "分类测试", password, true).id();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var root = Files.createDirectories(directory.resolve(".authors/" + id));
        var file = Files.writeString(root.resolve("one.md"),
                "\uFEFF---\r\ntitle: Test\r\ncategory: old\r\ntags:\r\n- old\r\ncustom: 42 # keep\r\n---\r\n正文");
        var input = new java.util.HashMap<String,Object>();
        input.put("source", "one.md");
        input.put("category", "作品 / 设定");
        input.put("tags", java.util.List.of("甲","乙","甲"));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        String url = "/api/library/facets";
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(input))).andExpect(status().isConflict());
        input.put("modifiedAt", Files.getLastModifiedTime(file).toMillis());
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(input))).andExpect(status().isNoContent());
        assertThat(Files.readString(file)).contains("作品/设定","[\"甲\",\"乙\"]","title: Test")
                .doesNotContain("old").endsWith("custom: 42 # keep\r\n---\r\n正文");
        Files.writeString(file, "---\nvisibility: public\n---\ntext");
        input.put("modifiedAt", Files.getLastModifiedTime(file).toMillis());
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(input))).andExpect(status().isForbidden());
    }

    @Test
    void facetBatchChecksEveryFileBeforeWriting(@Autowired MockMvc mvc) throws Exception {
        long id = accounts.createAuthor(admin(), login, "批量分类测试", password, true).id();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var root = Files.createDirectories(directory.resolve(".authors/" + id));
        var one = Files.writeString(root.resolve("a.md"), "alpha");
        var two = Files.writeString(root.resolve("b.md"), "---\ntags: [old, new]\n---\nbeta");
        String url = "/api/library/facets/batch";
        String json = """
                [{"source":"a.md","modifiedAt":%d,"category":"作品/小说","tags":["new","new"]},
                 {"source":"b.md","modifiedAt":%d,"category":"","tags":[]}]
                """;
        long first = Files.getLastModifiedTime(one).toMillis();
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(json.formatted(first, 0))).andExpect(status().isConflict());
        assertThat(Files.readString(one)).isEqualTo("alpha");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(json.formatted(first, Files.getLastModifiedTime(two).toMillis())))
                .andExpect(status().isNoContent());
        assertThat(Files.readString(one)).contains("作品/小说", "tags: [\"new\"]").endsWith("alpha");
        assertThat(Files.readString(two)).contains("未分类", "tags: []").endsWith("beta");
    }

    @Test
    void exportReturnsOwnOriginalBytes(@Autowired MockMvc mvc) throws Exception {
        long id = accounts.createAuthor(admin(), login, "导出测试", password, true).id();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var root = Files.createDirectories(directory.resolve(".authors/" + id + "/作品"));
        var file = Files.writeString(root.resolve("序.md"), "\uFEFF---\r\ntitle: 导出\r\n---\r\n原文");
        String url = "/api/library/export";
        String body = "{\"source\":\"作品/序.md\"}";
        mvc.perform(post(url).header("X-Blog-Request","1").contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(content().bytes(Files.readAllBytes(file)))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")));
        for (String invalid : java.util.List.of("作品/", "../other.md", ".trash/other.md", "x.txt")) {
            mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                    .content("{\"source\":\"" + invalid + "\"}")).andExpect(status().isBadRequest());
        }
    }

    @Test
    void importMarkdownAsPrivate(@Autowired MockMvc mvc) throws Exception {
        long id = accounts.createAuthor(admin(), login, "导入测试", password, true).id();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var folder = Files.createDirectories(directory.resolve(".authors/" + id + "/小说"));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var data = new java.util.HashMap<>(java.util.Map.of("folder", "小说/", "name", "总纲.md", "content", "# 原文\n尾行"));
        String url = "/api/library/import";
        mvc.perform(post(url).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(data))).andExpect(status().isUnauthorized());
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(data))).andExpect(status().isCreated());
        var raw = Files.readString(folder.resolve("总纲.md"));
        assertThat(raw).startsWith("---\n").contains("title: 总纲", "visibility: private", java.time.LocalDate.now().toString())
                .containsPattern("slug: [a-f0-9-]{36}").endsWith("---\n# 原文\n尾行");
        data.put("content", "\uFEFF---\r\ntitle: 旧标题\r\nslug: ab123456-1234-4abc-8abc-123456789abc\r\ndate: 2023-05-06\r\nvisibility: public\r\ntags: [标签]\r\n---\r\n正文");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(data))).andExpect(status().isCreated());
        assertThat(Files.readString(folder.resolve("总纲 2.md"))).contains("旧标题", "slug: ab123456-1234-4abc-8abc-123456789abc", "2023-05-06",
                "visibility: private", "标签").doesNotContain("public").endsWith("正文");
        assertThat(Files.readString(folder.resolve("总纲.md"))).isEqualTo(raw);
        // 重复导入同一文件时保留标题，文件名递增，slug 重新生成。
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(data))).andExpect(status().isCreated());
        String duplicate = Files.readString(folder.resolve("总纲 3.md"));
        assertThat(duplicate).doesNotContain("ab123456-1234-4abc-8abc-123456789abc").contains("title: 旧标题").containsPattern("slug: [a-f0-9-]{36}");
        assertThat(Files.readString(folder.resolve("总纲 2.md"))).contains("slug: ab123456-1234-4abc-8abc-123456789abc");

        data.put("folder", "/");
        data.put("content", "---\ntitle: 旧标题\nslug: AB123456-1234-4ABC-8ABC-123456789ABC\n---\n其他目录");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(data))).andExpect(status().isCreated());
        var rootFile = folder.getParent().resolve("总纲.md");
        assertThat(Files.readString(rootFile)).contains("title: 旧标题").containsPattern("slug: [a-f0-9-]{36}");
        data.put("content", "---\ntitle: 旧标题\nslug: Short-1\n---\n短标识");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(data))).andExpect(status().isCreated());
        assertThat(Files.readString(folder.getParent().resolve("总纲 2.md"))).doesNotContain("Short-1")
                .containsPattern("slug: [a-f0-9-]{36}");
        data.put("content", "---\ntitle: \nslug: ''\ndate:\ncategory: 作品\n---\n内容");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(data))).andExpect(status().isCreated());
        assertThat(Files.readString(folder.getParent().resolve("总纲 3.md"))).contains("title: 总纲", "category: 作品",
                "visibility: private", java.time.LocalDate.now().toString()).containsPattern("slug: [a-f0-9-]{36}");
        data.put("content", "---\ntags: [oops\n---\n正文");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsBytes(data))).andExpect(status().isUnprocessableEntity());
        for (String invalid : java.util.List.of("../file.md", "file.exe", ".hidden.md")) {
            data.put("name", invalid);
            mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                    .content(mapper.writeValueAsBytes(data))).andExpect(status().isBadRequest());
        }
    }

    @Test
    void transferPrivateNotes(@Autowired MockMvc mvc) throws Exception {
        var session = new MockHttpSession();
        long id = admin();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var parent = java.nio.file.Files.createDirectories(directory.resolve("transfer"));
        java.nio.file.Files.createDirectories(parent.resolve("child"));
        java.nio.file.Files.writeString(parent.resolve("one.md"), "[two](two.md)");
        java.nio.file.Files.writeString(parent.resolve("two.md"), "[one](one.md)");
        String url = "/api/library/transfer";
        var input = new java.util.HashMap<String,Object>();
        input.put("source", "transfer/one.md");
        input.put("destination","transfer/child/");
        input.put("copy",false);
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(input))).andExpect(status().isOk());
        assertThat(java.nio.file.Files.readString(parent.resolve("child/one.md"))).contains("(../two.md)");
        assertThat(java.nio.file.Files.readString(parent.resolve("two.md"))).contains("(child/one.md)");
        input.put("copy",true);
        input.put("source","transfer/");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(input))).andExpect(status().isBadRequest());
        input.put("destination","/");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(input))).andExpect(status().isOk())
                .andExpect(content().string("transfer 2/"));
        assertThat(directory.resolve("transfer 2/child/one.md")).exists();
        assertThat(db.queryForList("SELECT source_path FROM library_file_index WHERE owner_id = ?", String.class, id))
                .contains("transfer/child/one.md", "transfer 2/child/one.md").doesNotContain("transfer/one.md");
        assertThat(parent.resolve("child/one.md")).exists();
    }

    @Test
    void renamePrivateFiles(@Autowired MockMvc mvc) throws Exception {
        long id = admin();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var parent = java.nio.file.Files.createDirectories(directory.resolve("rename"));
        java.nio.file.Files.writeString(parent.resolve("first.md"), "body");
        var ref = java.nio.file.Files.writeString(directory.resolve("ref.md"), "[[rename/first]] [link](rename/first.md)");
        mvc.perform(post("/api/library/activity").session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(java.util.Map.of("source","rename/first.md","favorite",true))))
                .andExpect(status().isOk());
        String url = "/api/library/rename";
        var input = java.util.Map.of("source","rename/first.md","name","second");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(input))).andExpect(status().isOk());
        assertThat(java.nio.file.Files.readString(parent.resolve("second.md"))).contains("title: \"first\"");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(java.util.Map.of("source","rename/","name","renamed"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/library/activity").session(session))
                .andExpect(jsonPath("$.favorites").value(org.hamcrest.Matchers.hasItem("renamed/second.md")));
        assertThat(java.nio.file.Files.readString(ref)).contains("[[renamed/second]]", "(renamed/second.md)");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(java.util.Map.of("source","renamed/","name","../bad"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void reopenPrivateNote(@Autowired MockMvc mvc) throws Exception {
        long id = admin();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var file = directory.resolve("edit.md");
        String endpoint = "/api/library/edit";
        String input = mapper.writeValueAsString(java.util.Map.of("source", "edit.md"));
        java.nio.file.Files.writeString(file, "---\nvisibility: public\n---\npublic");
        mvc.perform(post(endpoint).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(input)).andExpect(status().isForbidden());
        java.nio.file.Files.writeString(file, "---\ntitle: Original\ncustom: [x, y] # keep\nvisibility: private\n---\nbody");
        mvc.perform(post("/api/library/properties").session(session).header("X-Blog-Request","1")
                .contentType("application/json").content(input)).andExpect(status().isOk())
                .andExpect(jsonPath("$.yaml").value("---\ntitle: Original\ncustom: [x, y] # keep\nvisibility: private\n---\n"));
        var result = mvc.perform(post(endpoint).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(input)).andExpect(status().isOk()).andExpect(jsonPath("$.body").value("body")).andReturn();
        String revision = mapper.readTree(result.getResponse().getContentAsByteArray()).get("revision").asText();
        mvc.perform(post("/api/library/drafts").session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(java.util.Map.of("title","Revised","body","new body","revision",revision))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.source").value("edit.md"));
        assertThat(java.nio.file.Files.readString(file)).contains("custom: [x, y] # keep", "Revised", "new body");
    }

    @Test
    void cleanupRechecksAllReferencesBeforeDeletingPairs(@Autowired MockMvc mvc) throws Exception {
        long id = admin();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        String article = UUID.randomUUID().toString();
        var dir = Files.createDirectories(directory.resolve(".media/" + id + "/" + article));
        String base = "/api/library/images/" + id + "/" + article + "/";
        String original = UUID.randomUUID() + ".png";
        String derived = original + ".webp";
        String single = UUID.randomUUID() + ".png";
        for (var name : java.util.List.of(original, derived, single)) Files.writeString(dir.resolve(name), "fixture");
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var gallery = "/api/library/images?accountId=" + id;
        var list = mapper.readTree(mvc.perform(get(gallery).session(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        var selected = mapper.createArrayNode();
        for (var item : list) {
            if (item.get("url").asText().startsWith(base)) {
                ((com.fasterxml.jackson.databind.node.ObjectNode) item).remove("references");
                selected.add(item);
            }
        }
        assertThat(selected.size()).isEqualTo(2);
        String cleanup = "/api/library/images/cleanup";
        String payload = mapper.writeValueAsString(java.util.Map.of("accountId", id, "items", selected, "confirmation", "永久删除"));
        var note = directory.resolve(article + ".md");
        var trash = Files.createDirectories(directory.resolve(".trash/" + id + "/" + UUID.randomUUID()));
        Files.writeString(trash.resolve("entry.json"), "{\"path\":\"protected.md\",\"deletedAt\":\"2026-01-01\"}");
        Files.writeString(trash.resolve("original"), "![x](" + base + original + ")");
        for (String text : java.util.List.of("no live reference", "---\ncover: " + base + derived + "\n---\n",
                "---\nvisibility: public\n---\n![x](" + base + single + ")")) {
            Files.writeString(note, text);
            mvc.perform(post(cleanup).session(session).header("X-Blog-Request","1")
                    .contentType("application/json").content(payload)).andExpect(status().isConflict());
            assertThat(dir.resolve(single)).exists();
            assertThat(dir.resolve(derived)).exists();
            assertThat(dir.resolve(original)).exists();
            Files.writeString(trash.resolve("original"), "no reference");
        }
        Files.writeString(note, "~~~\n![example](" + base + single + ")\n~~~");
        mvc.perform(post(cleanup).session(session).header("X-Blog-Request","1")
                .contentType("application/json").content(payload.replace("永久删除", ""))).andExpect(status().isBadRequest());
        mvc.perform(post(cleanup).session(session).header("X-Blog-Request","1")
                .contentType("application/json").content(payload)).andExpect(status().isNoContent());
        assertThat(dir.resolve(single)).doesNotExist();
        assertThat(dir.resolve(derived)).doesNotExist();
        assertThat(dir.resolve(original)).doesNotExist();
        Files.delete(trash.resolve("original"));
        Files.delete(trash.resolve("entry.json"));
        Files.delete(trash);
        Files.delete(note);
    }

    @Test
    void privateImages(@Autowired MockMvc mvc) throws Exception {
        long id = admin();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        String path = "/api/library/images/" + id + "/" + UUID.randomUUID();
        var bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, 1), "png", bytes);
        mvc.perform(post(path).session(session).header("X-Blog-Request","1")
                .contentType("application/octet-stream").content("<svg/>")).andExpect(status().isUnsupportedMediaType());
        String response = mvc.perform(post(path).session(session).header("X-Blog-Request","1")
                .contentType("application/octet-stream").content(bytes.toByteArray()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String url = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response).get("url").asText();
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(url.replace("/images/" + id, "/images/" + (id + 1))).session(session))
                .andExpect(status().isForbidden());
        mvc.perform(get(url).session(session)).andExpect(status().isOk())
                .andExpect(content().contentType("image/png")).andExpect(content().bytes(bytes.toByteArray()));
        byte[] webp = java.util.Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA");
        String pair = mvc.perform(multipart(path).file("image", webp).file("original", bytes.toByteArray())
                .session(session).header("X-Blog-Request","1")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String derived = new com.fasterxml.jackson.databind.ObjectMapper().readTree(pair).get("url").asText();
        assertThat(derived).endsWith(".png.webp");
        mvc.perform(get(derived).session(session)).andExpect(content().contentType("image/webp"))
                .andExpect(content().bytes(webp));
        String original = derived.substring(0, derived.lastIndexOf('.'));
        mvc.perform(get(original)).andExpect(status().isUnauthorized());
        mvc.perform(get(original).session(session)).andExpect(content().bytes(bytes.toByteArray()));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var payload = new java.util.HashMap<String, String>();
        payload.put("title", "Cover test");
        payload.put("body", "![photo](" + derived + ")");
        payload.put("cover", derived.replace("/images/" + id, "/images/" + (id + 1)));
        mvc.perform(post("/api/library/drafts").session(session).header("X-Blog-Request","1")
                .contentType("application/json").content(mapper.writeValueAsBytes(payload))).andExpect(status().isBadRequest());
        payload.put("cover", derived);
        mvc.perform(post("/api/library/drafts").session(session).header("X-Blog-Request","1")
                .contentType("application/json").content(mapper.writeValueAsBytes(payload))).andExpect(status().isOk());
        mvc.perform(post("/api/library/edit").session(session).header("X-Blog-Request","1")
                .contentType("application/json").content("{\"source\":\"Cover test.md\"}"))
                .andExpect(jsonPath("$.cover").value(derived));
        String gallery = "/api/library/images?accountId=";
        mvc.perform(get(gallery + id)).andExpect(status().isUnauthorized());
        mvc.perform(get(gallery + (id + 1)).session(session)).andExpect(status().isForbidden());
        var responseList = mvc.perform(get(gallery + id).session(session)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse();
        var entries = new com.fasterxml.jackson.databind.ObjectMapper().readTree(responseList.getContentAsString());
        var urls = entries.findValuesAsText("url");
        assertThat(urls).contains(url, derived).doesNotContain(original);
    }

    @Test
    void privateRecoveryAndCreateRetry(@Autowired MockMvc mvc) throws Exception {
        long id = admin();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        String url = "/api/library/recovery-key?accountId=";
        mvc.perform(post(url + id).header("X-Blog-Request","1")).andExpect(status().isUnauthorized());
        mvc.perform(post(url + (id + 1)).session(session).header("X-Blog-Request","1"))
                .andExpect(status().isForbidden());
        byte[] key = mvc.perform(post(url + id).session(session).header("X-Blog-Request","1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(key).hasSize(32);
        mvc.perform(post(url + id).session(session).header("X-Blog-Request","1"))
                .andExpect(content().bytes(key));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        UUID creation = UUID.randomUUID();
        for (String body : java.util.List.of("first", "recovered")) {
            mvc.perform(post("/api/library/drafts").session(session).header("X-Blog-Request","1")
                    .contentType("application/json").content(mapper.writeValueAsString(java.util.Map.of(
                            "accountId", id, "creationId", creation, "title", "Retry", "body", body))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.source").value("Retry.md"));
        }
        assertThat(java.nio.file.Files.readString(directory.resolve("Retry.md"))).endsWith("recovered");
        assertThat(directory.resolve("Retry 2.md")).doesNotExist();
    }

    @Test
    void privateDraftSaves(@Autowired MockMvc mvc) throws Exception {
        long id = admin();
        var session = new MockHttpSession();
        session.setAttribute("accountId", id);
        session.setAttribute("version", accounts.activeAccount(id).orElseThrow().sessionVersion());
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var values = new java.util.HashMap<String, String>();
        values.put("title", "New");
        values.put("body", "---\nvisibility: public\n---\nsecret");
        String folders = "/api/library/folders";
        String child = mapper.writeValueAsString(java.util.Map.of("parent", "/", "name", "sub"));
        mvc.perform(get(folders)).andExpect(status().isUnauthorized());
        mvc.perform(post(folders).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(child.replace("sub", "../bad"))).andExpect(status().isBadRequest());
        mvc.perform(post(folders).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(child)).andExpect(status().isCreated()).andExpect(content().string("sub/"));
        mvc.perform(post(folders).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(child)).andExpect(status().isConflict());
        mvc.perform(get(folders).session(session)).andExpect(jsonPath("$").value(org.hamcrest.Matchers.hasItem("sub/")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(".authors"))));
        var parent = directory.resolve("sub");
        String url = "/api/library/drafts";
        values.put("folder", "../");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(values))).andExpect(status().isBadRequest());
        values.put("folder", "sub/");
        for (int i = 0; i < 3; i++) {
            var response = mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                    .content(mapper.writeValueAsString(values))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.source").value(i == 0 ? "sub/New.md" : "sub/New 2.md")).andReturn();
            if (i > 0) {
                values.put("revision", mapper.readTree(response.getResponse().getContentAsByteArray()).get("revision").asText());
                values.put("title", "Changed");
            }
        }
        var file = parent.resolve("New 2.md");
        assertThat(java.nio.file.Files.readString(file)).contains("Changed", "visibility: private");
        mvc.perform(get("/api/posts/search/index")).andExpect(content().string(org.hamcrest.Matchers.not(
                org.hamcrest.Matchers.containsString("secret"))));
        java.nio.file.Files.writeString(file, "external");
        mvc.perform(post(url).session(session).header("X-Blog-Request","1").contentType("application/json")
                .content(mapper.writeValueAsString(values))).andExpect(status().isConflict());
        assertThat(java.nio.file.Files.readString(file)).isEqualTo("external");
    }

    @Test
    void authorLifecycle() {
        long admin = admin();
        var author = accounts.createAuthor(admin, login, "作者", password, true);
        assertThat(author.role()).isEqualTo(AccountService.Role.AUTHOR);
        assertThat(author.reviewRequired()).isTrue();
        assertThat(accounts.listAccounts(admin)).contains(author);
        assertThat(accounts.verify(login, password)).contains(author);
        assertThat(accounts.verify(login, "incorrect")).isEmpty();
        assertThat(db.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, author.id()))
                .doesNotContain(password);
        var updated = accounts.updateProfile(author.id(), "新昵称", "测试简介");
        assertThat(updated.nickname()).isEqualTo("新昵称");
        assertThat(updated.bio()).isEqualTo("测试简介");
        accounts.configureAuthor(admin, author.id(), false, true);
        assertThat(accounts.verify(login, password)).isEmpty();
        var enabled = accounts.configureAuthor(admin, author.id(), true, false);
        assertThat(enabled.reviewRequired()).isFalse();
        assertThat(accounts.verify(login, password)).contains(enabled);
    }

    @Test
    void authorCannotManageUsers() {
        var author = accounts.createAuthor(admin(), login, "作者", password, true);
        assertThatIllegalStateException().isThrownBy(() -> accounts.listAccounts(author.id()));
        assertThatIllegalStateException().isThrownBy(() ->
                accounts.createAuthor(author.id(), "another-" + login, "作者", password, false));
    }

    @Test
    void cannotReplaceAdminOrDisableItAsAnAuthor() {
        long admin = admin();
        assertThatIllegalArgumentException().isThrownBy(() -> accounts.configureAuthor(admin, admin, false, true));
        assertThatIllegalStateException().isThrownBy(() -> accounts.initializeAdmin(login, "重复", password));
    }

    @Test
    void duplicateUsernameIsRejected() {
        long admin = admin();
        accounts.createAuthor(admin, login, "作者", password, true);
        assertThatThrownBy(() -> accounts.createAuthor(admin, login, "重复", password, true))
                .isInstanceOf(DuplicateKeyException.class);
    }
}
