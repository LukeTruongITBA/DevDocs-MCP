# Story 2 – Task 1: client connections and capability handshake

> **Status:** both acceptance criteria are met and verified against the running servers. Baseline: see [§10](#10-baseline).
> **Service:** `mcp-client` (port 8091, status at `/api/servers`). **Last verified:** 2026-12-22.

## 1. Summary

`mcp-client` keeps an MCP session with every configured server. For each one it performs the MCP handshake, which negotiates the protocol version and the capabilities, and then checks regularly that the server still answers. A server that is down does not affect the others or the client itself, and the client connects again when the server is back.

## 2. Acceptance criteria and evidence

| # | Criterion (professor) | How it is met | Evidence |
|---|---|---|---|
| 1 | The client connects to each configured server and negotiates capabilities | Servers are listed in the configuration. The result of each handshake is logged and shown at `/api/servers` | `negotiatesProtocolVersionAndCapabilities`, `usesTheAvailableServerAndConnectsToTheOtherWhenItStarts`; live check in §7 |
| 2 | An unavailable server is handled gracefully, with reconnection | The client starts without the server, marks only that server `UNAVAILABLE` with the reason, and tries again at every check | `connectsWhenTheServerStartsLater`, `reconnectsAfterAnOutageAndNegotiatesAgain`, `opensNewSessionWhenTheServerRestartedBetweenTwoChecks`, `reconnectsReliably` (20 rounds), `keepsTryingAfterAnError`; live check in §7 |

## 3. Design

1. **Handshake.** The client offers its latest protocol version, and the server answers with the version to use and its capabilities. A server that chooses a version the client does not know is treated as unavailable. `mcp-client` itself offers no optional capabilities, such as sampling, because it does not implement them.
2. **Checks.** After startup, and then after every pause of `MCP_CHECK_INTERVAL`, each server gets an MCP `ping`. If it fails, the client tries a new handshake at once, because the server may only have restarted. If that fails too, the server is `UNAVAILABLE` until a later check succeeds.
3. **Independent servers.** Every server has its own thread, so one that hangs does not delay the others.
4. **A new SDK client for each session.** The MCP SDK also repairs lost sessions by itself, but in the background. In tests this disturbed the check that ran at the same time, and reconnecting sometimes failed. Discarding the old client avoids that. Its HTTP client is shut down too, so that a long outage does not use up threads.
5. **Access tokens.** Every session starts with a new token from `mcp-governance` for that one server and the scopes of its tools. The client replaces the token in its last minute, without a new session. If no new one is available, it keeps using the current token until it expires. See [Story 4](story4-task1-auth-scopes.md).
6. **No Spring AI starter.** The starter connects during startup, and the application then fails to start if one server is down. `mcp-client` uses the same MCP SDK through `spring-ai-mcp`.

| State | Meaning |
|---|---|
| `CONNECTING` | Not checked yet |
| `CONNECTED` | The last check succeeded |
| `UNAVAILABLE` | The last check failed. `problem` gives the reason, and the client keeps trying |

## 4. Configuration

| Variable | Default | Purpose |
|---|---|---|
| `MCP_KB_SERVER_URL` | `http://localhost:8090` (fixed in Compose) | Base URL of `mcp-kb-server`, without `/mcp`. It may contain a path: `http://gateway/kb` leads to `http://gateway/kb/mcp` |
| `MCP_TOOLS_URL` | `http://localhost:8092` (fixed in Compose) | Base URL of `mcp-tools`, in the same form |
| `MCP_CONNECT_TIMEOUT` | `3s` | Time allowed to open a network connection |
| `MCP_REQUEST_TIMEOUT` | `10s` | Time allowed for a handshake and for a ping |
| `MCP_CHECK_INTERVAL` | `10s` | Pause between two checks of a server |
| `MCP_GOVERNANCE_URL` | `http://localhost:8093` (fixed in Compose) | Base URL of the token service |
| `MCP_CLIENT_SECRET` | none, required | Password of the client at the token service. `node scripts/init-env.mjs` creates it in `.env` |
| `SERVER_ADDRESS` | `127.0.0.1` (Compose: `0.0.0.0` inside the container) | Address the client's own API listens on |

Another server is added under `mcp-client.servers`, with its URL and scopes, in [`application.yaml`](../mcp-client/src/main/resources/application.yaml).

## 5. Usage

```powershell
Invoke-RestMethod http://localhost:8091/api/servers | ConvertTo-Json -Depth 5
```

Result while `mcp-tools` is down (shortened):

```json
[
  {
    "name": "mcp-kb-server",
    "state": "CONNECTED",
    "since": "2026-12-22T16:06:15.902616741Z",
    "checked_at": "2026-12-22T16:06:15.902616741Z",
    "protocol_version": "2025-11-25",
    "server": { "name": "mcp-kb-server", "version": "0.0.1" },
    "capabilities": { "tools": { "listChanged": true }, "...": {} }
  },
  {
    "name": "mcp-tools",
    "state": "UNAVAILABLE",
    "since": "2026-12-22T16:05:51.689Z",
    "checked_at": "2026-12-22T16:05:51.689Z",
    "problem": "The server cannot be reached."
  }
]
```

`since` is the start of the current session or outage. The health endpoint of `mcp-client` stays `UP` during an outage, because the client itself works.

## 6. Automated tests

`.\mvnw.cmd -pl mcp-client -am verify` runs **52 tests, 0 failures** (2026-12-22). Most use real MCP servers that the tests start and stop on a local port.

| Path | Tests |
|---|---|
| Success | `negotiatesProtocolVersionAndCapabilities`, `keepsTheSessionWhileTheServerIsUp`, `keepsThePathOfTheConfiguredUrl` (4 cases), `endsTheSessionOnTheServerWhenItIsClosed`, `replacesTokenBeforeItExpiresAndKeepsTheSession`, `asksForTokenForOneServerWithItsScopes` |
| Failure and recovery | `connectsWhenTheServerStartsLater`, `reconnectsAfterAnOutageAndNegotiatesAgain`, `opensNewSessionWhenTheServerRestartedBetweenTwoChecks`, `reconnectsReliably`, `keepsTryingAfterAnError`, `reportsMissingTokenAndConnectsWhenThereIsOne`, `getsNewTokenWhenTheServerNoLongerAcceptsTheCurrentOne`, `keepsWorkingWithValidTokenWhenNoNewOneIsAvailable`, `usesTheAvailableServerAndConnectsToTheOtherWhenItStarts` |
| Failure | `reportsServerThatDoesNotAnswer`, `reportsServerThatRefusesTheToken`, `reportsRefusal`, `reportsUnusableAnswer`, `reportsThatGovernanceIsDown`, `needsSecretAndDoesNotRevealIt`, `refusesServerWithoutUsableUrl` (3 cases), `refusesUnknownProtocolVersion`, `doesNotFloodServerThatHasNoMcpEndpoint`, `doesNotPileUpHttpClientsDuringAnOutage`, `listensOnLoopbackOnly` |

## 7. Verification on the live system

With the Compose stack running:

```powershell
node scripts/client-check.mjs --outage
```

The script stops the `mcp-tools` container and starts it again. Result on 2026-12-22, **3/3 checks pass**:

```text
PASS  connected to both servers, with negotiated capabilities (after 0 s)
      mcp-kb-server: mcp-kb-server 0.0.1, protocol 2025-11-25, offers completions, logging, prompts, resources, tools
      mcp-tools: mcp-tools 0.0.1, protocol 2025-11-25, offers completions, logging, prompts, resources, tools
PASS  mcp-tools stopped: only mcp-tools is unavailable (after 12 s)
PASS  mcp-tools started again: reconnected (after 9 s)
```

A quick `docker compose restart mcp-kb-server` was also followed by a new session. CI runs the same script on every pull request.

**Demo:** open `http://localhost:8091/api/servers` in a browser, run `docker compose stop mcp-tools`, reload after about 15 seconds, run `docker compose start mcp-tools` and reload again.

## 8. Logging

| Level | Events |
|---|---|
| INFO | `Connected to ...` for every new session: server name and version, protocol version, capabilities |
| WARN | `... is unavailable`: reason and cause, once per outage |
| DEBUG | Lost sessions, and old sessions that did not close cleanly |

Two loggers of the libraries are turned down, because they print a stack trace whenever a session with a dead server is closed.

## 9. Limitations

- An outage is noticed at the next check. A server that accepts connections but does not answer takes longest: the interval plus a ping and a handshake that both time out, about 30 seconds with the defaults.
- The status API `/api/servers` has no authentication. It only reads, and it is reachable from this computer only.
- The client does not list or call tools yet. That is Story 2 Task 2 and later, which are outside the scope of this project.
- The list of servers is read at startup only.

## 10. Baseline

| Item | Status |
|---|---|
| Reviewed and merged to `main` | ✅ Merged through [pull request 3](https://github.com/LukeTruongITBA/DevDocs-MCP/pull/3). Peer review by Claude (AI), because this is a solo project. The commit that fixes the review findings was reviewed after the merge |
| Tests for success and failure paths | ✅ §6 |
| No secrets; configuration documented | ✅ §4 |
| Errors and key events logged | ✅ §8 |
| Docs updated | ✅ This file and the README |
| Demonstrated to the Product Owner | ⏳ Pending: §7 |
