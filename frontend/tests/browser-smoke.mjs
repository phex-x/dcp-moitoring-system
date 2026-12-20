import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { mkdir } from "node:fs/promises";
import { chromium, request } from "playwright";

// Запускать с отдельной демонстрационной БД. Тест создаёт данные через Gateway.
const frontendUrl = process.env.DCP_E2E_FRONTEND_URL ?? "http://localhost:5173";
const gatewayUrl = process.env.DCP_E2E_API_URL ?? "http://localhost:8080";
const username = process.env.DCP_E2E_USERNAME;
const password = process.env.DCP_E2E_PASSWORD;
assert(
  username && password,
  "Укажите DCP_E2E_USERNAME и DCP_E2E_PASSWORD администратора тестового стенда",
);
const suffix = randomUUID().slice(0, 8);
const context = await request.newContext({ baseURL: gatewayUrl });
let accessToken;
async function call(path, body) {
  const response = await context.fetch(`/api/v1${path}`, {
    method: body === undefined ? "GET" : "POST",
    data: body,
    headers: accessToken ? { Authorization: `Bearer ${accessToken}` } : {},
  });
  assert(
    response.ok(),
    `${path}: HTTP ${response.status()} ${await response.text()}`,
  );
  return response.status() === 204 ? undefined : response.json();
}

const admin = await call("/auth/login", { username, password });
accessToken = admin.accessToken;
const center = await call("/data-centers", {
  code: `E2E-${suffix}`,
  name: `ЦОД ${suffix}`,
  status: "ACTIVE",
  location: "Москва",
  pueTarget: 1.4,
});
const rack = await call("/racks", {
  dataCenterId: center.id,
  code: `R-${suffix}`,
  name: `Стойка ${suffix}`,
  status: "ACTIVE",
});
const server = await call("/servers", {
  rackId: rack.id,
  hostname: `server-${suffix}`,
  assetTag: `E2E-${suffix}`,
  status: "ACTIVE",
  ratedPowerW: 900,
});
const source = await call("/sources", {
  dataCenterId: center.id,
  name: `Simulator ${suffix}`,
  type: "SIMULATOR",
  status: "ACTIVE",
  pollIntervalSec: 60,
});
const job = await call(`/sources/${source.id}/sync`, { samplesPerServer: 3 });
assert.equal(job.status, "SUCCEEDED");
assert(job.recordsSaved > 0);
const catalogSource = await call("/ecology/sources", {
  name: `Каталог ${suffix}`,
  type: "OTHER",
  externalRef: "demo://default",
});
const inventory = await call(
  `/ecology/sources/${catalogSource.id}/inventory`,
  {},
);
assert.equal(inventory.status, "SUCCEEDED");
const end = new Date();
const start = new Date(end.getTime() - 86400000);
await call("/ecology/recalculate", {
  periodStart: start.toISOString(),
  periodEnd: end.toISOString(),
  volumeBudgetBytes: 1000000000,
});
const retentionPolicy = await call("/ecology/retention-policies", {
  sourceId: catalogSource.id,
  name: `Политика ${suffix}`,
  retentionDays: 1,
  archiveAfterDays: 1,
  approvalRequired: true,
  active: true,
});
const accounts = {};
for (const role of ["USER", "DATA_STEWARD", "STORAGE_ADMIN", "AUDITOR"]) {
  const name = `e2e-${role.toLowerCase()}-${suffix}`;
  const secret = `Smoke!${randomUUID()}`;
  await call("/users", {
    username: name,
    email: `${name}@example.test`,
    password: secret,
    firstName: "Тест",
    lastName: role,
    roles: [role],
  });
  accounts[role] = { username: name, password: secret };
}

