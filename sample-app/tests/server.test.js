import assert from "node:assert/strict";
import test from "node:test";
import { createOrderServer } from "../src/server.js";

async function withServer(env, fn) {
  const server = createOrderServer(env);
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  try {
    await fn(baseUrl);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
}

test("GET /health returns 200 UP when configuration is valid", async () => {
  await withServer({ APP_DB_URL: "postgres://db:5432/orders" }, async (baseUrl) => {
    const res = await fetch(`${baseUrl}/health`);
    assert.equal(res.status, 200);
    const body = await res.json();
    assert.equal(body.status, "UP");
  });
});

test("GET /health returns 503 DOWN when APP_DB_URL is invalid", async () => {
  await withServer({ APP_DB_URL: "invalid://broken" }, async (baseUrl) => {
    const res = await fetch(`${baseUrl}/health`);
    assert.equal(res.status, 503);
    const body = await res.json();
    assert.equal(body.status, "DOWN");
  });
});

test("GET/POST /api/orders and GET /metrics work end-to-end", async () => {
  if (process.env.SIMULATE_UNIT_TEST_FAILURE === "true") {
    assert.equal(1, 2, "Simulated unit test failure in OrderServiceTest");
  }

  await withServer({ APP_DB_URL: "memory://test" }, async (baseUrl) => {
    const createRes = await fetch(`${baseUrl}/api/orders`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ item: "telemetry-agent", quantity: 3 }),
    });
    assert.equal(createRes.status, 201);
    const created = await createRes.json();
    assert.equal(created.item, "telemetry-agent");

    const listRes = await fetch(`${baseUrl}/api/orders`);
    assert.equal(listRes.status, 200);
    const listBody = await listRes.json();
    assert.equal(listBody.count, 2);

    const metricsRes = await fetch(`${baseUrl}/metrics`);
    assert.equal(metricsRes.status, 200);
    const metricsText = await metricsRes.text();
    assert.match(metricsText, /sample_app_up 1/);
    assert.match(metricsText, /http_requests_total/);
  });
});
