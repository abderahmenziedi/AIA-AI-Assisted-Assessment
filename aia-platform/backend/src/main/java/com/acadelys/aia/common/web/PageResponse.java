package com.acadelys.aia.common.web;

import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Standard pagination envelope for list endpoints.
 *
 * @param items      page content
 * @param page       zero-based page index
 * @param size       requested page size
 * @param totalItems total matching elements
 * @param totalPages total page count
 * @param <T>        item type
 */
public record PageResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

    public PageResponse {
        items = List.copyOf(items);
    }

    /** Maps a Spring Data page onto the API envelope. */
    public static <T> PageResponse<T> of(Page<T> page) {
        return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
