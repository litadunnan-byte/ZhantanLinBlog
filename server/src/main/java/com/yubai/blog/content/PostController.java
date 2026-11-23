package com.yubai.blog.content;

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
    @GetMapping
    public PostListResponse list() {
        return PostListResponse.of(contentService.listPublicPosts());
    }
}
