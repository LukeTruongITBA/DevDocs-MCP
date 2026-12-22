// Checks mcp-kb-server with the MCP Inspector CLI.
//
//   node scripts/inspector-check.mjs [--live] [url]
//
// Without --live, DevDocs AI may be down: only the contract and the error paths are checked.
// With --live, DevDocs AI must be running with ingested documents.
import { exec } from "node:child_process";

const INSPECTOR = "@modelcontextprotocol/inspector@2.20.0";
const args = process.argv.slice(2);
const live = args.includes("--live");
const url = args.find((arg) => !arg.startsWith("--")) ?? "http://localhost:8090/mcp";
if (!/^https?:\/\/[\w.:[\]-]+\/[\w/-]*$/.test(url)) {
  console.error(`Not a valid server URL: ${url}`);
  process.exit(2);
}

// Arguments go through a shell because npx is a .cmd file on Windows, so they must not
// contain spaces or quotes. JSON arguments are avoided for the same reason.
function inspect(...cliArgs) {
  const command = ["npx", "-y", INSPECTOR, "--cli", url, "--transport", "http", ...cliArgs].join(" ");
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

const call = (...toolArgs) =>
  inspect("--method", "tools/call", "--tool-name", "search_knowledge",
    ...toolArgs.flatMap((arg) => ["--tool-arg", arg]));

const checks = {
  "tools/list shows search_knowledge with a described schema": async () => {
    const { tools } = await inspect("--method", "tools/list");
    const tool = tools.find(({ name }) => name === "search_knowledge");
    const { properties, required } = tool.inputSchema;
    return Object.keys(properties).sort().join() === "filter,query,top_k"
      && required.join() === "query"
      && Object.values(properties).every(({ description }) => description);
  },
  "top_k above the limit returns INVALID_INPUT": async () => {
    const result = await call("query=bean", "top_k=99");
    const error = result.structuredContent.error;
    return result.isError && error.code === "INVALID_INPUT" && error.details.problems[0].field === "/top_k";
  },
  "a missing query returns INVALID_INPUT": async () => {
    const result = await call("top_k=3");
    const error = result.structuredContent.error;
    return result.isError && error.code === "INVALID_INPUT" && error.details.problems[0].field === "/query";
  },
};

if (live) {
  checks["a valid query returns chunks with citations"] = async () => {
    const result = await call("query=bean", "top_k=2");
    const { results, result_count: count } = result.structuredContent;
    return !result.isError && count > 0 && count <= 2
      && results.every(({ content, citation }) => content && citation.source && citation.version);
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
