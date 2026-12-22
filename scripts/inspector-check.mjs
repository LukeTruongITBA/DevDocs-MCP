// Checks a server with the MCP Inspector CLI.
//
//   node scripts/inspector-check.mjs [mcp-kb-server|mcp-tools] [--live] [url]
//
// Needs the token service mcp-governance, and MCP_CLIENT_SECRET in the environment or in .env.
// The server is mcp-kb-server if none is named. Without --live, only the contract, the access
// control and the error paths are checked. With --live, one real search runs too: mcp-kb-server then needs DevDocs AI with
// ingested documents, and mcp-tools needs internet access and uses one Tavily credit.
import { exec } from "node:child_process";
import { getToken } from "./token.mjs";

const INSPECTOR = "@modelcontextprotocol/inspector@2.20.0";
const args = process.argv.slice(2);
const live = args.includes("--live");
const PORTS = { "mcp-kb-server": 8090, "mcp-tools": 8092 };
const positional = args.filter((arg) => !arg.startsWith("--"));
const server = positional.find((arg) => arg in PORTS) ?? "mcp-kb-server";
const url = positional.find((arg) => !(arg in PORTS)) ?? `http://localhost:${PORTS[server]}/mcp`;
if (!/^https?:\/\/[\w.:[\]-]+\/[\w/-]*$/.test(url)) {
  console.error(`Not a valid server URL: ${url}`);
  process.exit(2);
}

// Arguments go through a shell because npx is a .cmd file on Windows, so they must not
// contain spaces or quotes. JSON arguments are avoided for the same reason. A token is safe inside
// quotes: it only has letters, digits, dots, dashes and underscores.
function inspect(token, ...cliArgs) {
  const command = ["npx", "-y", INSPECTOR, "--cli", url, "--transport", "http",
    "--header", `"Authorization: Bearer ${token}"`, ...cliArgs].join(" ");
  return new Promise((resolve, reject) => {
    exec(command, { timeout: 60_000, maxBuffer: 16 * 1024 * 1024 }, (failure, stdout, stderr) => {
      // The Inspector exits with a non-zero code when a tool returns isError, so read stdout first.
      try {
        resolve(JSON.parse(stdout));
      } catch {
        reject(new Error(`No JSON from the Inspector: ${stderr || failure}`));
      }
    });
  });
}

const { tool, limit, properties, liveCheck, isGoodResult } = {
  "mcp-kb-server": {
    tool: "search_knowledge",
    limit: "top_k",
    properties: "filter,query,top_k",
    liveCheck: "a valid query returns chunks with citations",
    isGoodResult: ({ content, citation }) => content && citation.source && citation.version,
  },
  "mcp-tools": {
    tool: "web_search",
    limit: "max_results",
    properties: "max_results,query",
    liveCheck: "a valid query returns titles, snippets and URLs labeled external and untrusted",
    isGoodResult: ({ title, snippet, url: link, origin, trusted }) =>
      title && snippet && /^https?:/.test(link) && origin === "external" && trusted === false,
  },
}[server];

const token = await getToken(server, `tools:${tool}`);
const tokenWithoutScope = await getToken(server);

const call = (...toolArgs) => callWith(token, ...toolArgs);
const callWith = (accessToken, ...toolArgs) =>
  inspect(accessToken, "--method", "tools/call", "--tool-name", tool, ...toolArgs.flatMap((arg) => ["--tool-arg", arg]));

function isInvalidInput(result, field) {
  const error = result.structuredContent.error;
  return result.isError && error.code === "INVALID_INPUT" && error.details.problems[0].field === field;
}

const checks = {
  "a request without a token is refused": async () => {
    const response = await fetch(url, { method: "POST" });
    return response.status === 401 && response.headers.get("www-authenticate").startsWith("Bearer");
  },
  [`a token without the scope tools:${tool} returns FORBIDDEN`]: async () => {
    const result = await callWith(tokenWithoutScope, "query=bean");
    return result.isError && result.structuredContent.error.code === "FORBIDDEN";
  },
  [`tools/list shows ${tool} with a described schema`]: async () => {
    const { tools } = await inspect(token, "--method", "tools/list");
    const { inputSchema } = tools.find(({ name }) => name === tool);
    return Object.keys(inputSchema.properties).sort().join() === properties
      && inputSchema.required.join() === "query"
      && Object.values(inputSchema.properties).every(({ description }) => description);
  },
  [`${limit} above the limit returns INVALID_INPUT`]: async () =>
    isInvalidInput(await call("query=bean", `${limit}=99`), `/${limit}`),
  "a missing query returns INVALID_INPUT": async () =>
    isInvalidInput(await call(`${limit}=3`), "/query"),
};

if (live) {
  checks[liveCheck] = async () => {
    const result = await call("query=bean", `${limit}=2`);
    if (result.isError) {
      throw new Error(result.structuredContent.error.message);
    }
    const { results, result_count: count } = result.structuredContent;
    return count > 0 && count <= 2 && results.every(isGoodResult);
  };
}

const outcomes = await Promise.all(Object.entries(checks).map(async ([name, check]) => {
  try {
    return { name, passed: Boolean(await check()) };
  } catch (error) {
    return { name, passed: false, reason: error.message };
  }
}));
for (const { name, passed, reason } of outcomes) {
  console.log(`${passed ? "PASS" : "FAIL"}  ${name}${reason ? ` (${reason})` : ""}`);
}
process.exitCode = outcomes.every(({ passed }) => passed) ? 0 : 1;
