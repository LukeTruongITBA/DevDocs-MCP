// Checks that mcp-client handles servers that come and go.
//
//   node scripts/client-check.mjs [--outage]
//
// Needs the Compose stack. Waits until mcp-client is connected to every configured server.
// With --outage, it also stops the mcp-tools container, checks that only this server becomes
// unavailable, starts the container again and waits for the client to reconnect.
import { execFileSync } from "node:child_process";
import { setTimeout as sleep } from "node:timers/promises";

const URL = `http://localhost:${process.env.MCP_CLIENT_PORT ?? 8091}/api/servers`;
const MAX_WAIT_MS = 60_000;

async function states() {
  const response = await fetch(URL);
  const servers = await response.json();
  return Object.fromEntries(servers.map((server) => [server.name, server]));
}

async function check(name, isReached) {
  const start = Date.now();
  let last;
  while (Date.now() - start < MAX_WAIT_MS) {
    try {
      last = await states();
      if (isReached(last)) {
        console.log(`PASS  ${name} (after ${Math.round((Date.now() - start) / 1000)} s)`);
        return last;
      }
    } catch (error) {
      last = error.message;
    }
    await sleep(500);
  }
  // Not process.exit: it would skip the "finally" that starts the stopped container again.
  throw new Error(`FAIL  ${name}\n${JSON.stringify(last, null, 2)}`);
}

const compose = (...args) => execFileSync("docker", ["compose", ...args], { stdio: "pipe" });
const isConnected = (server) => server.state === "CONNECTED" && server.protocol_version && server.capabilities.tools;
const allConnected = (servers) => Object.values(servers).length === 2 && Object.values(servers).every(isConnected);

const before = await check("connected to both servers, with negotiated capabilities", allConnected);
for (const { name, server, protocol_version: version, capabilities } of Object.values(before)) {
  console.log(`      ${name}: ${server.name} ${server.version}, protocol ${version}, offers ${Object.keys(capabilities).join(", ")}`);
}

if (process.argv.includes("--outage")) {
  try {
    compose("stop", "mcp-tools");
    await check("mcp-tools stopped: only mcp-tools is unavailable", (servers) =>
      servers["mcp-tools"].state === "UNAVAILABLE" && isConnected(servers["mcp-kb-server"]));
  } finally {
    compose("start", "mcp-tools");
  }
  await check("mcp-tools started again: reconnected", allConnected);
}
