package com.yubai.blog.content;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

class ImageReferencesTest {
    private final String url = "/api/library/images/7/" + UUID.randomUUID() + "/" + UUID.randomUUID() + ".png";

    @Test
    void separatorsDoNotHideEarlierImages() {
        var refs = new ImageReferences();
        refs.collect("a.md", "![a|200](" + url + " \"说明\")\n\n---\n\ntext\n\n---\n", false);
        assertThat(refs.find(url + ".webp")).containsExactly(new ImageReferences.Reference("a.md", "正文", false));
    }

    @Test
    void ignoresCodeAndFindsReferenceDefinitionsAndCovers() {
        var refs = new ImageReferences();
        refs.collect("code.md", "\u0060![](" + url + ")\u0060\n\n~~~\n" + url + "\n~~~", false);
        assertThat(refs.find(url)).isEmpty();
        refs.collect("a.md", "![example][picture]\n\n[picture]: " + url + "?size=400", false);
        refs.collect("folder/b.md", "---\r\ncover: \"" + url + ".webp\"\r\n---\r\n", true);
        assertThat(refs.find(url)).containsExactly(new ImageReferences.Reference("a.md", "正文", false),
                new ImageReferences.Reference("folder/b.md", "封面或属性", true));
    }
}
