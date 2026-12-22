// Prepares .env: creates it from .env.example if it is missing, and fills in MCP_CLIENT_SECRET with
// a random value if it has none. Existing values stay as they are. Prints no secret.
//
//   node scripts/init-env.mjs
import { randomBytes } from "node:crypto";
import { existsSync, readFileSync, writeFileSync } from "node:fs";

const env = new URL("../.env", import.meta.url);
const example = new URL("../.env.example", import.meta.url);
const SECRET = /^MCP_CLIENT_SECRET=[ \t]*$/m;

const isNew = !existsSync(env);
let text = readFileSync(isNew ? example : env, "utf8");
const secret = `MCP_CLIENT_SECRET=${randomBytes(32).toString("hex")}`;
let isSecretNew = true;
if (SECRET.test(text)) {
  text = text.replace(SECRET, secret);
} else if (/^MCP_CLIENT_SECRET=/m.test(text)) {
  isSecretNew = false;
} else {
  text = `${text.trimEnd()}\n\n# Password of mcp-client at mcp-governance.\n${secret}\n`;
}
if (isNew || isSecretNew) {
  writeFileSync(env, text, { mode: 0o600 });
}
console.log(isNew ? "Created .env." : ".env exists.", isSecretNew ? "Added a new MCP_CLIENT_SECRET." : "Nothing to add.");
