package com.familywealth.common.response;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** Page requests from user input: a negative page or a zero/huge size is clamped, never an error. */
public final class Paging {
    private Paging() {}

    public static PageRequest of(int page, int size, int maxSize) {
        return PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, maxSize));
    }

    public static PageRequest of(int page, int size, int maxSize, Sort sort) {
        return PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, maxSize), sort);
    }
}
