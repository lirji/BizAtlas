import { expect, test, type Page } from "@playwright/test";

const fixtureUi = process.env.BIZATLAS_V2_TASKS_TEST_PATH || "/assistant";
const browserLogin = "/oauth2/authorization/bizatlas-v2-web";
const prefix = "/api/v2/web/assistant/reference/tasks";

async function signIn(page: Page) {
  await page.goto(browserLogin);
  if (new URL(page.url()).pathname !== fixtureUi) await page.goto(fixtureUi);
}

test("OIDC 回调完成会话轮换，首屏并发读取和刷新保留写入防伪材料", async ({ page, context }) => {
  test.skip(process.env.BIZATLAS_V2_TASKS_BROWSER !== "1", "需要真实网关的隔离 OIDC 环境。");
  // 控制首屏读取的发出时机，直接检验回调交给浏览器的会话是否已准备好。
  await page.route(new URL(fixtureUi, test.info().project.use.baseURL).href,
    (route) => route.fulfill({ contentType: "text/html", body: "<!doctype html><title>OIDC</title>" }));
  const sessionCookie = async () => (await context.cookies(page.url()))
    .find((cookie) => cookie.name === "BIZATLAS_V2_PREVIEW_SESSION");

  await signIn(page);
  const afterCallback = await sessionCookie();
  expect(Boolean(afterCallback?.httpOnly)).toBe(true);
  expect(afterCallback?.sameSite).toBe("Lax");

  const sessionUrl = "/api/v2/web/session";
  const reads = await Promise.all(Array.from({ length: 8 }, () => page.request.get(sessionUrl)));
  expect(reads.map((response) => response.status())).toEqual(Array.from({ length: 8 }, () => 200));
  expect((await sessionCookie())?.value === afterCallback?.value).toBe(true);
  await page.reload();
  const fresh = await page.request.get(sessionUrl);
  expect(fresh.status()).toBe(200);
  const csrf = await fresh.json() as { headerName: string; csrfToken: string };
  const logoutUrl = "/api/v2/web/logout";
  expect((await page.request.post(logoutUrl)).status()).toBe(403);
  expect((await page.request.post(logoutUrl, { headers: { [csrf.headerName]: csrf.csrfToken } })).status()).toBe(204);
  expect((await page.request.get(sessionUrl)).status()).toBe(401);
});

test("参考任务关闭或无现行许可时不显示入口", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_TASKS_BROWSER !== "1", "需要启用 V2 业务助手的隔离浏览器页面。");
  await page.route(`**${prefix}/capabilities`, (route) => route.fulfill({ status: 403, body: "" }));
  const denied = page.waitForResponse((response) => response.url().endsWith(prefix + "/capabilities"));
  await signIn(page);
  expect((await denied).status()).toBe(403);
  await expect(page.getByRole("button", { name: "参考任务", exact: true })).toHaveCount(0);
});

test("浏览器参考任务完成真实创建、暂停、续领、取消与状态回读", async ({ page }, info) => {
  test.skip(process.env.BIZATLAS_V2_TASKS_BROWSER !== "1", "需要启用隔离 Assistant、BFF 和测试身份。");
  await signIn(page);
  const trigger = page.getByRole("button", { name: "参考任务", exact: true });
  await expect(trigger).toBeVisible();
  await trigger.focus();
  await expect(trigger).toBeFocused();
  await trigger.press("Enter");
  const panel = page.getByRole("dialog", { name: "参考任务" });
  await expect(panel).toBeVisible();
  await expect(panel.getByLabel("参考发行序号")).toHaveValue("81");
  await panel.getByLabel("起点知识引用").fill("fixture.tasks.source@1");
  await panel.getByLabel("终点知识引用（选填）").fill("fixture.tasks.target@1");
  await panel.getByRole("button", { name: "创建参考任务" }).click();
  await expect(panel.getByText("待执行", { exact: true }).first()).toBeVisible();
  await expect(page).toHaveURL(/referenceTask=[a-f0-9-]{36}/);
  const taskAddress = page.url();
  const credentialsMissing = await page.evaluate(async () =>
    (await fetch(location.origin + "/api/v2/web/assistant/reference/tasks/" +
      new URL(location.href).searchParams.get("referenceTask") + "/commands/advance?expectedRevision=1", {
      method: "POST", credentials: "same-origin",
    })).status);
  expect(credentialsMissing).toBe(403);

  await panel.getByRole("button", { name: "暂停任务" }).click();
  await expect(panel.getByText("已暂停", { exact: true })).toBeVisible();
  await panel.getByRole("button", { name: "恢复任务" }).click();
  await panel.getByRole("button", { name: "执行下一步" }).click();
  await expect(panel.getByText("已核验 1／3 步", { exact: true })).toBeVisible();
  await page.screenshot({ path: info.outputPath("reference-task-desktop.png") });
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(taskAddress);
  await expect(panel.getByText("已核验 1／3 步", { exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
  await expect.poll(async () => Math.round((await panel.boundingBox())!.width)).toBe(390);
  await panel.getByText("已核验 1／3 步", { exact: true }).scrollIntoViewIfNeeded();
  await page.screenshot({ path: info.outputPath("reference-task-mobile.png"), animations: "disabled" });
  const taskPath = `**${prefix}/${new URL(taskAddress).searchParams.get("referenceTask")}`;
  await page.route(taskPath, (route) => route.fulfill({ status: 403, body: "" }));
  await panel.getByRole("button", { name: "刷新状态" }).click();
  await expect(panel.getByText("当前账号无权访问此任务或其参考资料。")).toBeVisible();
  await expect(panel.getByText("已核验 1／3 步", { exact: true })).toHaveCount(0);
  await expect(panel.getByRole("button", { name: "执行下一步" })).toHaveCount(0);
  await page.unroute(taskPath);
  await panel.getByRole("button", { name: "刷新状态" }).click();
  await expect(panel.getByText("已核验 1／3 步", { exact: true })).toBeVisible();
  await panel.getByRole("button", { name: "取消任务" }).click();
  const confirmation = page.getByRole("tooltip").filter({ hasText: "取消此任务？" });
  await confirmation.getByRole("button", { name: "取消任务" }).click();
  await expect(panel.getByText("已取消", { exact: true })).toBeVisible();
  await expect(panel.getByRole("button", { name: "执行下一步" })).toHaveCount(0);
});
