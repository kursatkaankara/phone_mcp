// Connects to the phone's MCP server with the official MCP TypeScript SDK client.
// Usage: node e2e-sdk-client.mjs <url-with-token> <dir containing node_modules>
import { createRequire } from "node:module";
import path from "node:path";

const [url, sdkDir] = process.argv.slice(2);
const require = createRequire(path.join(sdkDir, "index.js"));
const { Client } = require("@modelcontextprotocol/sdk/client/index.js");
const { StreamableHTTPClientTransport } = require("@modelcontextprotocol/sdk/client/streamableHttp.js");

const client = new Client({ name: "phone-mcp-e2e", version: "1.0.0" });
const transport = new StreamableHTTPClientTransport(new URL(url));
await client.connect(transport);
console.log("server", JSON.stringify(client.getServerVersion()), "protocol", transport.protocolVersion);

const { tools } = await client.listTools();
console.log("tools", tools.map((t) => t.name).join(","));
if (!tools.some((t) => t.name === "messages_search")) throw new Error("messages_search missing");

const result = await client.callTool({ name: "messages_search", arguments: { query: "merhaba", limit: 3 } });
console.log("call", JSON.stringify(result).slice(0, 500));
if (result.isError) throw new Error("messages_search returned an error");
if (!JSON.stringify(result).includes("Merhaba")) throw new Error("expected SMS not found");

const prompt = await client.getPrompt({ name: "summarize_unread_messages", arguments: {} });
console.log("prompt", JSON.stringify(prompt).slice(0, 200));
await client.close();
