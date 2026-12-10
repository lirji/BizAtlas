import assert from "node:assert/strict";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { chromium, expect } from "@playwright/test";

const daily = "http://127.0.0.1:15173";
const preview = process.env.BIZATLAS_UI_PREVIEW ?? "http://127.0.0.1:15185";
const output = process.env.BIZATLAS_UI_EVIDENCE;
const accountsPath = process.env.BIZATLAS_UI_TEST_ACCOUNTS;
assert.match(preview, /^http:\/\/127\.0\.0\.1:\d{4,5}$/);
assert.notEqual(preview, daily);
assert(output && accountsPath, "设置浏览器证据目录和已批准的本机测试身份文件");
const accounts = JSON.parse(await readFile(accountsPath, "utf8"));
const signIn = "/oauth2/authorization/bizatlas-v2-web";
const identity = new URL((await fetch(daily + signIn, { redirect: "manual" })).headers.get("location")).origin;
assert.match(identity, /^http:\/\/127\.0\.0\.1:\d{4,5}$/);
const refund = "/knowledge/ux.aftersale.split-refund-desk/1?release=81";
const exact = "/api/v2/web/reading/releases/81/knowledge/ux.aftersale.split-refund-desk/1";
const evidence = { screenshots: [], checks: {}, errors: [] };
await mkdir(output, { recursive: true });
const browser = await chromium.launch({ executablePath: process.env.BIZATLAS_CHROMIUM_PATH });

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

async function open(page, url, heading) {
  await page.goto(url, { waitUntil: "domcontentloaded" });
  await expect(page.getByRole("heading", { name: heading, exact: true })).toBeVisible();
}

async function shot(page, asset, width, checkWidth = true) {
  await page.evaluate(async () => {
    await document.fonts.ready;
    window.scrollTo({ top: 0, behavior: "instant" });
  });
  const overflow = await page.evaluate(() => Math.max(0, document.documentElement.scrollWidth - innerWidth));
  if (overflow && checkWidth) {
    const overflowing = await page.locator("main *").evaluateAll((elements) => elements.flatMap((element) => {
      const { right, width } = element.getBoundingClientRect();
      return width && right > innerWidth + 1 ? [{ tag: element.tagName, className: String(element.className), right }] : [];
    }).slice(0, 12));
    evidence.errors.push({ asset, width, overflowing });
  }
  if (checkWidth) assert.equal(overflow, 0, asset + " 页面横向溢出");
  const name = `${asset}-${width}.png`;
  await page.screenshot({ path: join(output, name), fullPage: true, animations: "disabled" });
  evidence.screenshots.push({ name, width, overflow });
}

