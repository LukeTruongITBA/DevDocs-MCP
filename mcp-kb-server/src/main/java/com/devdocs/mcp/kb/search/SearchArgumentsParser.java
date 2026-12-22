package com.devdocs.mcp.kb.search;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns raw tool arguments into a {@link SearchRequest}. The rules live only in
 * the published JSON schema, so what clients see and what is enforced cannot differ.
 */
class SearchArgumentsParser {

    private final JsonMapper jsonMapper;
    private final Schema schema;

    SearchArgumentsParser(JsonNode schema, JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
        this.schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(schema);
    }

    SearchRequest parse(Map<String, Object> rawArguments) {
        // Language models often send null for an optional argument they do not use.
        Map<String, Object> arguments = new HashMap<>(rawArguments == null ? Map.of() : rawArguments);
        arguments.values().removeIf(Objects::isNull);
        // Before validation, so that a query of only (Unicode) whitespace is rejected as blank.
        arguments.computeIfPresent("query", (name, value) -> value instanceof String text ? text.strip() : value);

        JsonNode json = jsonMapper.valueToTree(arguments);
        List<Error> errors = schema.validate(json);
        if (!errors.isEmpty()) {
            throw new SearchKnowledgeException(ErrorCode.INVALID_INPUT,
                    "The arguments are not valid. See details.",
                    Map.of("problems", errors.stream().map(SearchArgumentsParser::describe).toList()));
        }

        int topK = json.path("top_k").asInt(SearchRequest.DEFAULT_TOP_K);
        return new SearchRequest(json.path("query").asString(), filter(json.path("filter")), topK);
    }

    private static SearchRequest.Filter filter(JsonNode filter) {
        if (filter.isMissingNode()) {
            return SearchRequest.Filter.CURRENT_VERSIONS;
        }
        List<SearchRequest.Condition> conditions = new ArrayList<>();
        for (JsonNode condition : filter.path("conditions")) {
            conditions.add(new SearchRequest.Condition(
                    condition.path("field").asString(),
                    condition.path("operator").asString(),
                    condition.path("value").asString()));
        }
        return new SearchRequest.Filter(filter.path("mode").asString("AND"), List.copyOf(conditions));
    }

    private static Map<String, String> describe(Error error) {
        String path = error.getInstanceLocation().toString();
        // Missing and unknown properties are reported on their parent object.
        String field = error.getProperty() == null ? path : path + "/" + error.getProperty();
        String problem = "pattern".equals(error.getKeyword()) ? "must not be blank" : error.getMessage();
        return Map.of("field", field, "problem", problem);
    }
}
