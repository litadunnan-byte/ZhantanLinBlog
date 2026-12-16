package com.yubai.blog.content;

import com.yubai.blog.account.Access;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/posts")
public class PostController {

    private final ContentService contentService;

    public PostController(ContentService contentService) {
        this.contentService = contentService;
    }

    /**
     * 公开文章列表。只返回 visibility: public 的内容。
     */
    @Access(anonymous = true)
    @GetMapping
    public PostListResponse list() {
        return PostListResponse.of(contentService.listPublicPosts());
    }

    @Access(anonymous = true)
    @GetMapping("/search/index")
    public ResponseEntity<java.util.List<ContentService.SearchEntry>> searchIndex() {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(contentService.searchIndex());
    }

    @Access(anonymous = true)
    @GetMapping("/{slug}")
    public ResponseEntity<ContentService.Detail> detail(@PathVariable String slug) {
        return ResponseEntity.of(contentService.detail(slug));
    }
}
