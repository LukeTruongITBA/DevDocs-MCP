# Story 1 – Task 1: `search_knowledge` tool

> **Status:** all 4 acceptance criteria are met and verified against the live DevDocs AI system. Baseline: see [§10](#10-baseline).
> **Service:** `mcp-kb-server` (port 8090, MCP endpoint `/mcp`, Streamable HTTP). **Last verified:** 2026-12-22.

## 1. Summary

`mcp-kb-server` exposes one MCP tool, `search_knowledge`. It validates the arguments, runs the DevDocs AI retrieval pipeline (vector search, metadata filter, cross-encoder reranking) through its REST API, and returns the best chunks with the metadata needed to cite them. DevDocs AI itself was not changed.

## 2. Acceptance criteria and evidence

| # | Criterion (professor) | How it is met | Evidence |
|---|---|---|---|
| 1 | The tool has a JSON schema (`query`, `filter`, `top_k`) with clear descriptions and input validation | [`search_knowledge.schema.json`](../mcp-kb-server/src/main/resources/tools/search_knowledge.schema.json) is both published to clients and used to validate every call, so the two cannot differ | `listsToolWithDescribedSchema`, `rejectsInvalidInputWithoutCallingDevDocs` (15 cases) |
| 2 | It returns chunks with citation metadata | Each result has `content` and `citation` (title, source, version, page, fetch date, IDs) | `returnsChunksWithCitations`; live check in §7 |
| 3 | Invalid input returns a structured error | The result has `isError: true` and an `error` object with a code, a message, `retryable` and the list of problems | `rejectsInvalidInputWithoutCallingDevDocs`, `reportsEveryProblemAtOnce`, `explainsFilterThatDevDocsRejects` |
| 4 | It passes MCP Inspector checks | [`scripts/inspector-check.mjs`](../scripts/inspector-check.mjs) runs the Inspector CLI (pinned to 2.20.0) and checks the answers. CI runs it on every pull request | §7 |

## 3. Design

1. **Validation.** Arguments are checked against the JSON schema before anything is sent. All problems are reported together. An optional argument sent as `null` counts as absent, because language models often do that.
2. **Filter.** `filter` is an object with `conditions` and an optional `mode` (`AND` or `OR`). It is sent to DevDocs AI as `filter=field:operator:value` URL parameters, with every value encoded.
   - Without a filter, the tool adds `is_current eq true`. DevDocs AI would otherwise require a version ID, and old versions should not appear by default.
   - A given filter is used exactly as written. The response repeats it in `applied_filter`.
   - The schema checks field and operator names. DevDocs AI stays responsible for which operator and value each field accepts, and its explanation is passed back as `INVALID_FILTER`.
3. **Errors are tool results** with `isError: true`, not protocol errors, so the calling model can read the problem and correct the call.
4. **Safe messages.** Upstream response bodies, addresses and stack traces are never returned to the client.

| Code | Meaning | `retryable` |
|---|---|:-:|
| `FORBIDDEN` | The access token does not include the scope `tools:search_knowledge` ([Story 4](story4-task1-auth-scopes.md)) | no |
| `INVALID_INPUT` | The arguments do not match the schema | no |
| `INVALID_FILTER` | DevDocs AI rejected the filter (`details.valid_fields` lists what is allowed), or the filter is too long | no |
| `UPSTREAM_TIMEOUT` | DevDocs AI did not finish its answer in time | yes |
| `UPSTREAM_UNAVAILABLE` | DevDocs AI cannot be reached, or the connection broke during the answer | yes |
| `UPSTREAM_ERROR` | DevDocs AI failed or sent an unusable answer | no |
| `INTERNAL_ERROR` | Unexpected failure in `mcp-kb-server` | no |

The MCP SDK's own input validation is switched off, because it answers with plain text instead of a structured error.

## 4. Configuration

| Variable | Default | Purpose |
|---|---|---|
| `DEVDOCS_BASE_URL` | `http://localhost:8080` (Compose: `http://host.docker.internal:8080`) | DevDocs AI gateway |
| `DEVDOCS_CONNECT_TIMEOUT` | `2s` | Time allowed to connect |
| `DEVDOCS_READ_TIMEOUT` | `20s` | Time allowed for an answer. The first query after a restart took about 11 s, because the embedding model has to load |
| `MCP_GOVERNANCE_URL` | `http://localhost:8093` (fixed in Compose) | Token service whose tokens are accepted |
| `SERVER_ADDRESS` | `127.0.0.1` (Compose: `0.0.0.0` inside the container) | Address the server listens on. Keep the default: tokens travel over plain HTTP |

The limits on `query` (1000 characters) and `top_k` (1–20, default 5) are part of the tool contract, so they are in the schema and not configurable.

## 5. Usage

Arguments:

```json
{
  "query": "How do I create a bean?",
  "top_k": 3,
  "filter": {
    "mode": "AND",
    "conditions": [
      { "field": "is_current", "operator": "eq", "value": "true" },
      { "field": "source_type", "operator": "eq", "value": "WEB" }
    ]
  }
}
```

Result (`structuredContent`, shortened; the same JSON is also sent as text):

```json
{
  "query": "How do I create a bean?",
  "applied_filter": { "mode": "AND", "conditions": ["..."] },
  "ranking": "cross-encoder",
  "result_count": 3,
  "results": [
    {
      "rank": 1,
      "content": "...",
      "rerank_score": 0.613,
      "similarity": 0.663,
      "citation": {
        "title": "firstcup.pdf",
        "source": "https://docs.oracle.com/javaee/6/firstcup/doc/firstcup.pdf",
        "version": "1",
        "page": 30,
        "fetch_date": "2026-11-27T16:05:34.703625474Z",
        "document_id": 12, "version_id": 11, "chunk_id": 152, "chunk_index": 68
      }
    }
  ]
}
```

`page` is absent for web pages, and `fetch_date` is absent for uploaded PDFs. `ranking` is `vector-order` when the DevDocs AI reranker failed.

Error:

```json
{ "error": { "code": "INVALID_INPUT", "message": "The arguments are not valid. See details.", "retryable": false,
  "details": { "problems": [ { "field": "/top_k", "problem": "must have a maximum value of 20" } ] } } }
```

## 6. Automated tests

`.\mvnw.cmd -pl mcp-kb-server -am verify` runs **52 tests, 0 failures** (2026-12-22). They need neither Docker nor DevDocs AI: a real MCP client calls the server over HTTP, and a local fake stands in for DevDocs AI.

| Path | Tests |
|---|---|
| Success | `listsToolWithDescribedSchema`, `returnsChunksWithCitations`, `sendsSameJsonAsTextForClientsWithoutStructuredContent`, `searchesCurrentVersionsWithDefaultTopKWhenOnlyQueryIsGiven`, `passesFilterThroughUnchangedEvenWithReservedCharacters`, `returnsEmptyListWhenNothingMatches`, `allowsCallWithTheScopeOfTheTool` |
| Failure | `deniesCallOutsideTheScopeOfTheToken` (3 cases), `refusesRequestWithoutValidToken` (6 cases), `rejectsInvalidInputWithoutCallingDevDocs`, `reportsEveryProblemAtOnce`, `explainsFilterThatDevDocsRejects`, `explainsFilterThatIsTooLongForDevDocs`, `mapsDevDocsFailuresWithoutLeakingTheirBody`, `reportsUnusableAnswer`, `reportsTimeout`, `reportsAnswerThatStopsHalfwayAsRetryable`, `reportsUnavailableWhenNothingListens`, `listensOnLoopbackOnly` |

## 7. Verification on the live system

With DevDocs AI running (`docker compose up -d` in its own repository) and `mcp-kb-server` and `mcp-governance` started:

```powershell
node scripts/inspector-check.mjs --live
```

Result on 2026-12-22, **6/6 checks pass**:

```text
PASS  a request without a token is refused
PASS  a token without the scope tools:search_knowledge returns FORBIDDEN
PASS  tools/list shows search_knowledge with a described schema
PASS  top_k above the limit returns INVALID_INPUT
PASS  a missing query returns INVALID_INPUT
PASS  a valid query returns chunks with citations
```

A `page eq abc` filter, sent with the Inspector by hand, returned `INVALID_FILTER` with the valid fields.

**Demo in the browser:** get a token with `node scripts/token.mjs mcp-kb-server tools:search_knowledge` (valid for 5 minutes), run `npx @modelcontextprotocol/inspector@2.20.0`, choose *Streamable HTTP*, add the header `Authorization: Bearer <token>`, connect to `http://localhost:8090/mcp`, open *Tools* and call `search_knowledge`.

## 8. Logging

| Level | Events |
|---|---|
| INFO | `search_knowledge ok`: query length, number of conditions, `topK`, results, ranking, duration |
| WARN | `search_knowledge failed`: error code, message, duration, cause |
| ERROR | Unexpected failures, with the stack trace |

The query text, filter values and DevDocs AI error bodies are not logged.

## 9. Limitations

- Access tokens travel over plain HTTP. That is why the server listens on `127.0.0.1` only, and Compose publishes it on `127.0.0.1` only.
- Filters are sent in the URL. The DevDocs AI gateway rejects URLs of more than about 4000 characters after encoding, so a filter can be too long even when each value is within the schema's limit.
- Filter conditions form one flat AND or OR group, as in DevDocs AI.
- No output schema is published, because MCP clients would then also check error results against it.
- Chunk text comes from ingested documents, including web pages. Clients must treat it as data, not as instructions.

## 10. Baseline

| Item | Status |
|---|---|
| Reviewed and merged to `main` | ✅ Merged through [pull request 1](https://github.com/LukeTruongITBA/DevDocs-MCP/pull/1). Peer review by Claude (AI), because this is a solo project. The commit that fixes the review findings was reviewed after the merge |
| Tests for success and failure paths | ✅ §6 |
| No secrets; configuration documented | ✅ §4 |
| Errors and key events logged | ✅ §8 |
| Docs updated | ✅ This file and the README |
| Demonstrated to the Product Owner | ⏳ Pending: §7 |
