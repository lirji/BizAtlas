import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { chromium, expect } from "@playwright/test";

const { origin, credentials, outDir } = JSON.parse(readFileSync(0, "utf-8"));
const endpoint = new URL(origin);
const teamKey = "isolated-team";
const teamName = "隔离团队";
const workspace = new URLSearchParams({ workspace: teamKey }).toString();
const governance = "/api/v2/web/governance";
const teamRoles = `/api/v2/web/account/teams/${teamKey}/roles`;
const roles = ["manager", "owner", "author", "reviewer", "publisher", "reader", "other"];
const narrow = new Set(["manager", "owner", "reviewer"]);
const checks = [];
const pages = new Map();
let unexpectedRequest = false;

// 只对一次性本地团队进行写入。凭据经标准输入交给浏览器，日志及回执只记录操作结果。
assert.equal(endpoint.origin, origin);
assert.equal(endpoint.protocol, "http:");
assert.equal(endpoint.hostname, "127.0.0.1");
assert(endpoint.port && endpoint.port !== "15173");
for (const role of roles) {
  assert.equal(credentials[role]?.username, `fixture-${role}`);
  assert(credentials[role]?.password);
}

function mark(name, status) {
  checks.push({ name, status });
  console.log("PASS", name, status);
}

function nextResponse(page, path, method = "GET") {
  const pending = page.waitForResponse((response) => {
    const url = new URL(response.url());
    return url.origin === origin && url.pathname === path && response.request().method() === method;
  });
  // 先等控件操作时也要保留网络失败，以便输出当时的页面证据。
  void pending.catch(() => undefined);
  return pending;
}

async function checkedResponse(pending, status, label) {
  const response = await pending;
  expect(response.status(), label).toBe(status);
  mark(label, status);
  return response;
}