const browser = await chromium.launch({ headless: true });
const screens = [
  "/dashboard",
  "/data-centers",
  "/racks",
  "/servers",
  "/sources",
  "/measurements",
  "/ecology/sources",
  "/ecology/catalog",
  "/ecology/analysis",
  "/ecology/duplicates",
  "/ecology/dark-data",
  "/ecology/quality",
  "/ecology",
  "/ecology/recommendations",
  "/ecology/retention",
  "/audit",
  "/admin",
  "/about",
];
const errors = [];
async function login(account) {
  const page = await browser.newPage({
    viewport: { width: 1440, height: 900 },
  });
  page.on("pageerror", (error) => errors.push(`JavaScript: ${error.message}`));
  page.on("response", (response) => {
    const path = new URL(response.url()).pathname;
    if (
      path.startsWith("/api/v1/") &&
      response.status() >= 400 &&
      !(
        response.status() === 404 &&
        (path.includes("/current") || path.includes("/server-latest/"))
      )
    )
      errors.push(`${response.status()} ${path}`);
  });
  await page.goto(`${frontendUrl}/login`);
  await page
    .locator("input:not([type=password]):not([type=hidden])")
    .first()
    .fill(account.username);
  await page.locator("input[type=password]").fill(account.password);
  await page.locator("button[type=submit]").first().click();
  await page.waitForURL(/\/dashboard(?:[?#]|$)/, { timeout: 20000 });
  await page.waitForLoadState("networkidle");
  return page;
}
async function visit(page, route) {
  if (new URL(page.url()).pathname !== route) {
    const link = page.locator(`a[href="${route}"]`).first();
    await link.waitFor({ state: "visible", timeout: 10000 });
    await link.click();
    await page.waitForURL((url) => url.pathname === route);
  }
  await page.locator("main").waitFor({ state: "visible" });
  await page.waitForFunction(
    () => document.querySelectorAll("main .loading").length === 0,
    undefined,
    { timeout: 20000 },
  );
  await page.waitForLoadState("networkidle");
  assert(
    await page.locator("main").isVisible(),
    `Нет основного содержимого ${route}`,
  );
  const text = await page.locator("main").innerText();
  assert(text.trim().length > 20, `Пустая страница ${route}`);
  console.log(`OK ${route}`);
}
try {
  const page = await login({ username, password });
  for (const route of screens) await visit(page, route);
  await visit(page, "/data-centers");
  await page
    .getByText(center.name, { exact: true })
    .first()
    .waitFor({ state: "visible", timeout: 20000 });
  await page.getByRole("button", { name: "Добавить ЦОД", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("Код *", { exact: true }).fill(`UI-${suffix}`);
  await dialog
    .getByLabel("Название *", { exact: true })
    .fill(`ЦОД UI ${suffix}`);
  const createCenter = page.waitForResponse(
    (r) =>
      r.url().endsWith("/api/v1/data-centers") &&
      r.request().method() === "POST",
  );
  await dialog.getByRole("button", { name: "Сохранить", exact: true }).click();
  assert((await createCenter).ok(), "Создание ЦОД из UI");
  await page.getByText(`ЦОД UI ${suffix}`, { exact: true }).waitFor();
  await visit(page, "/sources");
  await page
    .getByRole("row")
    .filter({ hasText: source.name })
    .getByRole("button", { name: "Сборы", exact: true })
    .click();
  const sourceDialog = page.getByRole("dialog");
  const syncResponse = page.waitForResponse(
    (r) =>
      r.url().endsWith(`/sources/${source.id}/sync`) &&
      r.request().method() === "POST",
  );
  await sourceDialog
    .getByRole("button", { name: "Синхронизировать", exact: true })
    .click();
  assert.equal((await (await syncResponse).json()).status, "SUCCEEDED");
  await sourceDialog
    .getByRole("button", { name: "Закрыть", exact: true })
    .click();
  await visit(page, "/ecology/sources");
  const sourceRow = page
    .getByRole("row")
    .filter({ hasText: catalogSource.name });
  const inventoryResponse = page.waitForResponse(
    (r) =>
      r.url().endsWith(`/sources/${catalogSource.id}/inventory`) &&
      r.request().method() === "POST",
  );
  await sourceRow
    .getByRole("button", { name: "Инвентаризация", exact: true })
    .click();
  assert.equal((await (await inventoryResponse).json()).status, "SUCCEEDED");
  await visit(page, "/ecology/analysis");
  const analysisResponse = page.waitForResponse(
    (r) => r.url().endsWith("/analysis/run") && r.request().method() === "POST",
  );
  await page
    .getByRole("button", { name: "Запустить анализ", exact: true })
    .click();
  assert((await analysisResponse).ok(), "Запуск анализа из UI");
  await visit(page, "/ecology");
  for (const [label, value] of [
    ["Вес: Объём", "0"],
    ["Вес: Избыточность", "0.5"],
    ["Вес: Актуальность", "0.5"],
    ["Вес: Качество", "0"],
  ])
    await page.getByLabel(label).fill(value);
  const recalculateResponse = page.waitForResponse(
    (r) =>
      r.url().endsWith("/ecology/recalculate") &&
      r.request().method() === "POST",
  );
  await page.getByRole("button", { name: "Пересчитать", exact: true }).click();
  assert((await recalculateResponse).ok(), "Пересчёт из UI с нулевыми весами");
  await visit(page, "/ecology/retention");
  const policyRow = page
    .getByRole("row")
    .filter({ hasText: retentionPolicy.name });
  const evaluateResponse = page.waitForResponse(
    (r) =>
      r.url().endsWith("/retention/evaluate") &&
      r.request().method() === "POST",
  );
  await policyRow.getByRole("button", { name: "Оценить", exact: true }).click();
  assert((await evaluateResponse).ok(), "Оценка retention из UI");
  const candidateRow = page
    .getByRole("row")
    .filter({ hasText: retentionPolicy.id })
    .filter({
      has: page.getByRole("button", { name: "Согласовать", exact: true }),
    })
    .first();
  await candidateRow.waitFor({ state: "visible", timeout: 20000 });
  page.once("dialog", (d) => d.accept());
  const approveResponse = page.waitForResponse(
    (r) =>
      r.url().includes("/retention/actions/") &&
      r.url().endsWith("/approve") &&
      r.request().method() === "POST",
  );
  await candidateRow
    .getByRole("button", { name: "Согласовать", exact: true })
    .click();
  const approved = await (await approveResponse).json();
  assert.equal(approved.status, "APPROVED");
  const approvedRow = page
    .getByRole("row")
    .filter({ hasText: approved.objectId })
    .filter({ hasText: retentionPolicy.id });
  page.once("dialog", (d) => d.accept());
  const executeResponse = page.waitForResponse(
    (r) =>
      r.url().endsWith(`/retention/actions/${approved.id}/execute`) &&
      r.request().method() === "POST",
  );
  await approvedRow
    .getByRole("button", { name: "Выполнить", exact: true })
    .click();
  assert.equal((await (await executeResponse).json()).status, "EXECUTED");

  console.log(
    "OK UI create, sync, inventory, analysis, recalculate, retention evaluation/approval/execution",
  );

  await visit(page, "/dashboard");
  await page.getByLabel("ЦОД", { exact: true }).selectOption(center.id);
  await page.getByRole("button", { name: "Обновить", exact: true }).click();
  await page
    .getByRole("cell", { name: server.hostname, exact: true })
    .waitFor({ state: "visible", timeout: 20000 });
  await page.waitForFunction(
    () => document.querySelectorAll("main .loading").length === 0,
    undefined,
    { timeout: 20000 },
  );
  if (process.env.DCP_E2E_SCREENSHOTS) {
    await mkdir(process.env.DCP_E2E_SCREENSHOTS, { recursive: true });
    await page.screenshot({
      path: `${process.env.DCP_E2E_SCREENSHOTS}/dashboard.png`,
      fullPage: true,
    });
    await page.setViewportSize({ width: 390, height: 844 });
    await page.screenshot({
      path: `${process.env.DCP_E2E_SCREENSHOTS}/dashboard-mobile.png`,
      fullPage: true,
    });
  }
  await page.reload();
  await page.waitForURL(/\/dashboard(?:[?#]|$)/);
  await page.waitForLoadState("networkidle");
  assert(
    await page.locator("main").isVisible(),
    "Сессия не восстановилась после reload",
  );
  await page.close();
  const allowed = {
    USER: ["/dashboard", "/ecology", "/ecology/recommendations", "/about"],
    DATA_STEWARD: [
      "/dashboard",
      "/measurements",
      "/ecology/catalog",
      "/ecology/quality",
      "/ecology/retention",
    ],
    STORAGE_ADMIN: [
      "/dashboard",
      "/data-centers",
      "/sources",
      "/ecology/retention",
    ],
    AUDITOR: [
      "/dashboard",
      "/data-centers",
      "/ecology/catalog",
      "/ecology/quality",
      "/ecology/retention",
      "/audit",
    ],
  };
  for (const [role, routes] of Object.entries(allowed)) {
    const rolePage = await login(accounts[role]);
    for (const route of routes) await visit(rolePage, route);
    assert.equal(
      await rolePage.locator('a[href="/admin"]').count(),
      0,
      `${role}: доступна административная ссылка`,
    );
    await rolePage.goto(`${frontendUrl}/admin`);
    await rolePage
      .getByText("Доступ ограничен", { exact: true })
      .waitFor({ state: "visible", timeout: 20000 });
    await rolePage.waitForLoadState("networkidle");
    assert.equal(
      await rolePage.locator('a[href="/admin"]').count(),
      0,
      `${role}: доступна административная ссылка после прямого перехода`,
    );
    await rolePage.close();
  }
  assert.deepEqual(errors, [], "Ошибки API/JavaScript при обходе экранов");
  console.log(
    "Browser smoke: все экраны ADMIN, восстановление сессии и RBAC четырёх ролей пройдены.",
  );
} finally {
  await browser.close();
  await context.dispose();
}
