package com.devdocs.mcp.kb.search;

import java.util.List;

/** Validated {@code search_knowledge} arguments with defaults applied. */
public record SearchRequest(String query, Filter filter, int topK) {

    public static final int DEFAULT_TOP_K = 5;

    public record Filter(String mode, List<Condition> conditions) {

        /** Used when the caller gives no filter: only current document versions. */
        public static final Filter CURRENT_VERSIONS =
                new Filter("AND", List.of(new Condition("is_current", "eq", "true")));
    }

    public record Condition(String field, String operator, String value) {
    }
}
