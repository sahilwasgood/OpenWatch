// OpenWatch desktop web server — serves the web consoles + payloads.json,
// and sinks app/console logs via POST /log (appended to server-log.txt).
// Zero dependencies. Run:  ./openwatch-server [docsDir] [port]
// Default dir: ./docs when run from the repo root, else the current directory.
const args = Deno.args;
function pickRoot(): string {
  const candidates: string[] = [];
  if (args[0]) candidates.push(args[0]);
  candidates.push("docs", ".");
  for (const c of candidates) {
    try {
      const st = Deno.statSync(c);
      if (st.isDirectory) {
        try { Deno.statSync(c + "/index.html"); return c; } catch { /* keep looking */ }
      }
    } catch { /* next */ }
  }
  return args[0] ?? ".";
}
const root = pickRoot();
const port = Number(args[1] ?? 8443);
const logFile = "server-log.txt";
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Methods": "GET, POST, OPTIONS", "Access-Control-Allow-Headers": "Content-Type, Authorization" };

Deno.serve({ port, hostname: "127.0.0.1" }, async (req) => {
  const url = new URL(req.url);
  if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: cors });
  if (url.pathname === "/log" && req.method === "POST") {
    try {
      const text = await req.text();
      await Deno.writeTextFile(logFile, text, { append: true });
    } catch { /* ignore */ }
    return new Response(null, { status: 204, headers: cors });
  }
  let path = decodeURIComponent(url.pathname);
  if (path === "/") path = "/index.html";
  const file = root + path;
  try {
    const data = await Deno.readFile(file);
    const ext = path.split(".").pop() ?? "";
    const type = ext === "html" ? "text/html; charset=utf-8"
      : ext === "json" ? "application/json"
      : ext === "png" ? "image/png"
      : ext === "js" ? "text/javascript"
      : ext === "css" ? "text/css"
      : "application/octet-stream";
    return new Response(data, { headers: { ...cors, "Content-Type": type, "Cache-Control": "no-store" } });
  } catch {
    return new Response("not found: " + path, { status: 404, headers: cors });
  }
});
console.log(`OpenWatch server on http://127.0.0.1:${port}/  serving ${root}  (logs -> ${logFile})`);
