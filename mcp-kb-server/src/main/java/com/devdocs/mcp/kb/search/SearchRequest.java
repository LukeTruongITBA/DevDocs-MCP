package com.devdocs.mcp.kb.search;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Validated {@code search_knowledge} arguments with defaults applied. */
public record SearchRequest(String query, Filter filter, int topK) {

    private static final int DEFAULT_TOP_K = 5;

    public record Filter(String mode, List<Condition> conditions) {

        /** Used when the caller gives no filter: only current document versions. */
        public static final Filter CURRENT_VERSIONS =
                new Filter("AND", List.of(new Condition("is_current", "eq", "true")));
    }

    public record Condition(String field, String operator, String value) {
    }

    static SearchRequest from(JsonNode arguments) {
        return new SearchRequest(arguments.path("query").asString(), filter(arguments.path("filter")),
                arguments.path("top_k").asInt(DEFAULT_TOP_K));
    }

    private static Filter filter(JsonNode filter) {
        if (filter.isMissingNode()) {
            return Filter.CURRENT_VERSIONS;
        }
        List<Condition> conditions = new ArrayList<>();
        for (JsonNode condition : filter.path("conditions")) {
            conditions.add(new Condition(
                    condition.path("field").asString(),
                    condition.path("operator").asString(),
                    condition.path("value").asString()));
        }
        return new Filter(filter.path("mode").asString("AND"), List.copyOf(conditions));
    }
}
