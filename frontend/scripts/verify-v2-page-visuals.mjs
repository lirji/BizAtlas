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
      await page.waitForLoadState("networkidle");
      if (key === "search") await expect(page.locator('main a[href^="/knowledge/"]').first()).toBeVisible();
      if (key === "system") await expect(page.getByRole("heading", { name: "商家管理" }).first()).toBeVisible();
      if (key === "flow") await expect(page.getByRole("heading", { name: /流程目录|流程链路|业务流程/ }).first()).toBeVisible();
      if (key === "design") await expect(page.getByRole("heading", { name: "页面设计", exact: true })).toBeVisible();
      if (key === "terms") await expect(page.getByRole("textbox", { name: "搜索术语" })).toBeVisible();
      if (key === "production") await expect(page.getByRole("heading", { name: "我的任务", exact: true })).toBeVisible();
      if (!baseline && key === "production" && width === 390) {
        const table = page.locator(".workspace-task-table");
        if (await table.count()) {
          const fits = await table.evaluate((element) => element.scrollWidth <= element.parentElement.clientWidth);
          assert(fits, "窄屏任务操作列应完整显示");
        }
      }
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
  if (!baseline && suite === "workspaces" && !report.errors.length) {
    await page.setViewportSize({ width: 1440, height: 1000 });
    async function captureDetail(filename) {
      await page.evaluate(() => window.scrollTo({ top: 0, behavior: "instant" }));
      const overflow = await page.evaluate(() => Math.max(0, document.documentElement.scrollWidth - innerWidth));
      assert.equal(overflow, 0, filename);
      await page.screenshot({ path: join(output, filename), fullPage: true, animations: "disabled" });
      report.screenshots.push({ path: new URL(page.url()).pathname, filename, width: page.viewportSize().width, overflow });
    }
    const account = await context.request.get(preview + "/api/v2/web/account/workspaces");
    assert.equal(account.status(), 200);
    const profile = await account.json();
    assert(profile.spaces.some(({ key, role }) => key === "reference" && role === "ADMIN"));
    report.checks.authorizedSpaces = profile.spaces.length;
    const planningPath = "/api/v2/web/planning/projects?workspace=reference";
    const planning = await context.request.get(preview + planningPath);
    assert.equal(planning.status(), 200);
    const projects = await planning.json();
    report.checks.availableProjects = projects.length;
    if (projects.length > 0) {
      const project = projects[0];
      const target = new URLSearchParams({ workspace: "reference", project: project.key,
        revision: String(project.latestRevision), release: String(project.release) });
      await page.goto(preview + "/plan?" + target.toString());
      await expect(page.getByText(project.title, { exact: true }).first()).toBeVisible();
      await expect(page).toHaveURL(/revision=[1-9][0-9]*/);
      await expect(page.getByRole("navigation", { name: "主导航" }).getByRole("link", { name: "业务地图" }))
        .toHaveAttribute("href", "/map/atlas");
      report.checks.projectExactRevision = true;
      report.checks.planningReleaseIsolation = true;
      await captureDetail("after-plan-revision-1440.png");
    }
    const assistant = await context.request.get(preview + "/api/v2/web/assistant/reference/sessions");
    assert.equal(assistant.status(), 200);
    const sessions = await assistant.json();
    report.checks.availableSessions = sessions.length;
    if (sessions.length > 0) {
      let selected = sessions[0];
      let answered;
      for (const item of sessions.slice(0, 8)) {
        const details = await context.request.get(preview + "/api/v2/web/assistant/reference/sessions/" + encodeURIComponent(item.id));
        if (!details.ok()) continue;
        const history = await details.json();
        answered = history.turns.find(({ answer }) => Boolean(answer));
        if (answered) { selected = item; break; }
      }
      await page.goto(preview + "/assistant?" + new URLSearchParams({ session: selected.id }));
      const transcript = page.getByRole("region", { name: "当前会话" });
      await expect(transcript.getByRole("heading", { name: selected.label, level: 2, exact: true })).toBeVisible();
      if (answered) await expect(transcript.getByText(answered.question, { exact: true }).first()).toBeVisible();
      report.checks.savedAssistantSession = true;
      report.checks.savedAssistantAnswer = Boolean(answered);
      const selectFits = () => page.locator(".v2-assistant-switcher .ant-select").evaluate((element) => {
        const sidebar = element.closest(".v2-assistant-sidebar");
        return element.getBoundingClientRect().right <= sidebar.getBoundingClientRect().right;
      });
      assert(await selectFits(), "桌面会话选择器应在侧栏内");
      await captureDetail("after-assistant-session-1440.png");
      await page.setViewportSize({ width: 390, height: 844 });
      assert(await selectFits(), "窄屏会话选择器应在侧栏内");
      await captureDetail("after-assistant-session-390.png");
      report.checks.assistantColumns = true;
    }
    await page.goto(preview + "/manage");
    await expect(page.getByRole("button", { name: "退出 V2 会话" })).toBeVisible();
    const createDraft = page.getByRole("link", { name: "新建草稿" });
    await expect(createDraft).toBeVisible();
    await createDraft.click();
    const title = page.getByRole("textbox", { name: "知识名称" });
    await title.fill("仅在浏览器验证未保存保护");
    const confirmNavigation = page.waitForEvent("dialog").then(async (dialog) => {
      assert.equal(dialog.type(), "beforeunload");
      await dialog.dismiss();
    });
    await Promise.all([confirmNavigation, page.getByRole("link", { name: "BizAtlas V2 首页" }).click({ noWaitAfter: true })]);
    await expect(title).toHaveValue("仅在浏览器验证未保存保护");
    report.checks.unsavedDraftNavigationProtected = true;
    const deniedWrite = await context.request.post(preview + "/api/v2/web/session", { data: {} });
    assert.equal(deniedWrite.status(), 405);
    report.checks.previewWriteDenied = true;
  }
  assert.deepEqual(report.errors, []);
  assert.equal(report.blockedWrites, 0);
} finally {
  await browser.close();
  await writeFile(join(output, baseline ? "baseline-report.json" : "report.json"), JSON.stringify(report, null, 2));
}
