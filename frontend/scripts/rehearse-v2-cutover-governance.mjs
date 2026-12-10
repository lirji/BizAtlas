import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import { chromium, expect } from "@playwright/test";

const input = JSON.parse(readFileSync(0, "utf-8"));
const web = isolatedOrigin(input.web);
const identity = isolatedOrigin(input.identity);
const prefix = "/api/v2/web/governance";
const actorNames = ["author", "reviewer", "publisher"];
const action = input.action;
assert(web !== identity);
assert.match(input.candidateSha256, /^[a-f0-9]{64}$/);
assert(["publish", "withdraw"].includes(action));
assert(actorNames.every((role) => /^cutover-probe-[a-z0-9-]+$/.test(input.users[role].username)));
assert.equal(new Set(actorNames.map((role) => input.users[role].username)).size, actorNames.length);

function isolatedOrigin(value) {
  const url = new URL(value);
  assert.equal(url.origin, value);
  assert.equal(url.hostname, "127.0.0.1");
  assert.equal(url.protocol, "http:");
  assert(url.port && url.port !== "15173");
  return url.origin;
}

function responseFor(page, method, path) {
  const waiting = page.waitForResponse((response) => {
    const url = new URL(response.url());
    return url.origin === web && response.request().method() === method && path.test(url.pathname);
  });
  void waiting.catch(() => undefined);
  return waiting;
}

async function accepted(waiting) {
  const response = await waiting;
  expect(response.status()).toBe(200);
  return response.json();
}

async function select(page, label, option) {
  const field = page.getByLabel(label, { exact: true });
  await field.scrollIntoViewIfNeeded();
  await field.click();
  const controls = await field.getAttribute("aria-controls");
  assert(controls);
  const popup = page.locator(".ant-select-dropdown").filter({ has: page.locator(`[id="${controls}"]`) });
  const active = popup.locator(".ant-select-item-option-active").getByText(option, { exact: true });
  if (await field.isEditable()) {
    await field.fill(option);
  } else {
    for (let step = 0; step < 25 && !(await active.count()); step++) {
      await field.press("ArrowDown");
    }
  }
  await expect(active).toBeVisible();
  await field.press("Enter");
  await expect(field).toHaveAttribute("aria-expanded", "false");
}

