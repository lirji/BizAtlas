import { expect, test, type Page } from "@playwright/test";

test.skip(process.env.BIZATLAS_V2_SEARCH_CONTRACT !== "1", "需要启用 V2 阅读的前端制品。");

const title = "精确发行测试条目";
const entry = "/search?q=APS&release=83";
const result = (sequence: number, label = title) => ({
  sequence, policyEpoch: 10, total: 1, facets: [],
  items: [{ ref: { id: "rule.fixture.aps", version: 2 }, type: "RULE", title: label, summary: "" }],
});

async function intercept(page: Page) {
  const gate = Promise.withResolvers<void>();
  const directory = Promise.withResolvers<void>();
  const requests: URL[] = [];
  const state = { gate, directory, requests, status: 200, release: 83, version: 83, epoch: 10 as number | undefined, searchEpoch: 10 };
  await page.route("**/api/v2/web/**", async route => {
    const url = new URL(route.request().url());
    if (url.pathname.endsWith("/maps/atlas")) {
      directory.resolve();
      await gate.promise;
      return route.fulfill({ status: state.status, json: { sequence: state.release, policyEpoch: state.epoch, topics: [] } });
    }
    if (url.pathname.endsWith("/search-page")) {
      requests.push(url);
      return route.fulfill({ json: { ...result(state.version, requests.length === 1 ? title : "重新授权的条目"), policyEpoch: state.searchEpoch } });
    }
    return route.fulfill({ json: { items: [] } });
  });
  return state;
}

for (const width of [1440, 390]) {
  test(`显式发行并行取数且目录确认前不展示 · ${width}`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    const state = await intercept(page);
    const done = page.waitForResponse(r => r.url().includes("/search-page?"), { timeout: 5000 });
    await page.goto(entry + "&topic=manufacturing&type=RULE&type=FUNCTION&cursor=abc");
    await (await done).finished();
    await expect(page.getByText(title)).toHaveCount(0);
    state.gate.resolve();
    const link = page.getByRole("link", { name: title });
    await expect(link).toHaveAttribute("href", /fixture.aps\/2\?release=83$/);
    expect(state.requests).toHaveLength(1);
    expect(state.requests[0].searchParams.toString()).toBe("q=APS&release=83&topic=manufacturing&cursor=abc&type=RULE&type=FUNCTION&view=facets");
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    const input = page.getByRole("searchbox").or(page.getByLabel("搜索业务知识", { exact: true }));
    await input.fill("新问题");
    await input.press("Enter");
    await expect(page.getByText("重新授权的条目")).toBeVisible();
    expect(state.requests[1].searchParams.has("cursor")).toBe(false);
    expect(state.requests[1].searchParams.get("q")).toBe("新问题");
  });
}

test("默认发行等目录解析，非法发行不提前搜索", async ({ page }) => {
  const state = await intercept(page);
  await page.goto("/search?q=APS");
  await state.directory.promise;
  expect(state.requests).toHaveLength(0);
  state.gate.resolve();
  await expect(page.getByText(title)).toBeVisible();
  expect(state.requests[0].pathname).toContain("/releases/83/");
  state.status = 400;
  for (const invalid of ["083", "4294967296", "83%2Fa"]) {
    await page.goto("/search?release=" + invalid);
    await expect(page.getByText("请核对发行号与知识版本。")).toBeVisible();
  }
  expect(state.requests).toHaveLength(1);
});

for (const scenario of ["拒绝", "目录错版", "结果错版", "重试"]) {
  test(`提前返回的结果不能绕过目录和版本校验 · ${scenario}`, async ({ page }) => {
    const state = await intercept(page);
    if (scenario === "目录错版") state.release = 82;
    if (scenario === "结果错版") state.version = 82;
    if (scenario === "拒绝") state.status = 403;
    if (scenario === "重试") state.status = 503;
    await page.goto(entry);
    await expect.poll(() => state.requests.length).toBe(1);
    state.gate.resolve();
    if (scenario === "重试") {
      const retry = page.getByRole("button", { name: "重试读取" });
      await expect(retry).toBeVisible();
      state.status = 200;
      await retry.click();
      await expect(page.getByText("重新授权的条目")).toBeVisible();
      expect(state.requests).toHaveLength(2);
    } else {
      await expect(page.getByText(scenario === "拒绝" ? /没有阅读参考空间/ : /发行版本不一致/)).toBeVisible();
      expect(state.requests).toHaveLength(1);
    }
    await expect(page.getByText(title)).toHaveCount(0);
  });
}

