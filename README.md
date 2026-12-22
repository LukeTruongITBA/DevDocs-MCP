# DevDocs MCP

MCP services on top of the [DevDocs AI](https://github.com/LukeTruongITBA/DevDocs-AI) knowledge base. Individual project for **Epic 2 (MCP)** of the IAPC course, following Epic 1 (RAG).

## Status

The scope is Task 1 of Stories 1–4. **Only the project skeleton exists so far**: the services start and report health, and the two MCP servers answer the MCP handshake but expose no tools yet.

| Story – Task 1 | Service | Port | Status |
|---|---|---:|---|
| **Story 1** – `search_knowledge` tool | `mcp-kb-server` | 8090 | Planned |
| **Story 2** – client connection and capability handshake | `mcp-client` | 8091 | Planned |
| **Story 3** – web search server | `mcp-tools` | 8092 | Planned |
| **Story 4** – authentication and per-tool scopes | `mcp-governance` | 8093 | Planned |

## Architecture

The diagram shows the target design. The arrows between services are not implemented yet.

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

> The MCP endpoints have no authentication until Story 4 Task 1 is done, so Compose publishes the ports on `127.0.0.1` only.

## Test

```powershell
.\mvnw.cmd verify
```

CI runs the same tests on every pull request and on `main`, then builds the Compose stack and checks the health of every service.

## Configuration

| Variable | Default | Purpose |
|---|---|---|
| `MCP_KB_SERVER_PORT` | `8090` | Host port of `mcp-kb-server` |
| `MCP_CLIENT_PORT` | `8091` | Host port of `mcp-client` |
| `MCP_TOOLS_PORT` | `8092` | Host port of `mcp-tools` |
| `MCP_GOVERNANCE_PORT` | `8093` | Host port of `mcp-governance` |

Secrets go only in `.env`, which is git-ignored.

## Definition of done

A task is done when its own acceptance criteria are met and:

- the code is reviewed and merged to `main` through a pull request;
- automated tests pass, with at least one success path and one failure path;
- there are no secrets in the repository, and configuration is documented;
- errors and key events are logged;
- the README or docs are updated, and the result is demonstrated to the product owner.
