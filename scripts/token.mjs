// Gets an access token from mcp-governance, for tests and demos.
//
//   node scripts/token.mjs mcp-kb-server tools:search_knowledge
//   node scripts/token.mjs mcp-tools                             (a token that allows no tool)
//
// Needs MCP_CLIENT_SECRET in the environment or in .env. The token is valid for a few minutes.
import { pathToFileURL } from "node:url";

try {
  process.loadEnvFile(new URL("../.env", import.meta.url));
} catch {
  // No .env: the variables must be in the environment.
}

export async function getToken(server, scope) {
  // OAuth 2.0 requires URL encoding for the credentials in the header.
  const credentials = btoa(`mcp-client:${encodeURIComponent(process.env.MCP_CLIENT_SECRET ?? "")}`);
  const url = `http://localhost:${process.env.MCP_GOVERNANCE_PORT ?? 8093}/oauth2/token`;
  const response = await fetch(url, {
    method: "POST",
    headers: { Authorization: `Basic ${credentials}` },
    body: new URLSearchParams({ grant_type: "client_credentials", resource: server, ...(scope && { scope }) }),
  });
  const answer = await response.json();
  if (!response.ok) {
    throw new Error(`No access token from ${url}: HTTP status ${response.status}, ${answer.error}`);
  }
  return answer.access_token;
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    console.log(await getToken(process.argv[2], process.argv.slice(3).join(" ")));
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
