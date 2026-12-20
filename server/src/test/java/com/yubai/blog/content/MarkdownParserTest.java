package com.yubai.blog.content;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class MarkdownParserTest {

    private final MarkdownParser parser = new MarkdownParser();

    @Test
    void draftCoverNeverBecomesPublic() {
        String url = "/api/library/images/7/" + java.util.UUID.randomUUID() + "/" + java.util.UUID.randomUUID() + ".png.webp";
        String raw = "---\nvisibility: private\ntags: [abc]\n---\nbody";
        String edited = MarkdownFacets.cover(raw, "\"" + url + "\"");
        assertThat(parser.parse(edited, "a.md", LocalDate.now(), "a.md").post().cover()).isEqualTo(url);
        assertThat(parser.parse(edited.replace("private", "public"), "a.md", LocalDate.now(), "a.md")
                .post().cover()).isNull();
        assertThat(MarkdownFacets.cover(edited, "")).isEqualTo(raw);
    }

    @Test
    void parsesPublicFrontMatter() {
        String raw = """
                ---
                title: 把写作还给本地
                slug: local-first
                date: 2026-11-18
                category: 数字花园
                tags: [Markdown, 写作]
                visibility: public
                featured: true
                excerpt: 一段摘要。
                ---

                正文第一段。
                """;

        MarkdownDocument document = parser.parse(raw, "fallback.md", LocalDate.of(2020, 1, 1), "a.md");
        Post post = document.post();

        assertThat(post.title()).isEqualTo("把写作还给本地");
        assertThat(post.slug()).isEqualTo("local-first");
        assertThat(post.date()).isEqualTo(LocalDate.of(2026, 11, 18));
        assertThat(post.category()).isEqualTo("数字花园");
        assertThat(post.tags()).containsExactly("Markdown", "写作");
        assertThat(post.visibility()).isEqualTo(Visibility.PUBLIC);
        assertThat(post.featured()).isTrue();
        assertThat(post.excerpt()).isEqualTo("一段摘要。");
        assertThat(document.body()).isEqualTo("正文第一段。\n");
    }

    @Test
    void missingVisibilityDefaultsToPrivate() {
        Post post = parser.parse("---\ntitle: 草稿\n---\n正文", "draft.md", LocalDate.of(2026, 1, 1), "draft.md").post();

        assertThat(post.visibility()).isEqualTo(Visibility.PRIVATE);
    }

    @Test
    void invalidVisibilityDefaultsToPrivate() {
        Post post = parser.parse("---\ntitle: 草稿\nvisibility: shared\n---\n正文", "draft.md", LocalDate.of(2026, 1, 1), "draft.md").post();

        assertThat(post.visibility()).isEqualTo(Visibility.PRIVATE);
    }

    @Test
    void brokenYamlDefaultsToPrivateAndStillParsesBody() {
        MarkdownDocument document = parser.parse(
                "---\ntitle: [未闭合\nvisibility: public\n---\n正文", "broken.md", LocalDate.of(2026, 1, 1), "broken.md");

        assertThat(document.post().visibility()).isEqualTo(Visibility.PRIVATE);
        assertThat(document.body()).contains("正文");
    }

    @Test
    void derivesSlugFromFileNameAndKeepsFallbackDate() {
        MarkdownDocument document = parser.parse(
                "---\ntitle: 没有日期\n---\n正文", "My First Post.md", LocalDate.of(2021, 5, 6), "My First Post.md");

        assertThat(document.post().slug()).isEqualTo("my-first-post");
        assertThat(document.post().date()).isEqualTo(LocalDate.of(2021, 5, 6));
    }

    @Test
    void sanitizesSlugAgainstPathTraversal() {
        Post post = parser.parse(
                "---\ntitle: x\nslug: ../../etc/passwd\n---\n正文", "x.md", LocalDate.of(2026, 1, 1), "x.md").post();

        assertThat(post.slug()).isEqualTo("etc-passwd");
        assertThat(post.slug()).doesNotContain("/", "\\", ".");
    }

    @Test
    void fallsBackToFirstParagraphForExcerpt() {
        Post post = parser.parse("""
                ---
                title: 无摘要
                visibility: public
                ---

                # 标题

                这是正文的**第一段**，用来作为摘要。第二句话。

                第二段不应被使用。
                """, "x.md", LocalDate.of(2026, 1, 1), "x.md").post();

        assertThat(post.excerpt()).isEqualTo("这是正文的第一段，用来作为摘要。第二句话。");
    }

    @Test
    void handlesCrlfAndBom() {
        String raw = "\uFEFF---\r\ntitle: Windows\r\nvisibility: public\r\n---\r\n\r\n正文\r\n";

        Post post = parser.parse(raw, "win.md", LocalDate.of(2026, 1, 1), "win.md").post();

        assertThat(post.title()).isEqualTo("Windows");
        assertThat(post.visibility()).isEqualTo(Visibility.PUBLIC);
    }

    @Test
    void readingTimeIsAtLeastOneMinute() {
        Post post = parser.parse("---\ntitle: 短\n---\n一句话。", "short.md", LocalDate.of(2026, 1, 1), "short.md").post();

        assertThat(post.readingTime()).isGreaterThanOrEqualTo(1);
    }
}
