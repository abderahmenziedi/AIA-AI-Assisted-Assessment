package com.acadelys.aia.search.api.dto;

import java.util.List;

/** Search DTOs (global cross-entity search, roadmap gap B2). */
public final class SearchDtos {

    private SearchDtos() {
    }

    /**
     * One result row. {@code type} is a stable discriminator the client maps
     * to an icon and a navigation route; {@code id} is always the entity's
     * public ULID so hits stay bookmarkable and cross-tenant unusable.
     */
    public record SearchHit(String type, String id, String title, String detail, String badge) {
    }

    /** The grouped-by-type hit list for one query inside one organization. */
    public record SearchResponse(String query, int limit, List<SearchHit> hits) {

        public SearchResponse {
            hits = List.copyOf(hits);
        }
    }
}