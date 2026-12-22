# DevDocs MCP

MCP services on top of the [DevDocs AI](https://github.com/LukeTruongITBA/DevDocs-AI) knowledge base. Individual project for **Epic 2 (MCP)** of the IAPC course, following Epic 1 (RAG).

## Status

The scope is Task 1 of Stories 1–4. `mcp-kb-server` offers the `search_knowledge` tool. The other three services are only a skeleton: they start and report health.

| Story – Task 1 | Service | Port | Status |
|---|---|---:|---|
| **Story 1** – `search_knowledge` tool | `mcp-kb-server` | 8090 | Implemented, demo pending: [record](docs/story1-task1-search-knowledge.md) |
| **Story 2** – client connection and capability handshake | `mcp-client` | 8091 | Planned |
| **Story 3** – web search server | `mcp-tools` | 8092 | Planned |
| **Story 4** – authentication and per-tool scopes | `mcp-governance` | 8093 | Planned |

## Architecture

The diagram shows the target design. Only the arrow from `mcp-kb-server` to DevDocs AI is implemented so far.

```mermaid
flowchart LR
    client["mcp-client :8091"] -->|MCP, Streamable HTTP| kb["mcp-kb-server :8090"]
    client -->|MCP, Streamable HTTP| tools["mcp-tools :8092"]
    client -.->|gets token| gov["mcp-governance :8093"]
    kb -->|REST| rag["DevDocs AI gateway :8080<br/>POST /api/query/retrieve"]
    tools -->|HTTPS| web["Web search API"]
```

DevDocs AI runs separately and is used as a black box through its REST API.

**Stack:** Java 21, Spring Boot 4.2, Spring AI 2.1 (MCP starters), Maven, Docker Compose.

## Run

Start [DevDocs AI](https://github.com/LukeTruongITBA/DevDocs-AI) first. Without it the services still start, but `search_knowledge` answers `UPSTREAM_UNAVAILABLE`.

With Docker:

```powershell
Copy-Item .env.example .env
docker compose up -d --build
```

One service without Docker (needs Java 21):

```powershell
.\mvnw.cmd -pl mcp-kb-server spring-boot:run
```

Check it at `http://localhost:8090/actuator/health`. The MCP endpoint of both servers is `/mcp`.

> The MCP endpoints have no authentication until Story 4 Task 1 is done, so Compose publishes the ports on `127.0.0.1` only. Without Docker, `mcp-kb-server` also listens on `127.0.0.1` only; the other services have no such default yet.

## Test

```powershell
.\mvnw.cmd verify
```

With `mcp-kb-server` running, check it with MCP Inspector (needs Node.js). Add `--live` when DevDocs AI is running too:

```powershell
node scripts/inspector-check.mjs --live
```

CI runs the tests on every pull request and on `main`. It also builds the Compose stack, checks the health of every service and runs the Inspector check without `--live`.

## Configuration

| Variable | Default | Purpose |
|---|---|---|
| `MCP_KB_SERVER_PORT` | `8090` | Host port of `mcp-kb-server` |
| `MCP_CLIENT_PORT` | `8091` | Host port of `mcp-client` |
| `MCP_TOOLS_PORT` | `8092` | Host port of `mcp-tools` |
| `MCP_GOVERNANCE_PORT` | `8093` | Host port of `mcp-governance` |
| `DEVDOCS_BASE_URL` | `http://host.docker.internal:8080` | DevDocs AI gateway. Outside Compose the default is `http://localhost:8080` |
| `DEVDOCS_CONNECT_TIMEOUT` | `2s` | Time allowed to connect to DevDocs AI |
| `DEVDOCS_READ_TIMEOUT` | `20s` | Time allowed for a DevDocs AI answer |

Secrets go only in `.env`, which is git-ignored.

## Definition of done

A task is done when its own acceptance criteria are met and:

- the code is reviewed and merged to `main` through a pull request;
- automated tests pass, with at least one success path and one failure path;
- there are no secrets in the repository, and configuration is documented;
- errors and key events are logged;
- the README or docs are updated, and the result is demonstrated to the product owner.
