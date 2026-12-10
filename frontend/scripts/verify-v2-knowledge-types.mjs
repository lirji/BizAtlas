import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { chromium, expect as playwrightExpect } from "@playwright/test";

const expect = playwrightExpect.configure({ timeout: 12000 });
const daily = "http://127.0.0.1:15173";
const preview = process.env.BIZATLAS_UI_PREVIEW ?? "http://127.0.0.1:15185";
const output = process.env.BIZATLAS_UI_EVIDENCE;
const accountsPath = process.env.BIZATLAS_UI_TEST_ACCOUNTS;
const baseline = process.argv.includes("--baseline");
const release = 81;
const readingApi = "/api/v2/web/reading";
const signIn = "/oauth2/authorization/bizatlas-v2-web";
const developerTitle = "开发视图";
const viewports = [{ width: 1440, height: 1000 }, { width: 390, height: 844 }];
const visibleFields = {
  CAPABILITY: "outcome", SCENARIO: "actorTrigger", FUNCTION: "behavior", RULE: "decision",
  FLOW: "startEnd", UX_PATTERN: "task", METRIC: "calculation", DOMAIN_MODEL: "entities",
  ACCESS_PATTERN: "policy", TECHNIQUE: "mechanism", CHECK: "assertions", CASE: "observation",
};

// 样本固定真实 R81 引用，覆盖结构化流程、业务图解及跨版本阅读；正文始终从运行网关取回。
const samples = [
  { type: "CAPABILITY", id: "cap.erp.operating-map", panel: "能力目标与边界" },
  { type: "SCENARIO", id: "scn.account.change-email", panel: "场景与处理路径" },
  { type: "FUNCTION", id: "fn.account.bind-contact", panel: "功能操作与结果" },
  { type: "RULE", id: "rule.coupon.threshold-basis", panel: "业务判断与边界" },
  { type: "FLOW", id: "flow.wms.inbound-handoffs", panel: "流程与协作" },
  { type: "UX_PATTERN", id: "ux.aftersale.split-refund-desk", panel: "业务说明" },
  { type: "METRIC", id: "metric.ads.invoice-reconciliation", panel: "指标定义与口径" },
  { type: "DOMAIN_MODEL", id: "model.coupon.funding-receipt", panel: "业务对象与约束" },
  { type: "ACCESS_PATTERN", id: "access.account.secure-roles", panel: "角色与授权" },
  { type: "TECHNIQUE", id: "tech.ads.locked-event-ledger-replay", panel: "方案与取舍" },
  { type: "CHECK", id: "check.ads.invoice-reconciliation", panel: "验收检查" },
  { type: "CASE", id: "case.saas.hybrid-bill", panel: "案例过程与观察" },
];
const additionalUx = { type: "UX_PATTERN", id: "ux.account.identity-detail", version: 2, panel: "业务说明" };
const cases = [...samples, additionalUx];
const schema = JSON.parse(await readFile(new URL("../../schemas/knowledge-card.schema.json", import.meta.url), "utf8"));
assert.deepEqual(samples.map(({ type }) => type).sort(), [...schema.properties.type.enum].sort());
assert.match(preview, /^http:\/\/127\.0\.0\.1:\d{4,5}$/);
assert.notEqual(preview, daily);
assert(output && accountsPath, "设置浏览器证据目录和已批准的本机测试身份文件");
const accounts = JSON.parse(await readFile(accountsPath, "utf8"));
const identity = new URL((await fetch(daily + signIn, { redirect: "manual" })).headers.get("location")).origin;
assert.match(identity, /^http:\/\/127\.0\.0\.1:\d{4,5}$/);
await mkdir(output, { recursive: true, mode: 0o700 });
const evidence = { release, baseline, cases: [], checks: {}, screenshots: [], errors: [] };
const browser = await chromium.launch({ executablePath: process.env.BIZATLAS_CHROMIUM_PATH });

function exactPath({ id, version = 1 }, sequence = release) {
  return `${readingApi}/releases/${sequence}/knowledge/${encodeURIComponent(id)}/${version}`;
}

function cardPath({ id, version = 1 }, sequence = release) {
  return `/knowledge/${encodeURIComponent(id)}/${version}?release=${sequence}`;
}

