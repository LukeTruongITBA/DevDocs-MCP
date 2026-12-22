# DevDocs MCP

MCP services on top of the [DevDocs AI](https://github.com/LukeTruongITBA/DevDocs-AI) knowledge base. Individual project for **Epic 2 (MCP)** of the IAPC course, following Epic 1 (RAG).

## Status

The scope is Task 1 of Stories 1–4. `mcp-kb-server` offers the `search_knowledge` tool, `mcp-tools` offers the `web_search` tool, and `mcp-client` keeps a connection to both. `mcp-governance` issues the access tokens that both servers require.

| Story – Task 1 | Service | Port | Status |
|---|---|---:|---|
| **Story 1** – `search_knowledge` tool | `mcp-kb-server` | 8090 | Implemented, demo pending: [record](docs/story1-task1-search-knowledge.md) |
| **Story 2** – client connection and capability handshake | `mcp-client` | 8091 | Implemented, demo pending: [record](docs/story2-task1-client-connections.md) |
| **Story 3** – web search server | `mcp-tools` | 8092 | Implemented, demo pending: [record](docs/story3-task1-web-search.md) |
| **Story 4** – authentication and per-tool scopes | `mcp-governance` | 8093 | Implemented, demo pending: [record](docs/story4-task1-auth-scopes.md) |

## Architecture

```mermaid
flowchart LR
    client["mcp-client :8091"] -->|MCP, Streamable HTTP| kb["mcp-kb-server :8090"]
    client -->|MCP, Streamable HTTP| tools["mcp-tools :8092"]
    client -->|gets tokens| gov["mcp-governance :8093"]
    kb -.->|gets signing key| gov
    tools -.->|gets signing key| gov
    kb -->|REST| rag["DevDocs AI gateway :8080<br/>POST /api/query/retrieve"]
    tools -->|HTTPS| web["Tavily web search API"]
```

DevDocs AI runs separately and is used as a black box through its REST API. The module `mcp-common` holds the code shared by the MCP servers: access control, input validation, structured errors and calls to other services.

**Stack:** Java 21, Spring Boot 4.2, Spring AI 2.1 (MCP), Spring Security 7 (OAuth 2.0), Maven, Docker Compose.

## Run

Start [DevDocs AI](https://github.com/LukeTruongITBA/DevDocs-AI) first. Without it the services still start, but `search_knowledge` answers `UPSTREAM_UNAVAILABLE`.

With Docker (the first command needs Node.js, and creates `.env` with a random `MCP_CLIENT_SECRET`):

```powershell
node scripts/init-env.mjs
docker compose up -d --build
```

For `web_search`, put a free [Tavily](https://app.tavily.com) API key in `.env` as `TAVILY_API_KEY`. Without a key the server uses Tavily's keyless mode, which has strict limits.

One service without Docker (needs Java 21):

```powershell
.\mvnw.cmd -pl mcp-kb-server -am package -DskipTests
java -jar mcp-kb-server/target/mcp-kb-server.jar
```

This way `.env` is not read: set variables such as `TAVILY_API_KEY` in the shell instead. `mcp-client` and `mcp-governance` need the same `MCP_CLIENT_SECRET`, and the MCP servers only accept calls while `mcp-governance` runs too.

Check it at `http://localhost:8090/actuator/health`. The MCP endpoint of both servers is `/mcp`. `http://localhost:8091/api/servers` shows whether `mcp-client` is connected to them.

Both MCP endpoints need an access token. `node scripts/token.mjs mcp-tools tools:web_search` prints one for tests and demos.

> Tokens travel over plain HTTP, so Compose publishes the ports on `127.0.0.1` only. Without Docker, all services also listen on `127.0.0.1` only.

## Test

```powershell
.\mvnw.cmd verify
```

With all services running, check the servers with MCP Inspector (needs Node.js). `--live` adds one real search: it needs DevDocs AI for `mcp-kb-server`, and uses one Tavily credit for `mcp-tools`.

```powershell
node scripts/inspector-check.mjs mcp-kb-server --live
node scripts/inspector-check.mjs mcp-tools --live
```

With the Compose stack running, check `mcp-client`. `--outage` stops the `mcp-tools` container for a moment and starts it again:

```powershell
node scripts/client-check.mjs --outage
```

CI runs the tests on every pull request and on `main`. It also builds the Compose stack, checks the health of every service and runs both Inspector checks without `--live` and the check of `mcp-client`.

## Configuration

| Variable | Default | Purpose |
|---|---|---|
| `MCP_KB_SERVER_PORT` | `8090` | Host port of `mcp-kb-server` |
| `MCP_CLIENT_PORT` | `8091` | Host port of `mcp-client` |
| `MCP_TOOLS_PORT` | `8092` | Host port of `mcp-tools` |
| `MCP_GOVERNANCE_PORT` | `8093` | Host port of `mcp-governance` |
| `MCP_CLIENT_SECRET` | none, required | Password of `mcp-client` at `mcp-governance`, at least 32 characters |
| `MCP_TOKEN_LIFETIME` | `5m` | How long an access token is valid |
| `DEVDOCS_BASE_URL` | `http://host.docker.internal:8080` | DevDocs AI gateway. Outside Compose the default is `http://localhost:8080` |
| `DEVDOCS_CONNECT_TIMEOUT` | `2s` | Time allowed to connect to DevDocs AI |
| `DEVDOCS_READ_TIMEOUT` | `20s` | Time allowed for a DevDocs AI answer |
| `TAVILY_API_KEY` | empty | Tavily API key for `web_search`. Empty selects the keyless mode |
| `WEB_SEARCH_REQUESTS_PER_MINUTE` | `20` | Searches allowed in any 60 seconds, over all clients |
| `WEB_SEARCH_CONNECT_TIMEOUT` | `3s` | Time allowed to connect to Tavily |
| `WEB_SEARCH_READ_TIMEOUT` | `15s` | Time allowed for a Tavily answer |
| `MCP_CONNECT_TIMEOUT` | `3s` | Time allowed for `mcp-client` to connect to a server |
| `MCP_REQUEST_TIMEOUT` | `10s` | Time allowed for an MCP handshake or ping |
| `MCP_CHECK_INTERVAL` | `10s` | Pause between two checks of a server |

Secrets go only in `.env`, which is git-ignored.

## Definition of done

A task is done when its own acceptance criteria are met and:

- the code is reviewed and merged to `main` through a pull request;
- automated tests pass, with at least one success path and one failure path;
- there are no secrets in the repository, and configuration is documented;
- errors and key events are logged;
- the README or docs are updated, and the result is demonstrated to the product owner.