const browser = await chromium.launch({ headless: true, executablePath: process.env.BIZATLAS_CHROMIUM_PATH });
const receipt = {
  action,
  project: input.project,
  candidateSha256: input.candidateSha256,
  phase: "started",
  startedAt: new Date().toISOString(),
};
try {
  assert.match(input.project, /^bizatlas-v2-cutover-[a-z0-9-]+$/);
  async function login(role) {
    const context = await browser.newContext({ viewport: { width: 1280, height: 900 } });
    // 样本凭据只提交给登记的隔离 Keycloak，页面与后台请求继续走验收同源入口。
    await context.route("**/*", (route) => {
      const url = new URL(route.request().url());
      if (![web, identity].includes(url.origin) || url.pathname.startsWith("/api/v1/")) {
        return route.abort();
      }
      return route.continue();
    });
    const page = await context.newPage();
    page.setDefaultTimeout(30_000);
    await page.goto(web + "/account");
    await page.getByRole("link", { name: "登录 V2" }).click();
    await page.waitForURL((url) => url.origin === identity &&
      url.pathname === "/realms/bizatlas-v2-daily/protocol/openid-connect/auth");
    await page.locator("#username").fill(input.users[role].username);
    await page.locator("#password").fill(input.users[role].password);
    const account = responseFor(page, "GET", /^\/api\/v2\/web\/account\/workspaces$/);
    await page.locator("#kc-login").click();
    await accepted(account);
    return page;
  }

  if (action === "publish") {
    if (input.resumeReceipt) {
      const prior = JSON.parse(readFileSync(input.resumeReceipt, "utf-8"));
      assert.equal(prior.action, "publish");
      assert.equal(prior.project, input.project);
      assert.equal(prior.candidateSha256, input.candidateSha256);
      assert.equal(prior.phase, "started");
      assert.match(prior.draftId, /^[a-f0-9-]{36}$/i);
      assert(Number.isSafeInteger(prior.reviewId) && prior.reviewId > 0);
      assert(!prior.eventId);
      receipt.draftId = prior.draftId;
      receipt.reviewId = prior.reviewId;
    } else {
      const author = await login("author");
      await author.goto(web + "/manage/new");
      const title = "正式候选隔离投影验证 " + randomUUID();
      await author.getByLabel("知识名称", { exact: true }).fill(title);
      await select(author, "知识类型", "功能");
      await select(author, "业务专题", input.topic);
      await select(author, "所属领域", input.domain);
      await author.getByLabel("摘要", { exact: true }).fill("验证发行、检索、图谱和撤回水位");
      await author.getByLabel("适用范围", { exact: true }).fill("隔离正式候选验收");
      await author.getByLabel("操作前准备").fill("登记精确的隔离复核样本");
      await author.getByLabel("系统处理").fill("审核后等待事件正常投递并自动更新投影");
      await author.getByLabel("操作结果").fill("核对实际发布和撤回回执");
      const save = responseFor(author, "PUT", /^\/api\/v2\/web\/governance\/drafts\/[^/]+$/);
      await author.getByRole("button", { name: "保存草稿" }).click();
      const draft = await accepted(save);
      receipt.draftId = draft.id;
      await author.getByRole("tab", { name: "阅读预览" }).click();
      const review = responseFor(author, "POST", /^\/api\/v2\/web\/governance\/drafts\/[^/]+\/reviews$/);
      await author.getByRole("button", { name: "提交审核" }).click();
      receipt.reviewId = (await accepted(review)).reviewId;
    }
    const reviewer = await login("reviewer");
    await reviewer.goto(web + "/manage/review/" + receipt.reviewId);
    await reviewer.getByLabel("操作原因").fill("验收独立角色和写入后自动投影");
    const decision = responseFor(reviewer, "POST", new RegExp(`${prefix}/reviews/[0-9]+/decision$`));
    await reviewer.getByRole("button", { name: /^批\s*准$/ }).click();
    await accepted(decision);
  } else {
    const published = JSON.parse(readFileSync(input.publishedReceipt, "utf-8"));
    assert.equal(published.project, input.project);
    assert.equal(published.candidateSha256, input.candidateSha256);
    assert.equal(published.action, "publish");
    assert.equal(published.phase, "passed");
    receipt.reviewId = published.reviewId;
  }

  assert(Number.isSafeInteger(receipt.reviewId) && receipt.reviewId > 0);
  const publisher = await login("publisher");
  await publisher.goto(web + "/manage/review/" + receipt.reviewId);
  await publisher.getByLabel("操作原因").fill("回验同一隔离发布及撤回的持久投影");
  const endpoint = action === "publish" ? "release" : "withdraw";
  const confirmation = responseFor(publisher, "POST", new RegExp(`${prefix}/reviews/${receipt.reviewId}/${endpoint}$`));
  await publisher.getByRole("button", { name: action === "publish" ? /^探索发行$/ : /^撤\s*回$/ }).click();
  await publisher.getByRole("button", { name: action === "publish" ? "确认发行" : "确认撤回", exact: true }).click();
  const result = await accepted(confirmation);
  receipt.eventId = result.eventId;
  receipt.sequence = result.sequence;
  assert.match(receipt.eventId, /^[a-f0-9-]{36}$/i);
  assert(Number.isSafeInteger(receipt.sequence));
  receipt.phase = "passed";
} finally {
  await browser.close();
  writeFileSync(input.output, JSON.stringify(receipt, null, 2) + "\n", { flag: "wx", mode: 0o600 });
}
