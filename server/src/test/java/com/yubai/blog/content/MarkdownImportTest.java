package com.yubai.blog.content;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MarkdownImportTest {
    @Test
    void requiresCanonicalUuidShapeAndPreservesUniqueOriginal() {
        String valid = "AB123456-1234-4ABC-8ABC-123456789ABC";
        assertThat(importSlug(valid)).isEqualTo(valid);
        for (String invalid : new String[]{valid.substring(1), valid + "0", valid.replace('A', 'Z'),
                "a".repeat(36), "1-2-3-4-5", valid.replace("-", "")}) {
            String replacement = importSlug(invalid);
            assertThat(UUID.fromString(replacement).toString()).isEqualTo(replacement);
            assertThat(replacement).isNotEqualTo(invalid);
        }
    }

    private String importSlug(String slug) {
        String raw = "---\nslug: " + slug + "\n---\nbody";
        return MarkdownImport.prepare("note.md", raw, LocalDate.now(), Set.of()).lines()
                .filter(line -> line.startsWith("slug: ")).findFirst().orElseThrow().substring(6);
    }
}
