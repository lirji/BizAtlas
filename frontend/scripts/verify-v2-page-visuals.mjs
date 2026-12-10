import assert from "node:assert/strict";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { chromium, expect as playwrightExpect } from "@playwright/test";

const expect = playwrightExpect.configure({ timeout: 14000 });
const daily = "http://127.0.0.1:15173";
const preview = process.env.BIZATLAS_UI_PREVIEW ?? "http://127.0.0.1:15185";
const localActors = process.env.BIZATLAS_UI_TEST_ACCOUNTS;
const output = process.env.BIZATLAS_UI_EVIDENCE;
const suite = process.argv.includes("--workspaces") ? "workspaces" : "discovery";
const baseline = process.argv.includes("--baseline");
assert(localActors && output);
assert.match(preview, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(preview, daily);
await mkdir(output, { recursive: true, mode: 0o700 });
const actors = JSON.parse(await readFile(localActors, "utf8"));
const signIn = "/oauth2/authorization/bizatlas-v2-web";
const identity = new URL((await fetch(daily + signIn, { redirect: "manual" })).headers.get("location")).origin;
assert.match(identity, /^http:\/\/127\.0\.0\.1:\d+$/);

const pages = suite === "discovery" ? [
  ["atlas", "/map/atlas?release=81", /业务地图/],
  ["tree", "/map/marketing?view=tree&release=81", /营销增长/],
  ["flow", "/map/marketing?view=flow&release=81", /营销增长/],
  ["system", "/map/ecommerce?module=module.ecommerce.merchant&release=81", /电商交易/],
  ["industry", "/map/atlas?view=solutions&release=81", /行业解决方案/],
  ["design", "/design?release=81", /产品设计/],
  ["search", "/search?q=退款&release=81", /搜索/],
  ["terms", "/terms?release=81", /术语/],
] : [
  ["plan", "/plan", /系统规划/],
  ["assistant", "/assistant", /业务助手/],
  ["manage", "/manage", /知识管理/],
  ["production", "/workbench", /知识生产/],
  ["imports", "/manage/imports", /批量导入/],
  ["account", "/account", /我的账号/],
];

const browser = await chromium.launch({ executablePath: process.env.BIZATLAS_CHROMIUM_PATH });
const report = { suite, baseline, screenshots: [], checks: {}, errors: [], blockedWrites: 0 };
try {
  const context = await browser.newContext();
  await context.route("**/*", (route) => {
    const request = route.request();
    const target = new URL(request.url());
    if (target.origin === identity) return route.continue();
    if (![daily, preview].includes(target.origin)) return route.abort();
    if (["GET", "HEAD"].includes(request.method())) return route.continue();
    report.blockedWrites += 1;
    return route.abort();
  });
  const page = await context.newPage();
  page.on("pageerror", (error) => report.errors.push(error.message));
  await page.goto(daily + signIn);
  await page.locator("#username").fill(actors.owner.username);
  await page.locator("#password").fill(actors.owner.password);
  await Promise.all([
    page.waitForURL((url) => url.origin === daily && !url.pathname.startsWith("/login/")),
    page.locator("#kc-login").click(),
  ]);

  for (const width of [1440, 390]) for (const [key, path, name] of pages) {
    try {
      await page.setViewportSize({ width, height: width === 390 ? 844 : 1000 });
      await page.goto((baseline ? daily : preview) + path, { waitUntil: "domcontentloaded" });
      await expect(page.getByRole("heading", { name, level: 1 }).first()).toBeVisible();
      if (key === "search") await expect(page.locator('main a[href^="/knowledge/"]').first()).toBeVisible();
      if (key === "system") await expect(page.getByRole("heading", { name: "商家管理" }).first()).toBeVisible();
      if (key === "flow") await expect(page.getByRole("heading", { name: /流程目录|流程链路|业务流程/ }).first()).toBeVisible();
      if (key === "design") await expect(page.getByRole("heading", { name: "页面设计", exact: true })).toBeVisible();
      if (key === "terms") await expect(page.getByRole("textbox", { name: "搜索术语" })).toBeVisible();
      if (!baseline) await expect(page.locator(".v2-ui-pilot")).toBeVisible();
      await page.evaluate(async () => {
        await document.fonts.ready;
        window.scrollTo({ top: 0, behavior: "instant" });
      });
      const overflow = await page.evaluate(() => Math.max(0, document.documentElement.scrollWidth - window.innerWidth));
      const filename = `${baseline ? "before" : "after"}-${key}-${width}.png`;
      await page.screenshot({ path: join(output, filename), fullPage: true, animations: "disabled" });
      report.screenshots.push({ path, filename, width, overflow });
      if (!baseline) assert.equal(overflow, 0, filename);
      console.log(key, width, overflow);
    } catch (error) {
      report.errors.push({ key, width, message: String(error).split("\n").slice(0, 12).join("\n") });
      console.log(key, width, "验证失败", String(error).split("\n")[0]);
    }
  }
  if (!baseline && suite === "discovery" && !report.errors.length) {
    await page.setViewportSize({ width: 1440, height: 1000 });
    await page.goto(preview + "/map/atlas?release=81");
    await page.getByRole("textbox", { name: "搜索业务专题" }).fill("营销增长");
    await expect(page.locator("main").getByRole("link", { name: /营销增长/ }).first()).toBeVisible();
    await page.locator("main").getByRole("link", { name: /营销增长/ }).first().click();
    await expect(page).toHaveURL(/\/map\/marketing\?release=81/);
    report.checks.topicFilterAndPinnedRelease = true;
    await page.goto(preview + "/map/marketing?view=tree&release=81");
    await page.getByRole("textbox", { name: "搜索能力节点" }).fill("优惠券");
    await expect(page).toHaveURL(/(?:\?|&)nq=/);
    await expect(page.getByRole("region", { name: "能力目录" })).toBeVisible();
    report.checks.treeFilter = true;
    await page.goto(preview + "/map/marketing?view=flow&release=81");
    const anotherFlow = page.locator('.flow-directory-item[aria-pressed="false"]').first();
    await anotherFlow.click();
    await expect(page).toHaveURL(/(?:\?|&)flow=[^&]+/);
    report.checks.flowSelection = true;
    await page.goto(preview + "/map/ecommerce?module=module.ecommerce.merchant&release=81");
    await page.getByRole("button", { name: /系统功能清单，\d+ 项/ }).click();
    await expect(page).toHaveURL(/area=product/);
    await expect(page).toHaveURL(/section=FUNCTION/);
    report.checks.systemAssetDrillDown = true;
    await page.goto(preview + "/design?release=81");
    const designItem = page.locator(".design-catalog-results").getByRole("button").first();
    await designItem.click();
    await expect(page.getByRole("complementary", { name: "页面字段与交互预览" })).toBeVisible();
    await page.getByRole("button", { name: "关闭页面预览" }).click();
    await expect(designItem).toBeFocused();
    report.checks.designPreviewFocus = true;
    await page.goto(preview + "/terms?release=81");
    await page.getByRole("textbox", { name: "搜索术语" }).fill("SKU");
    await page.getByRole("textbox", { name: "搜索术语" }).press("Enter");
    await expect(page).toHaveURL(/q=SKU/);
    const term = page.locator('main a[href^="/terms/"]').first();
    await expect(term).toBeVisible();
    await term.click();
    await expect(page).toHaveURL(/\/terms\/[^?]+\?[^#]*release=81/);
    report.checks.termsSearch = true;
    await page.goto(preview + "/search?release=81&q=退款");
    const result = page.locator('main a[href^="/knowledge/"]').first();
    await expect(result).toHaveAttribute("href", /\/knowledge\/[^/]+\/\d+\?[^#]*release=81/);
    await expect(page.locator("main mark").first()).toBeVisible();
    report.checks.searchExactAndHighlight = true;
  }
  assert.deepEqual(report.errors, []);
  assert.equal(report.blockedWrites, 0);
} finally {
  await browser.close();
  await writeFile(join(output, baseline ? "baseline-report.json" : "report.json"), JSON.stringify(report, null, 2));
}
