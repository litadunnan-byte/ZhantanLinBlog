package com.yubai.blog.content;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContentServiceTest {

    @TempDir
    Path contentDir;

    private ContentService service() {
        return new ContentService(new ContentProperties(contentDir.toString()), new MarkdownParser());
    }

    private void write(String relativePath, String content) throws IOException {
        Path file = contentDir.resolve(relativePath);
        Files.createDirectories(file.getParent() == null ? contentDir : file.getParent());
        Files.writeString(file, content);
    }

    private static String post(String title, String slug, String date, String visibility) {
        return """
                ---
                title: %s
                slug: %s
                date: %s
                visibility: %s
                ---

                正文。
                """.formatted(title, slug, date, visibility);
    }

    @Test
    void onlyPublicPostsAreReturnedNewestFirst() throws IOException {
        write("old.md", post("旧文", "old", "2026-01-01", "public"));
        write("new.md", post("新文", "new", "2026-11-01", "public"));
        write("private/secret.md", post("私密", "secret", "2026-12-01", "private"));
        write("missing-visibility.md", """
                ---
                title: 未声明
                slug: unmarked
                date: 2026-10-01
                ---

                正文。
                """);

        List<PublicPost> posts = service().listPublicPosts();

        assertThat(posts).extracting(PublicPost::slug).containsExactly("new", "old");
    }

    @Test
    void duplicateSlugIsOnlyReturnedOnce() throws IOException {
        write("a.md", post("第一", "same", "2026-01-01", "public"));
        write("b.md", post("第二", "same", "2026-02-01", "public"));

        assertThat(service().listPublicPosts()).hasSize(1);
    }

    @Test
    void publicPostWinsOverPrivatePostWithSameSlug() throws IOException {
        write("a-private.md", post("私有版本", "same", "2026-01-01", "private"));
        write("z-public.md", post("公开版本", "same", "2026-02-01", "public"));

        assertThat(service().listPublicPosts()).extracting(PublicPost::title).containsExactly("公开版本");
    }

    @Test
    void hiddenDirectoriesAreIgnored() throws IOException {
        write(".drafts/hidden.md", post("隐藏", "hidden", "2026-01-01", "public"));
        write("visible.md", post("可见", "visible", "2026-01-01", "public"));

        assertThat(service().listPublicPosts()).extracting(PublicPost::slug).containsExactly("visible");
    }

    @Test
    void missingContentDirectoryFailsLoudly() {
        ContentService service = new ContentService(
                new ContentProperties(contentDir.resolve("not-there").toString()), new MarkdownParser());

        assertThatThrownBy(service::listPublicPosts)
                .isInstanceOf(ContentUnavailableException.class)
                .hasMessageContaining("内容目录不存在");
    }

    @Test
    void exposesPublicBylineAndOnlyStandaloneCoverNames() throws IOException {
        write("one.md", "---\ntitle: One\ndate: 2026-01-02\nvisibility: public\nauthor: Alice\ncover: one.webp\n---\n");
        write("two.md", "---\ntitle: Two\ndate: 2026-01-01\nvisibility: public\ncover: ../private/image.png\n---\n");

        List<PublicPost> posts = service().listPublicPosts();
        assertThat(posts.get(0).author()).isEqualTo("Alice");
        assertThat(posts.get(0).cover()).isEqualTo("one.webp");
        assertThat(posts.get(1).cover()).isNull();
    }

    @Test
    void returnsOnlyPublicBodyAndRemovesPrivateReferences() throws IOException {
        write("draft.md", "---\ntitle: Secret\nslug: draft\n---\nhidden");
        write("public.md", "---\ntitle: Public\nslug: pub\nvisibility: public\nupdated: 2026-12-01\n---\n"
                + "visible [[Secret]] ![[draft]] [Secret](private/draft.md) [[Public]]");
        assertThat(service().detail("draft")).isEmpty();
        assertThat(service().detail("missing")).isEmpty();
        assertThat(service().searchIndex()).singleElement().satisfies(entry -> {
            assertThat(entry.slug()).isEqualTo("pub");
            assertThat(entry.text()).contains("visible").doesNotContain("Secret", "draft", "hidden");
        });
        var result = service().detail("pub").orElseThrow();
        assertThat(result.body()).contains("visible", "[[pub]]").doesNotContain("Secret", "draft", "hidden");
        assertThat(result.updated().toString()).isEqualTo("2026-12-01");
        assertThat(service().listPublicPosts().get(0).excerpt()).doesNotContain("Secret", "draft");
    }
}
