import http from "node:http";
import { randomUUID } from "node:crypto";

const startTimeMs = Date.now();

export function createOrderServer(env = process.env) {
  const orders = [
    { id: "ord-1001", item: "kubernetes-node-pack", quantity: 2, status: "CONFIRMED" },
  ];

  const requestCounts = new Map();
  let durationSumSeconds = 0;
  let durationCount = 0;

  function incRequest(method, route, status) {
    const key = `${method}|${route}|${status}`;
    requestCounts.set(key, (requestCounts.get(key) ?? 0) + 1);
  }

  function isHealthy() {
    if (String(env.SIMULATE_UNHEALTHY ?? "false").toLowerCase() === "true") {
      return { ok: false, reason: "SIMULATE_UNHEALTHY flag is enabled" };
    }
    const dbUrl = env.APP_DB_URL ?? "postgres://sample-db:5432/orders";
    if (!dbUrl.startsWith("postgres://") && !dbUrl.startsWith("postgresql://") && !dbUrl.startsWith("memory://")) {
      return { ok: false, reason: `Invalid APP_DB_URL configuration: ${dbUrl}` };
    }
    return { ok: true, reason: "ok" };
  }

  function renderMetrics() {
    const health = isHealthy();
    const lines = [
      "# HELP sample_app_up Application health status (1=up, 0=down)",
      "# TYPE sample_app_up gauge",
      `sample_app_up ${health.ok ? 1 : 0}`,
      "# HELP process_resident_memory_bytes Resident memory size in bytes",
      "# TYPE process_resident_memory_bytes gauge",
      `process_resident_memory_bytes ${process.memoryUsage().rss}`,
      "# HELP http_requests_total Total HTTP requests handled by sample-app",
      "# TYPE http_requests_total counter",
    ];
    for (const [key, count] of requestCounts.entries()) {
      const [method, route, status] = key.split("|");
      lines.push(`http_requests_total{method="${method}",route="${route}",status="${status}"} ${count}`);
    }
    lines.push(
      "# HELP http_request_duration_seconds HTTP request duration summary",
      "# TYPE http_request_duration_seconds summary",
      `http_request_duration_seconds_sum ${durationSumSeconds.toFixed(6)}`,
      `http_request_duration_seconds_count ${durationCount}`,
      ""
    );
    return lines.join("\n");
  }

  return http.createServer((req, res) => {
    const reqStart = process.hrtime.bigint();
    const url = new URL(req.url ?? "/", "http://localhost");
    const route = url.pathname;
    const method = req.method ?? "GET";

    function finish(status, contentType, body) {
      const elapsedSec = Number(process.hrtime.bigint() - reqStart) / 1e9;
      durationSumSeconds += elapsedSec;
      durationCount += 1;
      incRequest(method, route, status);
      res.writeHead(status, { "Content-Type": contentType });
      res.end(body);
    }

    if (method === "GET" && route === "/health") {
      const health = isHealthy();
      const status = health.ok ? 200 : 503;
      return finish(
        status,
        "application/json",
        JSON.stringify({
          status: health.ok ? "UP" : "DOWN",
          reason: health.reason,
          version: env.APP_VERSION ?? "1.0.0",
          commitSha: env.APP_COMMIT_SHA ?? "local",
          uptimeSeconds: Math.floor((Date.now() - startTimeMs) / 1000),
        })
      );
    }

    if (method === "GET" && route === "/metrics") {
      return finish(200, "text/plain; version=0.0.4; charset=utf-8", renderMetrics());
    }

    const simulatedErrorRate = Number.parseFloat(env.SIMULATE_ERROR_RATE ?? "0");
    if (route.startsWith("/api/") && Number.isFinite(simulatedErrorRate) && simulatedErrorRate > 0) {
      if (Math.random() < simulatedErrorRate) {
        return finish(500, "application/json", JSON.stringify({ error: "Simulated upstream runtime failure" }));
      }
    }

    if (method === "GET" && route === "/api/orders") {
      return finish(200, "application/json", JSON.stringify({ items: orders, count: orders.length }));
    }

    if (method === "POST" && route === "/api/orders") {
      let raw = "";
      req.on("data", (chunk) => {
        raw += chunk;
      });
      req.on("end", () => {
        try {
          const parsed = raw ? JSON.parse(raw) : {};
          if (!parsed.item || typeof parsed.item !== "string") {
            return finish(400, "application/json", JSON.stringify({ error: "Field 'item' is required" }));
          }
          const order = {
            id: `ord-${randomUUID().slice(0, 8)}`,
            item: parsed.item.trim(),
            quantity: Number.isInteger(parsed.quantity) && parsed.quantity > 0 ? parsed.quantity : 1,
            status: "CONFIRMED",
          };
          orders.push(order);
          return finish(201, "application/json", JSON.stringify(order));
        } catch {
          return finish(400, "application/json", JSON.stringify({ error: "Invalid JSON payload" }));
        }
      });
      return;
    }

    return finish(404, "application/json", JSON.stringify({ error: "Not Found" }));
  });
}

if (import.meta.url === `file://${process.argv[1]}` || process.argv[1]?.endsWith("server.js")) {
  const port = Number.parseInt(process.env.PORT ?? "3000", 10);
  const server = createOrderServer(process.env);
  server.listen(port, "0.0.0.0", () => {
    console.log(JSON.stringify({ event: "sample_app_started", port }));
  });
}