async function authenticated(role) {
  const context = await browser.newContext();
  await context.route("**/*", (route) => {
    const request = route.request();
    const target = new URL(request.url());
    if (target.origin === identity) return route.continue();
    return [daily, preview].includes(target.origin) && ["GET", "HEAD"].includes(request.method())
      ? route.continue() : route.abort();
  });
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  await page.goto(daily + signIn);
  await page.locator("#username").fill(accounts[role].username);
  await page.locator("#password").fill(accounts[role].password);
  await Promise.all([
    page.waitForURL((url) => url.origin === daily && !url.pathname.startsWith("/login/")),
    page.locator("#kc-login").click(),
  ]);
  return { page, context };
}

async function open(page, url, title) {
  await page.goto(url, { waitUntil: "domcontentloaded" });
  await expect(page.getByRole("heading", { level: 1, name: title, exact: true })).toBeVisible();
}

async function activatePanel(page, title) {
  const compact = page.getByRole("navigation", { name: "知识阅读栏目" });
  if (await compact.isVisible()) {
    const link = compact.getByRole("link", { name: title, exact: true });
    await link.click();
    await expect(link).toHaveAttribute("aria-current", "location");
  } else {
    const tab = page.getByRole("tab", { name: title, exact: true });
    await tab.click();
    await expect(tab).toHaveAttribute("aria-selected", "true");
  }
  const article = page.getByRole("article", { name: title, exact: true });
  await expect(article).toBeVisible();
  return article;
}

async function screenshot(page, label, width, checkWidth) {
  await page.evaluate(async () => {
    await document.fonts.ready;
    window.scrollTo({ top: 0, behavior: "instant" });
  });
  const overflow = await page.evaluate(() => Math.max(0, document.documentElement.scrollWidth - innerWidth));
  const name = `${baseline ? "before" : "after"}-${label}-${width}.png`;
  if (checkWidth) assert.equal(overflow, 0, `${name} 页面横向溢出 ${overflow}px`);
  await page.screenshot({ path: join(output, name), fullPage: true, animations: "disabled" });
  evidence.screenshots.push({ name, width, overflow });
}

async function mediaRead(context, page, sample, detail) {
  const illustration = detail.researchIllustration;
  if (!illustration) return;
  const image = page.getByRole("img", { name: illustration.alt, exact: true });
  await expect(image).toBeVisible();
  await expect.poll(() => image.evaluate((element) => element.naturalWidth)).toBeGreaterThan(0);
  const imagePath = `${exactPath(sample)}/illustrations/${encodeURIComponent(illustration.assetId)}`;
  const original = page.getByRole("link", { name: "打开原图" }).filter({ visible: true }).first();
  await expect(original).toBeVisible();
  assert.equal(new URL(await original.getAttribute("href"), preview).pathname, imagePath);
  const originals = await Promise.all([daily, preview].map((origin) => context.request.get(origin + imagePath)));
  for (const originalResponse of originals) {
    assert.equal(originalResponse.status(), 200);
    assert.match(originalResponse.headers()["content-type"], /^image\/png\b/);
  }
  const digests = await Promise.all(originals.map(async (response) => createHash("sha256").update(await response.body()).digest("hex")));
  assert.equal(digests[0], digests[1]);
  evidence.checks.originalMedia ??= [];
  evidence.checks.originalMedia.push({ id: sample.id, asset: illustration.assetId, sha256: digests[1] });
}

