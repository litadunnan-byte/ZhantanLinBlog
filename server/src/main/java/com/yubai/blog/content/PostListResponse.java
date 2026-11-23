package com.yubai.blog.content;

import java.util.List;

public record PostListResponse(List<PublicPost> items, int total) {

    public static PostListResponse of(List<PublicPost> items) {
        return new PostListResponse(List.copyOf(items), items.size());
    }
}