try {
  const { page, context } = await authenticated("reader");
  page.on("pageerror", (error) => evidence.errors.push(error.message));
  const source = await context.request.get(preview + exact);
  assert.equal(source.status(), 200);
  const entry = await source.json();
  assert.equal(entry.reference.sequence, 81);
  const directory = await (await context.request.get(preview + "/api/v2/web/reading/maps/atlas")).json();
  assert(directory.topics.length > 0);
  evidence.checks.release = entry.reference.sequence;
  evidence.checks.topics = directory.topics.length;
  evidence.checks.readerDraft = (await context.request.get(preview + "/api/v2/web/governance/drafts")).status();
  assert.equal(evidence.checks.readerDraft, 403);
  for (const width of [1440, 1920, 390]) {
    await page.setViewportSize({ width, height: width === 390 ? 844 : 1000 });
    await open(page, daily + "/", "从业务理解到系统设计");
    await expect(page.getByRole("heading", { name: "业务专题", exact: true })).toBeVisible();
    await shot(page, "before-home", width, false);
    await open(page, daily + refund, entry.title);
    await shot(page, "before-refund", width, false);

    await open(page, preview + "/", "从业务理解到系统设计");
    await expect(page.getByText(`探索发行 R${directory.sequence} · ${directory.topics.length} 个专题`)).toBeVisible();
    await expect(page.getByRole("link", { name: entry.title, exact: true })).toBeVisible();
    await expect(page.getByRole("heading", { name: "行业解决方案" })).toBeVisible();
    await shot(page, "after-home", width);

    await open(page, preview + refund, entry.title);
    await expect(page.getByRole("heading", { name: "知识概览" })).toBeVisible();
    await expect(page.getByRole("button", { name: "复制链接" })).toBeVisible();
    await expect(page.getByRole("link", { name: "起草修订" })).toHaveCount(0);
    await expect(page.getByText(entry.sections.task, { exact: true }).last()).toBeVisible();
    await shot(page, "after-refund", width);
    if (width === 1920) continue;
    for (const [id, title, condition] of [
      ["design", "页面设计", "页面结构预览"],
      ["workflow", "状态与流程", "状态与恢复方式"],
      ["access", "权限与导航", "菜单路径"],
      ["development", "开发视图", "关键陈述与来源"],
    ]) {
      await open(page, preview + refund + "&tab=" + id, entry.title);
      await expect(page.getByRole("article", { name: title })).toBeVisible();
      await expect(page.getByRole("heading", { name: condition })).toBeVisible();
      if (id === "design") {
        await page.getByRole("navigation", { name: "原型操作流程" }).getByRole("button", { name: "核对可退范围" }).click();
        await page.getByRole("button", { name: "核对可退范围" }).last().click();
        await expect(page.getByRole("status").getByText("展示可用额度及预留", { exact: false })).toBeVisible();
      }
      if (id === "workflow") {
        await expect(page.getByRole("region", { name: "状态与恢复方式", exact: true }).getByRole("table")).toBeVisible();
        await expect(page.getByRole("cell", { name: "沿原渠道回查" })).toBeVisible();
      }
      if (id === "development") {
        await expect(page.getByRole("heading", { name: "版本历史" })).toBeVisible();
        await page.getByText("查看当前可读原始字段").click();
        await expect(page.locator("pre")).toContainText(entry.sections.permissions);
      }
      await shot(page, "after-" + id, width);
      if (id === "design" && width === 1440) {
        await page.getByRole("tab", { name: "查询方式" }).click();
        await expect(page.getByRole("cell", { name: "下拉选择", exact: true })).toBeVisible();
      }
    }
  }
  await page.setViewportSize({ width: 390, height: 844 });
  await open(page, preview + refund, entry.title);
  await expect(page.locator("main")).not.toContainText('"task"');
  const compactTabs = page.getByRole("navigation", { name: "知识阅读栏目" });
  await expect(compactTabs.getByRole("link")).toHaveCount(5);
  await compactTabs.getByRole("link", { name: "权限与导航" }).click();
  await expect(page).toHaveURL(/tab=access/);
  await expect(compactTabs.getByRole("link", { name: "权限与导航" })).toHaveAttribute("aria-current", "location");
  await expect(page.getByRole("heading", { name: "菜单路径" })).toBeVisible();
  evidence.checks.mobileTabs = true;
  await open(page, preview + "/", "从业务理解到系统设计");
  await page.getByRole("button", { name: "导航", exact: true }).click();
  await expect(page.getByRole("navigation", { name: "主导航" })).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("button", { name: "导航", exact: true })).toBeFocused();

  const filter = page.getByRole("textbox", { name: "搜索业务专题" });
  await filter.fill("无匹配专题检验");
  await expect(page.getByText("没有匹配的业务专题。")).toBeVisible();
  await page.getByRole("button", { name: "清除筛选" }).click();
  await page.getByRole("button", { name: "企业经营与供应链" }).click();
  await expect(page).toHaveURL(/topicGroup=enterprise/);
  await page.reload();
  await expect(page.getByRole("button", { name: "企业经营与供应链" })).toHaveAttribute("aria-pressed", "true");
  await page.getByRole("textbox", { name: "搜索业务知识" }).fill("退款");
  await page.getByRole("textbox", { name: "搜索业务知识" }).press("Enter");
  await expect(page).toHaveURL(/\/search\?q=.*release=81/);
  await expect(page.locator(".v2-knowledge-reader")).toHaveCount(0);
  evidence.checks.homeKeyboardAndFilter = true;

  await page.setViewportSize({ width: 1440, height: 1000 });
  await open(page, preview + refund, entry.title);
  const selectedTab = page.getByRole("tab", { name: "业务说明" });
  await selectedTab.focus();
  await page.keyboard.press("ArrowRight");
  await page.keyboard.press("Enter");
  await expect(page).toHaveURL(/tab=design/);
  await page.reload();
  await expect(page.getByRole("tab", { name: "页面设计" })).toHaveAttribute("aria-selected", "true");
  evidence.checks.tabsAndDeepLink = true;

  const peer = entry.relations[0];
  assert(peer);
  const relation = page.getByRole("complementary", { name: "关键业务信息" }).getByRole("link", { name: peer.title });
  await expect(relation).toHaveAttribute("href", `/knowledge/${peer.id}/${peer.version}?release=81`);
  await relation.click();
  await expect(page.getByRole("heading", { name: peer.title, exact: true })).toBeVisible();
  await expect(page.getByText(`R81 · v${peer.version}`, { exact: true })).toBeVisible();
  evidence.checks.relatedExact = true;

  const owner = await authenticated("owner");
  await open(owner.page, preview + refund, entry.title);
  await expect(owner.page.getByRole("link", { name: "起草修订" })).toBeVisible();
  evidence.checks.authorRevision = true;
  const anonymous = await browser.newContext();
  evidence.checks.anonymous = (await anonymous.request.get(preview + exact)).status();
  evidence.checks.unknownVersion = (await context.request.get(preview + exact.replace(/1$/, "999"))).status();
  evidence.checks.previewWriteDenied = (await anonymous.request.post(preview + "/api/v2/web/session", { data: {} })).status();
  assert.equal(evidence.checks.anonymous, 401);
  assert.equal(evidence.checks.unknownVersion, 404);
  assert.equal(evidence.checks.previewWriteDenied, 405);
  assert.deepEqual(evidence.errors, []);
  console.log(JSON.stringify(evidence.checks));
} finally {
  await browser.close();
  await writeFile(join(output, "report.json"), JSON.stringify(evidence, null, 2));
}
