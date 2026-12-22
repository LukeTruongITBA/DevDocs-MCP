# Story 4 – Task 1: authentication and per-tool scopes

> **Status:** both acceptance criteria are met and verified against the running services. Baseline: see [§10](#10-baseline).
> **Services:** `mcp-governance` (port 8093) issues tokens; `mcp-kb-server` and `mcp-tools` check them. **Last verified:** 2026-12-22.

## 1. Summary

Every request to an MCP server needs an access token from `mcp-governance`. A token is signed, valid for 5 minutes, accepted by one server only, and allows only the tools whose scopes it contains. A call of any other tool is denied before the tool does anything.

## 2. Acceptance criteria and evidence

| # | Criterion (professor) | How it is met | Evidence |
|---|---|---|---|
| 1 | Every server requires authentication, with per-tool scopes | Both MCP servers answer HTTP 401 without a valid token. Each tool needs its own scope: `tools:search_knowledge` or `tools:web_search` | `refusesRequestWithoutValidToken` (6 cases) on both servers; live check in §7 |
| 2 | A test shows an out-of-scope call is denied | A valid token without the scope of the tool gets the error `FORBIDDEN`. The test also proves that the service behind the tool was not called | `deniesCallOutsideTheScopeOfTheToken` (3 cases) on both servers; live check in §7 |

## 3. Design

```mermaid
sequenceDiagram
    participant C as mcp-client
    participant G as mcp-governance
    participant S as mcp-tools
    C->>G: secret, resource=mcp-tools, scope=tools:web_search
    G-->>C: signed token, valid for 5 minutes
    C->>S: MCP request with the token
    S->>G: public signing key (first time, then cached)
    S->>S: 1. valid token for this server?  2. scope of the tool?
    S-->>C: result, HTTP 401 or FORBIDDEN
```

1. **Standard parts.** `mcp-governance` is a Spring Security authorization server with the OAuth 2.0 client credentials grant, because the caller is a service and not a person. The MCP servers are standard resource servers. The library `mcp-security` was not used: it is still at version 0.1 and made for Spring AI 2.0.
2. **Least privilege.** A token only gets the scopes that the request names, and none if it names none. `mcp-client` asks for a separate token for each server.
3. **One server per token.** The request names the server (`resource`), and the token carries it as its audience. `mcp-tools` can therefore not use a token it receives to call `mcp-kb-server`.
4. **Two checks.** The shared `McpSecurityConfiguration` checks signature, issuer, expiry and audience for every HTTP request. `JsonSchemaTool` then checks the scope for every tool call, before it reads the arguments. A new tool gets its scope check automatically.
5. **Denied by default.** A call without a known caller is denied, and a server that forgets the shared configuration still refuses requests without credentials.

| Case | Answer |
|---|---|
| No token, or one that is expired, forged, from another issuer or for another server | HTTP 401 with `WWW-Authenticate: Bearer` |
| Valid token without the scope of the tool | Tool result with `isError: true` and code `FORBIDDEN` |
| Wrong client secret | HTTP 401 `invalid_client` from `mcp-governance` |
| Scope that the client may not have | HTTP 400 `invalid_scope` from `mcp-governance` |
| Missing or unknown server name | HTTP 400 `invalid_target` from `mcp-governance` |

## 4. Configuration

| Variable | Default | Purpose |
|---|---|---|
| `MCP_CLIENT_SECRET` | none, required | Password of `mcp-client`, at least 32 characters. `mcp-governance` refuses to start without it |
| `MCP_TOKEN_LIFETIME` | `5m` | How long a token is valid |
| `MCP_GOVERNANCE_URL` | `http://localhost:8093` (fixed in Compose) | Address of `mcp-governance`. It is also the issuer in every token, so it must be the same for all services |
| `SERVER_ADDRESS` | `127.0.0.1` (Compose: `0.0.0.0` inside the container) | Address `mcp-governance` listens on |

`node scripts/init-env.mjs` creates `.env` if needed and adds a random secret without printing it. The client and its scopes are in [`application.yaml`](../mcp-governance/src/main/resources/application.yaml) of `mcp-governance`.

## 5. Usage

Get a token that allows `web_search` on `mcp-tools`:

```powershell
node scripts/token.mjs mcp-tools tools:web_search
```

Send it with every MCP request as `Authorization: Bearer <token>`. A denied call returns:

```json
{ "error": { "code": "FORBIDDEN", "message": "The access token does not allow this tool.", "retryable": false,
             "details": { "required_scope": "tools:web_search" } } }
```

## 6. Automated tests

`.\mvnw.cmd verify` runs **176 tests, 0 failures** (2026-12-22): 15 in `mcp-governance`, 52 in `mcp-kb-server`, 57 in `mcp-tools` and 52 in `mcp-client`. These cover this task:

| Path | Tests |
|---|---|
| Success | `issuesSignedTokenForOneServerWithTheRequestedScopeOnly`, `allowsCallWithTheScopeOfTheTool`, `asksForTokenForOneServerWithItsScopes`, `encodesSpecialCharactersInTheSecret`, `replacesTokenBeforeItExpiresAndKeepsTheSession` |
| Failure | `deniesCallOutsideTheScopeOfTheToken`, `refusesRequestWithoutValidToken`, `givesNoScopeThatWasNotAskedFor`, `refusesUnknownScopesAndServers`, `refusesWrongSecret`, `doesNotStartWithWeakSecret`, `offersNothingElse`, `doesNotPretendToRevokeOrLookUpTokens`, `listensOnLoopbackOnly` |

Both servers run the same tests from [`AccessControlContract`](../mcp-common/src/test/java/com/devdocs/mcp/common/AccessControlContract.java).

## 7. Verification on the live system

With all services running:

```powershell
node scripts/inspector-check.mjs mcp-kb-server
node scripts/inspector-check.mjs mcp-tools
```

Both scripts include these two checks, which passed on 2026-12-22. CI runs them on every pull request.

```text
PASS  a request without a token is refused
PASS  a token without the scope tools:web_search returns FORBIDDEN
```

Checked by hand on the same day:

- `mcp-tools` answered HTTP 401 to a valid token for `mcp-kb-server`.
- With tokens valid for 90 seconds, `mcp-governance` was stopped for about 12 seconds and started again, which gives it a new signing key. `mcp-client` kept both sessions.
- When `mcp-governance` stayed down for longer than a token is valid, `mcp-client` reported `No access token: mcp-governance did not answer.` It connected again after the restart.

**Demo:** run `node scripts/inspector-check.mjs mcp-tools` and show the two lines above. Then run `docker compose logs mcp-tools`, which shows `Request refused` and `code=FORBIDDEN`.

## 8. Logging

| Service | Level | Events |
|---|---|---|
| `mcp-governance` | INFO | `Token issued`: client, server, scopes |
| `mcp-governance` | WARN | `Token refused`: OAuth error code |
| MCP servers | WARN | `Request refused`: HTTP method and reason. `<tool> failed: code=FORBIDDEN` |
| `mcp-client` | WARN | `... is unavailable`, with the reason when a token is missing or refused |

Tokens and the client secret are not logged.

## 9. Limitations

- Tokens and the client secret travel over plain HTTP. All ports are therefore reachable from this computer only. Any other use needs HTTPS.
- An issued token cannot be revoked, and `mcp-governance` offers no endpoint for it. The token stays valid for up to 5 minutes, and servers accept it for about one minute more, to allow for clock differences.
- There is one registered client, `mcp-client`. People cannot sign in, and MCP clients that expect to discover the authorization server and register themselves are not supported.
- `resource` is the name of the server, such as `mcp-tools`. RFC 8707 asks for a URL, but the servers have different URLs inside and outside Docker.
- A denied tool call is a tool result and not HTTP status 403, so that the calling model can read the reason, as for every other error.
- `tools/list` shows a tool even if the token does not allow it.
- The signing key is created at startup and kept in memory, so several instances of `mcp-governance` would not accept each other's tokens.

## 10. Baseline

| Item | Status |
|---|---|
| Reviewed and merged to `main` | ✅ Merged through [pull request 4](https://github.com/LukeTruongITBA/DevDocs-MCP/pull/4). Peer review by Claude (AI), because this is a solo project. The commit that fixes the review findings was reviewed after the merge |
| Tests for success and failure paths | ✅ §6 |
| No secrets; configuration documented | ✅ §4 |
| Errors and key events logged | ✅ §8 |
| Docs updated | ✅ This file, the records of Stories 1–3 and the README |
| Demonstrated to the Product Owner | ⏳ Pending: §7 |