const browser = await chromium.launch({ headless: true, executablePath: process.env.BIZATLAS_CHROMIUM_PATH });
try {
  async function enter(role) {
    const width = narrow.has(role) ? 390 : 1280;
    const context = await browser.newContext({ viewport: { width, height: 900 } });
    const page = await context.newPage();
    pages.set(role, page);
    page.setDefaultTimeout(15_000);
    page.on("request", (request) => {
      const url = new URL(request.url());
      unexpectedRequest ||= url.pathname.startsWith("/api/v1/") || Boolean(request.headers().authorization);
    });
    await page.goto(origin + "/account");
    await page.getByRole("link", { name: "登录 V2" }).click();
    await page.waitForURL(/\/protocol\/openid-connect\/auth/);
    const issuer = new URL(page.url());
    assert.equal(issuer.protocol, "http:");
    assert.equal(issuer.hostname, "127.0.0.1");
    assert(issuer.pathname.startsWith("/realms/bizatlas-v2-acceptance-"));
    await page.locator("#username").fill(credentials[role].username);
    await page.locator("#password").fill(credentials[role].password);
    await page.locator("#kc-login").click();
    await page.waitForURL(origin + "/account");
    await expect(page.getByText(credentials[role].username, { exact: true })).toBeVisible();
    await expect(teamCard(page)).toBeVisible();
    return page;
  }

  function teamCard(page) {
    return page.getByRole("listitem").filter({ has: page.getByText(teamName, { exact: true }) });
  }

  async function select(page, label, option) {
    const field = page.getByLabel(label, { exact: true });
    // 窄屏表单下方的弹层可能超出视窗，先把控件滚动到可操作位置。
    await field.evaluate((element) => element.scrollIntoView({ block: "center" }));
    await field.click();
    const controls = await field.getAttribute("aria-controls");
    assert(controls);
    const popup = page.locator(".ant-select-dropdown").filter({ has: page.locator(`[id="${controls}"]`) });
    const active = popup.locator(".ant-select-item-option-active").getByText(option, { exact: true });
    if (await field.isEditable()) {
      await field.fill(option);
    } else {
      // 非搜索下拉用方向键定位。窄屏虚拟列表中的选项可能超出指针可点击区域。
      for (let step = 0; step < 25 && !(await active.count()); step++) {
        await field.press("ArrowDown");
      }
    }
    await expect(active).toBeVisible();
    await field.press("Enter");
    await expect(field).toHaveAttribute("aria-expanded", "false");
  }

  async function prepareDraft(page, title, label) {
    await page.goto(`${origin}/manage/new?${workspace}`);
    await page.getByLabel("知识名称").fill(title);
    await select(page, "知识类型", "功能");
    await select(page, "业务专题", "演练专题");
    await select(page, "所属领域", "业务领域甲");
    await page.getByLabel("摘要", { exact: true }).fill("浏览器工程验收专用摘要");
    await page.getByLabel("适用范围", { exact: true }).fill("仅隔离团队的构拟任务");
    await page.getByLabel("操作前准备").fill("登记构拟复核项");
    await page.getByLabel("系统处理").fill("逐条读取构拟交付回执");
    await page.getByLabel("操作结果").fill("记录精确版本与验收范围");
    const save = page.waitForResponse((response) =>
      response.request().method() === "PUT" &&
      /^\/api\/v2\/web\/governance\/drafts\/[^/]+$/.test(new URL(response.url()).pathname));
    await page.getByRole("button", { name: "保存草稿" }).click();
    const saved = await (await checkedResponse(save, 200, label)).json();
    await expect(page.getByText("已保存修订 1", { exact: true })).toBeVisible();
    return saved;
  }

  async function openReview(page, reviewId, status, label) {
    const next = nextResponse(page, `${governance}/reviews/${reviewId}`);
    await page.goto(`${origin}/manage/review/${reviewId}?${workspace}`);
    return checkedResponse(next, status, label);
  }

  const manager = await enter("manager");
  await teamCard(manager).getByRole("button", { name: "管理角色" }).click();
  const teamPanel = manager.getByRole("region", { name: "隔离团队团队角色" });
  const assignments = [
    ["author", "编辑", "*"], ["owner", "编辑", "*"], ["owner", "内容负责人", "alpha"],
    ["reviewer", "审核员", "alpha"], ["publisher", "发行员", "alpha"],
    ["reader", "读者", "*"], ["other", "审核员", "beta"],
  ];
  for (const [role, label, domain] of assignments) {
    await teamPanel.getByLabel("待授权团队账号").fill(credentials[role].username);
    await select(manager, "团队角色", label);
    const domainField = teamPanel.getByLabel("授权领域编码");
    if (domain === "*") {
      await expect(domainField).toBeDisabled();
      await expect(domainField).toHaveValue("*");
    } else {
      await domainField.fill(domain);
    }
    const grant = nextResponse(manager, teamRoles, "PUT");
    await teamPanel.getByRole("button", { name: "授予团队角色" }).click();
    const receipt = await (await checkedResponse(grant, 200, `管理员授予 ${role} ${label} ${domain}`)).json();
    expect(receipt).toMatchObject({ login: credentials[role].username, domain, granted: true });
    await expect(teamPanel.getByRole("status")).toContainText(
      receipt.changed ? "已授予" : "已处于目标状态",
    );
  }

  const owner = await enter("owner");
  const catalog = nextResponse(owner, `${governance}/content-tasks/catalog`);
  const taskList = nextResponse(owner, `${governance}/content-tasks`);
  await teamCard(owner).getByRole("link", { name: "打开工作台" }).click();
  await expect(owner.getByRole("heading", { name: "知识生产工作台" })).toBeVisible();
  const classification = await (await checkedResponse(catalog, 200, "分域负责人读取团队工作台目录")).json();
  await checkedResponse(taskList, 200, "分域负责人读取本人任务列表");
  expect(classification).toMatchObject({
    workspace: teamKey, allDomains: false,
    topics: [{ key: "fixture", domains: [{ code: "alpha", title: "业务领域甲" }] }],
  });
  const title = "隔离团队浏览器交付";
  await select(owner, "批次专题", "演练专题");
  await select(owner, "批次领域", "业务领域甲");
  await owner.getByLabel("任务标题 1", { exact: true }).fill(title);
  await owner.getByLabel("任务标题 2", { exact: true }).fill("隔离团队配套验收");
  await select(owner, "知识类型 1", "功能");
  await select(owner, "知识类型 2", "功能");
  const batch = nextResponse(owner, `${governance}/content-tasks/batches`, "POST");
  await owner.getByRole("button", { name: "登记批次" }).click();
  const tasks = await (await checkedResponse(batch, 200, "分域负责人登记团队批次")).json();
  const task = tasks.find((item) => item.title === title);
  assert.equal(task?.target?.domain, "alpha");
  const baseTask = `${governance}/content-tasks/${task.id}`;
  const taskUrl = `${origin}/workbench?${workspace}&task=${task.id}`;
  await owner.goto(taskUrl);
  const start = nextResponse(owner, baseTask + "/start", "POST");
  await owner.getByRole("button", { name: "开始处理" }).click();
  await checkedResponse(start, 200, "负责人开始团队任务");

  const author = await enter("author");
  const foreignDraft = await prepareDraft(author, "只有编辑权限的草稿", "编辑保存自己的团队草稿");
  await author.getByRole("tab", { name: "阅读预览" }).click();
  const authorSubmit = nextResponse(author, `${governance}/drafts/${foreignDraft.id}/reviews`, "POST");
  await author.getByRole("button", { name: "提交审核" }).click();
  await checkedResponse(authorSubmit, 403, "只有编辑权限时禁止送审");

  const draft = await prepareDraft(owner, title, "负责人保存匹配任务的草稿");
  await owner.goto(taskUrl);
  await select(owner, "选择工作草稿", `${title} · 修订 1`);
  const attach = nextResponse(owner, baseTask + "/draft", "POST");
  await owner.getByRole("button", { name: "关联草稿修订" }).click();
  await checkedResponse(attach, 200, "负责人关联实际草稿修订");
  const draftLink = await owner.getByRole("link", { name: /打开已关联工作草稿/ }).getAttribute("href");
  expect(draftLink).toBe(`/manage/${draft.id}?${workspace}`);
  await owner.goto(new URL(draftLink, origin).href);
  await owner.getByRole("tab", { name: "阅读预览" }).click();
  const submit = nextResponse(owner, `${governance}/drafts/${draft.id}/reviews`, "POST");
  await owner.getByRole("button", { name: "提交审核" }).click();
  const { reviewId } = await (await checkedResponse(submit, 200, "负责人送审并冻结精确草稿修订")).json();
  await expect(owner.getByRole("heading", { name: "审核与发行", exact: true })).toBeVisible();
  await expect(owner.getByRole("button", { name: /^批\s*准$/ })).toHaveCount(0);
  const reviewPath = `${governance}/reviews/${reviewId}`;

  const other = await enter("other");
  await openReview(other, reviewId, 403, "乙域审核员不可读取甲域审核");
  const reader = await enter("reader");
  await openReview(reader, reviewId, 403, "普通读者不可打开待办审核深链");
  await reader.goto(origin + "/account");
  await expect(teamCard(reader)).toBeVisible();

  const reviewer = await enter("reviewer");
  await openReview(reviewer, reviewId, 200, "甲域审核员读取已冻结的审核");
  const forged = await reviewer.request.post(origin + reviewPath + "/decision?" + workspace, {
    data: { action: "APPROVE", reason: "工程用例核对同源令牌缺失" },
  });
  expect(forged.status()).toBe(403);
  mark("缺少同源 CSRF 的审核命令被拒", 403);
  await expect(reviewer.getByRole("button", { name: "探索发行", exact: true })).toHaveCount(0);
  await reviewer.getByLabel("操作原因", { exact: true }).fill("独立浏览器账号核对构拟任务和草稿");
  const approve = nextResponse(reviewer, reviewPath + "/decision", "POST");
  await reviewer.getByRole("button", { name: /^批\s*准$/ }).click();
  await checkedResponse(approve, 200, "独立审核员批准冻结的修订");
  await expect(reviewer.getByText("已通过，待发行", { exact: true })).toBeVisible();

  const publisher = await enter("publisher");
  await openReview(publisher, reviewId, 200, "发行员回读独立审批");
  await expect(publisher.getByRole("button", { name: /^批\s*准$/ })).toHaveCount(0);
  await select(publisher, "发行至团队模块", "团队交付模块");
  await publisher.getByLabel("操作原因", { exact: true }).fill("将构拟审核修订登记到指定团队模块");
  await publisher.getByRole("button", { name: "探索发行", exact: true }).click();
  const issue = nextResponse(publisher, reviewPath + "/release", "POST");
  await publisher.getByRole("button", { name: "确认发行", exact: true }).click();
  const issued = await (await checkedResponse(issue, 200, "发行员发布到指定团队模块")).json();
  await expect(publisher.getByText("已探索发行", { exact: true })).toBeVisible();
  const exact = await (await publisher.request.get(origin + reviewPath + "?" + workspace)).json();
  expect(exact).toMatchObject({
    revision: draft.revision, publishedModule: "module.fixture.alpha", published: { sequence: issued.sequence, version: 1 },
  });

  await owner.goto(taskUrl);
  await owner.getByLabel("探索发行序号").fill(String(exact.published.sequence));
  await owner.getByLabel("模块标识").fill(exact.publishedModule);
  await owner.getByLabel("知识标识").fill(exact.published.knowledgeId);
  await owner.getByLabel("知识版本").fill(String(exact.published.version + 1));
  const wrongVersion = nextResponse(owner, baseTask + "/complete", "POST");
  await owner.getByRole("button", { name: "核验并登记交付" }).click();
  await checkedResponse(wrongVersion, 404, "团队交付拒绝未发行的知识版本");
  await owner.getByLabel("知识版本").fill(String(exact.published.version));
  const complete = nextResponse(owner, baseTask + "/complete", "POST");
  await owner.getByRole("button", { name: "核验并登记交付" }).click();
  await checkedResponse(complete, 200, "负责人登记所关联草稿的精确团队发行");
  await expect(owner.getByText(/团队交付 R.*module\.fixture\.alpha/)).toBeVisible();

  const revoke = teamPanel.getByRole("button", { name: /撤销 fixture-reader 的读者角色/ });
  await revoke.click();
  const revokeReceipt = nextResponse(manager, teamRoles, "PUT");
  await manager.getByRole("button", { name: /^撤\s*销$/ }).click();
  const revoked = await (await checkedResponse(revokeReceipt, 200, "管理员撤销既有浏览器会话中的读者角色")).json();
  expect(revoked.granted).toBe(false);
  await reader.reload();
  await expect(teamCard(reader)).toHaveCount(0);
  await expect(reader.getByText(credentials.reader.username, { exact: true })).toBeVisible();

  await publisher.getByLabel("操作原因", { exact: true }).fill("工程验收撤回团队交付");
  await publisher.getByRole("button", { name: /^撤\s*回$/ }).click();
  const withdrawal = nextResponse(publisher, reviewPath + "/withdraw", "POST");
  await publisher.getByRole("button", { name: "确认撤回", exact: true }).click();
  await checkedResponse(withdrawal, 200, "发行员撤回同一精确团队发行");
  await expect(publisher.getByText("已撤回", { exact: true })).toBeVisible();
  await owner.reload();
  await expect(owner.getByText("交付记录已保存，精确知识当前不可用。", { exact: true })).toBeVisible();

  for (const [role, page] of [["manager", manager], ["owner", owner], ["reviewer", reviewer]]) {
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), role).toBe(true);
  }
  expect(unexpectedRequest, "同源浏览器访问不应出现 V1 API 或暴露访问令牌").toBe(false);
  writeFileSync(join(outDir, "team-governance-browser.json"), JSON.stringify({
    team: teamKey, syntheticFixture: true, actors: roles, narrow: [...narrow], checks, reviewId,
    taskId: task.id, release: exact.published.sequence,
  }, null, 2) + "\n", { flag: "wx" });
} catch (failure) {
  const state = await Promise.all([...pages].map(async ([role, page]) => ({
    role, path: new URL(page.url()).pathname,
    headings: await page.getByRole("heading").allTextContents(),
    alerts: await page.getByRole("alert").allTextContents(),
  })));
  writeFileSync(join(outDir, "team-governance-browser-failure.json"), JSON.stringify({
    team: teamKey, syntheticFixture: true, checks, state,
  }, null, 2) + "\n", { flag: "wx" });
  throw failure;
} finally {
  await browser.close();
}
