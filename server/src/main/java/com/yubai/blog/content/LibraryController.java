package com.yubai.blog.content;

import com.yubai.blog.account.Access;
import com.yubai.blog.account.AccountService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

@RestController
@Profile("mysql")
@RequestMapping("/api/library")
class LibraryController {
    private final ContentService content;

    LibraryController(ContentService content) {
        this.content = content;
    }

    record Note(String source, String title, Visibility visibility, LocalDate updated, String excerpt, String body) {}

    @GetMapping
    @Access(roles = AccountService.Role.ADMIN)
    public List<Note> notes() {
        return content.originals().stream()
                .map(d -> new Note(d.post().source(), d.post().title(), d.post().visibility(),
                        d.updated(), d.post().excerpt(), d.body()))
                .sorted(Comparator.comparing(Note::updated).reversed())
                .toList();
    }
}
