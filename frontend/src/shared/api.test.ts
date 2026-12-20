import { test } from "node:test";
import assert from "node:assert/strict";
import {
  api,
  ApiError,
  loginSession,
  logoutSession,
  normalizePage,
  getSession,
} from "./api.ts";
const json = (value: unknown, status = 200) =>
  new Response(JSON.stringify(value), {
    status,
    headers: { "Content-Type": "application/json" },
  });
const pair = (n: number) => ({
  accessToken: `access${n}`,
  refreshToken: `refresh${n}`,
  user: { id: "id", username: "operator", roles: ["USER"] },
});
test("parallel expired requests share a refresh, retry with rotated credentials and logout", async () => {
  let refreshes = 0,
    logoutBody: unknown;
  const original = globalThis.fetch;
  globalThis.fetch = async (input, init) => {
    const path = String(input);
    const auth = new Headers(init?.headers).get("Authorization");
    if (path.endsWith("/login")) return json(pair(1));
    if (path.endsWith("/refresh")) {
      refreshes++;
      await new Promise((r) => setTimeout(r, 15));
      assert.equal(JSON.parse(String(init?.body)).refreshToken, "refresh1");
      return json(pair(2));
    }
    if (path.endsWith("/logout")) {
      logoutBody = JSON.parse(String(init?.body));
      return new Response(null, { status: 204 });
    }
    return auth === "Bearer access2"
      ? json({ ok: true })
      : json({ detail: "Expired" }, 401);
  };
  try {
    await loginSession("operator", "password");
    const result = await Promise.all([
      api("/api/v1/test"),
      api("/api/v1/test"),
    ]);
    assert.deepEqual(result, [{ ok: true }, { ok: true }]);
    assert.equal(refreshes, 1);
    await logoutSession();
    assert.deepEqual(logoutBody, { refreshToken: "refresh2" });
    assert.equal(getSession(), null);
  } finally {
    globalThis.fetch = original;
  }
});
test("403 never refreshes and preserves traceId; pages and no-content work", async () => {
  const original = globalThis.fetch;
  let refreshes = 0;
  globalThis.fetch = async (input) => {
    const path = String(input);
    if (path.endsWith("/login")) return json(pair(1));
    if (path.endsWith("/refresh")) {
      refreshes++;
      return json(pair(2));
    }
    if (path.endsWith("/logout") || path.endsWith("/empty"))
      return new Response(null, { status: 204 });
    return json(
      { detail: "Forbidden", code: "FORBIDDEN", traceId: "trace-test" },
      403,
    );
  };
  try {
    await loginSession("operator", "password");
    await assert.rejects(
      api("/api/v1/forbidden"),
      (err) =>
        err instanceof ApiError &&
        err.status === 403 &&
        err.traceId === "trace-test",
    );
    assert.equal(refreshes, 0);
    assert.equal(await api("/api/v1/empty"), undefined);
    assert.deepEqual(
      normalizePage({
        content: [1],
        number: 2,
        size: 20,
        totalElements: 41,
        totalPages: 3,
      }),
      { items: [1], page: 2, size: 20, totalElements: 41, totalPages: 3 },
    );
    await logoutSession();
  } finally {
    globalThis.fetch = original;
  }
});
test("failed rotation clears the local session and surfaces the original 401", async () => {
  const original = globalThis.fetch;
  let refreshes = 0;
  globalThis.fetch = async (input) => {
    const path = String(input);
    if (path.endsWith("/login")) return json(pair(1));
    if (path.endsWith("/refresh")) refreshes++;
    return json({ detail: "Expired" }, 401);
  };
  try {
    await loginSession("operator", "password");
    await assert.rejects(
      api("/api/v1/test"),
      (err) => err instanceof ApiError && err.status === 401,
    );
    assert.equal(getSession(), null);
    assert.equal(refreshes, 1);
    await assert.rejects(api("/api/v1/test"));
    assert.equal(refreshes, 1);
  } finally {
    globalThis.fetch = original;
  }
});

test("Ecology error message and structured details are preserved", async () => {
  const original = globalThis.fetch;
  globalThis.fetch = async () =>
    json(
      {
        message: "Требуется согласование",
        code: "BUSINESS_RULE_VIOLATION",
        traceId: "trace-422",
        details: [{ field: "status", message: "Не согласовано" }],
      },
      422,
    );
  try {
    await assert.rejects(
      api("/api/v1/ecology/retention/actions/test/execute", { method: "POST" }),
      (err) =>
        err instanceof ApiError &&
        err.status === 422 &&
        err.message === "Требуется согласование" &&
        err.traceId === "trace-422" &&
        Array.isArray(err.details),
    );
  } finally {
    globalThis.fetch = original;
  }
});