try {
  const { page, context } = await authenticated("reader");
  page.on("pageerror", (error) => evidence.errors.push(error.message));
  for (const sample of cases) {
    const response = await context.request.get(daily + exactPath(sample) + "?purpose=EXPLORATION&representation=RESOLVED");
    assert.equal(response.status(), 200, sample.id);
    const detail = await response.json();
    assert.equal(detail.type, sample.type, sample.id);
    assert.deepEqual(detail.reference, { knowledgeId: sample.id, version: sample.version ?? 1, sequence: release });
    assert(Object.keys(detail.sections).length > 0, sample.id);
    const label = sample === additionalUx ? "ux-history" : sample.type.toLowerCase();
    for (const viewport of viewports) {
      await page.setViewportSize(viewport);
      await open(page, (baseline ? daily : preview) + cardPath(sample), detail.title);
      if (baseline) {
        await screenshot(page, label, viewport.width, false);
        continue;
      }
      const reader = page.locator(".v2-knowledge-reader");
      await expect(reader).toBeVisible();
      const business = reader.getByRole("article", { name: sample.panel, exact: true });
      await expect(business).toBeVisible();
      for (const section of detail.sections[visibleFields[sample.type]].split(/\s*→\s*/)) {
        if (section.trim()) await expect(business).toContainText(section);
      }
      await expect(reader).not.toContainText(/"(?:actorTrigger|startEnd|counterexample|invariants)"\s*:/);
      await screenshot(page, label, viewport.width, true);
      if (sample.type === "FLOW") {
        assert(detail.flow?.presentation, sample.id);
        const steps = page.getByRole("list", { name: "业务流程步骤" });
        await expect(steps).toBeVisible();
        await expect(steps.getByRole("button", { pressed: false }).first()).toBeVisible();
        await steps.getByRole("button", { pressed: false }).first().click();
        await expect(page).toHaveURL(/(?:\?|&)step=1(?:&|$)/);
        await expect(page.getByRole("region", { name: "当前步骤详情" })).toBeVisible();
        evidence.checks.structuredFlow = true;
      }
      if (sample.type === "UX_PATTERN") {
        assert(detail.designExample, sample.id);
        await activatePanel(page, "页面设计");
        await expect(reader.getByRole("heading", { name: "页面结构预览" })).toBeVisible();
        await screenshot(page, `${label}-design`, viewport.width, true);
        evidence.checks.structuredUx ??= [];
        if (viewport.width === 1440) evidence.checks.structuredUx.push(sample.id);
      }
      if (viewport.width !== 1440) continue;
      await mediaRead(context, page, sample, detail);
      const article = await activatePanel(page, developerTitle);
      await expect(article.getByRole("heading", { name: "版本历史", exact: true })).toBeVisible();
      if (detail.claims.length > 0) await expect(article.getByRole("heading", { name: "关键陈述与来源", exact: true })).toBeVisible();
      await article.getByText("查看当前可读原始字段", { exact: true }).click();
      const raw = article.locator("pre");
      await expect(raw).toBeVisible();
      assert.deepEqual(JSON.parse(await raw.innerText()), detail.sections, sample.id);
      if (sample === additionalUx) {
        const historical = detail.versions.find(({ version }) => version !== detail.reference.version);
        assert(historical, sample.id);
        const href = cardPath({ id: sample.id, version: historical.version }, historical.sequence);
        const versionLink = article.locator("a[href=" + JSON.stringify(href) + "]");
        await expect(versionLink).toBeVisible();
        await versionLink.click();
        await expect(page).toHaveURL(preview + href);
        await expect(page.locator(".v2-knowledge-reader").getByRole("heading", { level: 1 })).toBeVisible();
        evidence.checks.history = { id: sample.id, release: historical.sequence, version: historical.version };
      }
    }
    evidence.cases.push({ id: sample.id, title: detail.title, type: sample.type, version: sample.version ?? 1,
      fields: Object.keys(detail.sections), panel: sample.panel });
    console.log(`${sample.type} ${sample.id} ${baseline ? "基线截图" : "通过"}`);
  }
  if (!baseline) {
    const sample = samples.find(({ type }) => type === "UX_PATTERN");
    await open(page, preview + cardPath(sample), evidence.cases.find(({ id }) => id === sample.id).title);
    await expect(page.getByRole("link", { name: "起草修订" })).toHaveCount(0);
    const owner = await authenticated("owner");
    await open(owner.page, preview + cardPath(sample), evidence.cases.find(({ id }) => id === sample.id).title);
    await expect(owner.page.getByRole("link", { name: "起草修订" })).toBeVisible();
    evidence.checks.authorRevision = true;
    const anonymous = await browser.newContext();
    evidence.checks.anonymous = (await anonymous.request.get(preview + exactPath(sample))).status();
    evidence.checks.unknownVersion = (await context.request.get(preview + exactPath({ ...sample, version: 999 }))).status();
    evidence.checks.readerDraft = (await context.request.get(preview + "/api/v2/web/governance/drafts")).status();
    assert.equal(evidence.checks.anonymous, 401);
    assert.equal(evidence.checks.unknownVersion, 404);
    assert.equal(evidence.checks.readerDraft, 403);
    assert(evidence.checks.originalMedia?.length > 0, "样本应包含真实发行插图");
  }
  assert.deepEqual(evidence.errors, []);
} finally {
  await browser.close();
  await writeFile(join(output, `${baseline ? "baseline" : "knowledge-types"}-report.json`), JSON.stringify(evidence, null, 2) + "\n");
}