test("切换发行时取消旧请求，迟到的结果不能替换新版本", async ({ page }) => {
  const state = await intercept(page);
  state.gate.resolve();
  const old = Promise.withResolvers<void>();
  const finish = Promise.withResolvers<void>();
  await page.route("**/releases/83/search-page?*", async route => {
    old.resolve();
    await finish.promise;
    await route.fulfill({ json: result(83) });
  });
  const aborted = page.waitForEvent("requestfailed", request => request.url().includes("/83/search-page?"));
  await page.goto(entry);
  await old.promise;
  state.release = state.version = 82;
  await page.evaluate(() => {
    history.pushState({}, "", "/search?q=APS&release=82");
    dispatchEvent(new PopStateEvent("popstate"));
  });
  await expect(page.getByRole("link", { name: title })).toHaveAttribute("href", /release=82$/);
  finish.resolve();
  expect((await aborted).failure()?.errorText).toContain("ABORTED");
  await expect(page.getByRole("link", { name: title })).toHaveAttribute("href", /release=82$/);
});

test("回到前台时复核目录，撤权后移除原结果", async ({ page }) => {
  const state = await intercept(page);
  state.gate.resolve();
  await page.goto(entry);
  await expect(page.getByText(title)).toBeVisible();
  state.status = 403;
  await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange", { bubbles: true })));
  await expect(page.getByText(/没有阅读参考空间/)).toBeVisible();
  await expect(page.locator(".v2-search-result")).toHaveCount(0);
});

test("游标失效后重新查询保留筛选并清除游标", async ({ page }) => {
  const state = await intercept(page);
  state.gate.resolve();
  await page.route("**/search-page?*cursor=old*", route => route.fulfill({ status: 409, json: {} }));
  await page.goto(entry + "&cursor=old&type=RULE");
  await page.getByRole("link", { name: "重新查询" }).click();
  await expect(page.getByText(title)).toBeVisible();
  expect(state.requests[0].searchParams.toString()).toBe("q=APS&release=83&type=RULE&view=facets");
});

for (const scenario of ["单卡撤回", "旧版目录", "持续落后"]) {
  test(`目录成功也不展示提前返回的旧条目 · ${scenario}`, async ({ page }) => {
    const state = await intercept(page);
    const done = page.waitForResponse(r => r.url().includes("/search-page?"));
    await page.goto(entry);
    await (await done).finished();
    await page.evaluate(label => {
      new MutationObserver(() => {
        if (document.body.innerText.includes(label)) document.body.dataset.leak = "yes";
      }).observe(document.body, { subtree: true, childList: true });
    }, title);
    state.epoch = scenario === "旧版目录" ? undefined : 11;
    if (scenario !== "持续落后") state.searchEpoch = 11;
    state.gate.resolve();
    if (scenario === "持续落后") {
      const retry = page.getByRole("button", { name: "重试读取" });
      await expect.poll(() => state.requests.length).toBe(2);
      await expect(retry).toBeVisible();
      state.searchEpoch = 11;
      await retry.click();
    }
    await expect(page.getByText("重新授权的条目")).toBeVisible();
    expect(state.requests).toHaveLength(scenario === "持续落后" ? 3 : 2);
    expect(await page.locator("body").getAttribute("data-leak")).toBeNull();
  });
}

test("旧目录返回时若重读因离线暂停，不得复用提前返回的结果", async ({ page }) => {
  const state = await intercept(page);
  state.epoch = undefined;
  const done = page.waitForResponse(r => r.url().includes("/search-page?"));
  await page.goto(entry);
  await (await done).finished();
  await page.evaluate(() => window.dispatchEvent(new Event("offline")));
  state.gate.resolve();
  await expect(page.getByText("探索发行 R83")).toBeVisible();
  await expect(page.getByText(title)).toHaveCount(0);
  expect(state.requests).toHaveLength(1);
  await page.evaluate(() => window.dispatchEvent(new Event("online")));
  await expect(page.getByText("重新授权的条目")).toBeVisible();
  await expect(page.getByText(title)).toHaveCount(0);
});
