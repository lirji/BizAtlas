import { expect, test } from "@playwright/test";
import type { Page } from "@playwright/test";
import { readFileSync } from "node:fs";

const env = Object.fromEntries(
  readFileSync(new URL("../../.runtime/local.env", import.meta.url), "utf8")
    .trim()
    .split("\n")
    .map((line) => line.split("=", 2)),
);
const secret = env.BIZATLAS_LOCAL_PASSWORD;

async function authenticate(page: Page, destination = "/") {
  await page.goto(destination);
  await page.getByLabel("账号", { exact: true }).fill("owner");
  await page.getByLabel("密码", { exact: true }).fill(secret);
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await expect(page.getByRole("navigation", { name: "主导航" })).toBeVisible();
}

async function search(page: Page, q: string) {
  await page.getByRole("textbox", { name: "全局搜索", exact: true }).fill(q);
  await page
    .getByRole("textbox", { name: "全局搜索", exact: true })
    .press("Enter");
  await expect(page.getByRole("heading", { name: "搜索知识" })).toBeVisible();
}

test("搜索运营总览可预览选集并下载带精确版本的 Markdown 和 JSON", async ({ page }) => {
  await authenticate(page, "/map/discovery?module=module.discovery.search-ops");
  await expect(page.getByRole("heading", { name: "搜索运营", exact: true, level: 2 })).toBeVisible();
  await page.getByRole("button", { name: "导出系统知识包" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByRole("button", { name: "取消全选" }).click();
  await dialog.getByRole("checkbox", { name: "系统功能清单" }).check();
  await dialog.getByRole("checkbox", { name: "业务场景" }).check();
  await dialog.getByRole("button", { name: "预览选集" }).click();
  await expect(dialog.getByRole("heading", { name: "选集预览" })).toBeVisible();
  await dialog.getByText("查看知识与补齐的依赖").click();
  await expect(dialog.getByRole("link", { name: "按索引和策略版本回放查询" })).toHaveAttribute("href", /\/knowledge\/fn\.search\.query-replay\/1\?release=\d+/);
  await dialog.getByText("查看关系与适用条件").click();
  await expect(dialog.getByText(/高频无结果查询排障 → 按索引和策略版本回放查询/)).toBeVisible();
  const markdown = page.waitForEvent("download");
  await dialog.getByRole("button", { name: "下载 Markdown" }).click();
  const md = await markdown;
  expect(md.suggestedFilename()).toMatch(/module\.discovery\.search-ops-r\d+\.md/);
  expect(readFileSync((await md.path())!, "utf8")).toContain("按索引和策略版本回放查询 · fn.search.query-replay@1");
  const json = page.waitForEvent("download");
  await dialog.getByRole("button", { name: "下载 JSON" }).click();
  const data = JSON.parse(readFileSync((await (await json).path())!, "utf8"));
  expect(data.sections).toEqual(expect.arrayContaining(["SCENARIO", "FUNCTION"]));
  expect(data.members.every((item: { summary: {lifecycle: string} }) => item.summary.lifecycle === "DRAFT")).toBe(true);
  await dialog.getByRole("button", { name: "全选", exact: true }).click();
  await expect(dialog.getByRole("button", { name: "下载 JSON" })).toBeDisabled();
});

test("会员积分总览可沿消费者菜单打开精确版本的到期页", async ({ page }) => {
  await authenticate(page, "/map/membership?module=module.membership.points");
  const menus = page.locator("#module-menus");
  await expect(menus.getByRole("heading", { name: "会员消费者", exact: true })).toBeVisible();
  await menus.getByRole("link", { name: /个人中心.*积分明细/ }).click();
  await expect(page).toHaveURL(/\/knowledge\/ux\.points\.consumer-wallet\/1\?release=\d+/);
  await expect(page.getByRole("heading", { name: "消费者积分余额和到期页" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "页面结构预览" })).toBeVisible();
});

test("首页进入电商地图和店铺领域", async ({ page }) => {
  await authenticate(page);
  await expect(page.getByRole("heading", { name: "业务专题" })).toBeVisible();
  await expect(
    page.getByRole("link", { name: /电商交易.*研究候选/ }),
  ).toHaveCount(1);
  await page.getByRole("link", { name: /电商交易.*研究候选/ }).click();
  await page.getByRole("button", { name: "能力树", exact: true }).click();
  await page.getByRole("link", { name: "商家与店铺", exact: true }).click();
  await expect(
    page.getByRole("heading", { name: "商家与店铺", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("link", { name: /店铺生命周期管理/ }),
  ).toBeVisible();
});

test("店铺资质审核可查场景和规则", async ({ page }) => {
  await authenticate(page, "/map/ecommerce?view=tree");
  await page.getByRole("link", { name: "店铺资质审核", exact: true }).click();
  await expect(
    page.getByRole("heading", { name: "店铺资质审核", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("link", { name: "店铺初审与补件" }),
  ).toBeVisible();
  await expect(page.getByText("L3", { exact: true })).toBeVisible();
  await page.getByRole("link", { name: "店铺初审与补件" }).click();
  await expect(
    page.getByRole("link", { name: "店铺准入证据与清单锁定" }),
  ).toBeVisible();
});

test("店铺列表的继承、精确历史及原始字段", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.shop.list");
  await expect(
    page.getByRole("heading", { name: "页面布局", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("link", { name: /继承自 ux.generic.list/ }),
  ).toBeVisible();
  await page.getByRole("link", { name: "固定此版本" }).click();
  await expect(page).toHaveURL(/release=[1-9]\d*/);
  await page.getByRole("link", { name: "卡片 v2", exact: true }).last().click();
  await expect(page).toHaveURL(/release=1/);
  await page.getByRole("button", { name: "原始字段", exact: true }).click();
  await expect(
    page.getByRole("heading", { name: "页面布局", exact: true }),
  ).toHaveCount(0);
  await expect(page.getByRole("button", { name: "解析投影" })).toBeVisible();
});

test("结构化订单列表可切换查看内容和异常状态", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.order.list");
  await expect(
    page.getByRole("heading", { name: "页面结构预览" }),
  ).toBeVisible();
  await expect(
    page.getByRole("columnheader", { name: "支付状态" }),
  ).toBeVisible();
  await expect(page.getByText("示意控件 · 无业务订单数据")).toBeVisible();
  await page.getByRole("tab", { name: "状态演示" }).click();
  await page.getByRole("button", { name: "导出失败" }).click();
  await expect(
    page.getByText("查询原作业后重试", { exact: false }),
  ).toBeVisible();
});

test("抽奖超时和权益发放搜索", async ({ page }) => {
  await authenticate(page);
  await search(page, "抽奖超时怎么办");
  await expect(page.locator(".knowledge-row").first()).toContainText(
    "抽奖超时与同次查询",
  );
  await expect(
    page.getByRole("link", { name: /奖品发放、失败和补偿/ }),
  ).toBeVisible();
  await search(page, "权益发放");
  await expect(
    page.getByRole("link", { name: /奖品发放、失败和补偿/ }),
  ).toBeVisible();
});

test("SKU、CTR 与新增 CPS 业务知识可搜索", async ({ page }) => {
  await authenticate(page);
  await search(page, "SKU");
  await page.getByRole("link", { name: /库存保有单位.*SKU/ }).click();
  await expect(
    page.getByRole("heading", { name: "库存保有单位" }),
  ).toBeVisible();
  await search(page, "CTR");
  await expect(page.getByRole("link", { name: /点击率.*CTR/ })).toBeVisible();
  await search(page, "CPS");
  await expect(page.getByRole("link", { name: /CPS 销售分佣/ })).toBeVisible();
});

test("窄屏查看待建设领域及知识缺口", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 860 });
  await authenticate(page, "/map/open-platform?release=4");
  await expect(
    page.getByRole("heading", { name: "开放平台", exact: true }),
  ).toBeVisible();
  await expect(page.getByText("建设缺口", { exact: true })).toBeVisible();
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
  await expect(
    page.getByRole("button", { name: /开发者入驻.*待建设/ }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: /Webhook 事件交付.*可读知识/ }),
  ).toBeVisible();
  await page.goto("/map/open-platform");
  await expect(
    page.getByRole("button", { name: /开发者入驻.*可读知识/ }),
  ).toBeVisible();
});

test("营销活动中心发布菜单连接结构化预检及查询候选", async ({ page }) => {
  await authenticate(
    page,
    "/map/marketing?module=module.marketing.campaign-center&release=5",
  );
  await expect(
    page.getByRole("heading", { name: "营销活动中心", exact: true }),
  ).toBeVisible();
  await page.getByRole("link", { name: "营销活动 / 发布管理" }).click();
  await expect(page).toHaveURL(/release=5/);
  await expect(
    page.getByRole("heading", { name: "活动发布、资格与预算预检页" }),
  ).toBeVisible();
  await page.getByRole("tab", { name: "图表与表单" }).click();
  await expect(page.getByText("使用同币种有效预算和授权范围")).toBeVisible();
});

test("非电商分群与开放平台链路能逐发行下钻", async ({ page }) => {
  await authenticate(
    page,
    "/map/membership?module=module.membership.segments&release=6",
  );
  await page.getByRole("link", { name: "用户运营 / 会员分群" }).click();
  await expect(
    page.getByRole("heading", { name: "会员分群快照与影响预览页" }),
  ).toBeVisible();
  await search(page, "开放平台接入全链路");
  await page.getByRole("link", { name: /开放平台接入全链路/ }).click();
  await expect(
    page.getByRole("heading", { name: /开放平台接入全链路/ }),
  ).toBeVisible();
  await expect(page.getByText(/范围变更要求重审/)).toBeVisible();
});

test("研究知识与正式状态有明确标识，受保护会话可退出", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.generic.list");
  await expect(page.getByText("研究候选", { exact: true })).toBeVisible();
  await expect(page.getByText("草稿", { exact: true })).toBeVisible();
  await expect(page.getByText("正式发布", { exact: true })).toHaveCount(0);
  await expect(page.getByText("申报 E1", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "账号菜单" }).click();
  await page.getByRole("button", { name: "退出登录" }).click();
  await expect(
    page.getByRole("heading", { name: "登录 BizAtlas" }),
  ).toBeVisible();
});

test("真实数据驱动两个明确标记的交互原型", async ({ page }) => {
  await authenticate(page, "/plan");
  await expect(page.getByText("可交互设计原型")).toBeVisible();
  await expect(page.getByRole("heading", { name: "组合预览" })).toBeVisible();
  await page.goto("/workbench");
  await page.getByRole("tab", { name: "导入预览" }).click();
  await expect(page.getByText("构拟回执")).toBeVisible();
  await expect(page.getByText("IMPORTED_DRAFT").first()).toBeVisible();
});

test("订单中心聚合展示菜单、功能、状态流程和历史引用", async ({ page }) => {
  await authenticate(page, "/map/ecommerce");
  await page.getByRole("button", { name: /订单中心.*可读知识/ }).click();
  await expect(
    page.getByRole("heading", { name: "订单中心", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("heading", { name: "系统功能清单", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("heading", { name: "系统菜单参考", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("heading", { name: "上下游依赖", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("link", { name: /账号|订单已关闭后收到成功支付/ }).first(),
  ).toBeVisible();
  await page
    .getByRole("link", { name: "交易中心 / 订单中心 / 异常与补偿" })
    .click();
  await expect(page).toHaveURL(/release=[1-9]\d*/);
  await expect(
    page.getByRole("heading", { name: "页面结构预览" }),
  ).toBeVisible();
  await expect(
    page.getByRole("columnheader", { name: "异常类型" }),
  ).toBeVisible();
});

test("业务系统库直达订单，正逆向链路可读且历史发行保持原范围", async ({
  page,
}) => {
  await authenticate(page, "/map?view=systems");
  await expect(page.getByRole("heading", { name: "业务系统库" })).toBeVisible();
  await page.getByRole("link", { name: /^订单中心.*张可读知识/ }).click();
  await expect(
    page.getByRole("heading", { name: "订单中心", exact: true }),
  ).toBeVisible();
  const chapters = page.getByRole("navigation", { name: "系统章节" });
  await chapters.getByRole("link", { name: "业务流程", exact: true }).click();
  await expect(page).toHaveURL(/#module-FLOW$/);
  await page.getByRole("link", { name: /电商逆向全链路/ }).click();
  await expect(
    page.getByRole("heading", { name: /电商逆向全链路/ }),
  ).toBeVisible();
  await expect(page.getByText(/券回补失败独立重试/)).toBeVisible();
  await page.goto("/map/ecommerce?module=module.ecommerce.order&release=2");
  await expect(
    page.getByRole("heading", { name: "订单中心", exact: true }),
  ).toBeVisible();
  await expect(page.getByRole("link", { name: /电商逆向全链路/ })).toHaveCount(
    0,
  );
});

test("商品模块可打开结构化表单，专题业务流程可切换", async ({ page }) => {
  await authenticate(page, "/map/ecommerce");
  await page.getByRole("button", { name: /商品中心.*可读知识/ }).click();
  await expect(
    page.getByRole("heading", { name: "商品中心", exact: true }),
  ).toBeVisible();
  await page
    .getByRole("link", { name: "商品中心 / 商品管理 / 新增编辑" })
    .click();
  await expect(
    page.getByRole("heading", { name: "商品新增编辑页" }),
  ).toBeVisible();
  await page.getByRole("tab", { name: "图表与表单" }).click();
  await expect(page.getByText("必须对应仍可受理的类目版本")).toBeVisible();
  await page.goto("/map/marketing");
  await page.getByRole("button", { name: "业务流程", exact: true }).click();
  await expect(
    page.getByRole("link", { name: /优惠券从发布到核销及回补/ }),
  ).toBeVisible();
});
