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

test("首页进入电商地图和店铺领域", async ({ page }) => {
  await authenticate(page);
  await expect(page.getByRole("heading", { name: "业务专题" })).toBeVisible();
  await expect(
    page.getByRole("link", { name: /电商交易.*研究候选/ }),
  ).toHaveCount(1);
  await page.getByRole("link", { name: /电商交易.*研究候选/ }).click();
  await page.getByRole("link", { name: "商家与店铺", exact: true }).click();
  await expect(
    page.getByRole("heading", { name: "商家与店铺", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("link", { name: /店铺生命周期管理/ }),
  ).toBeVisible();
});

test("店铺资质审核可查场景和规则", async ({ page }) => {
  await authenticate(page, "/map/ecommerce");
  await page.getByRole("link", { name: "店铺资质审核", exact: true }).click();
  await expect(
    page.getByRole("heading", { name: "店铺资质审核", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("link", { name: "店铺初审与补件" }),
  ).toBeVisible();
  await expect(page.getByText("L3", { exact: true })).toBeVisible();
  await page.getByRole("link", { name: "店铺初审与补件" }).click();
  await expect(page.getByRole("link", { name: "店铺准入证据与清单锁定" })).toBeVisible();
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

test("SKU、CTR 术语与查询缺口", async ({ page }) => {
  await authenticate(page);
  await search(page, "SKU");
  await page.getByRole("link", { name: /库存保有单位.*SKU/ }).click();
  await expect(
    page.getByRole("heading", { name: "库存保有单位" }),
  ).toBeVisible();
  await search(page, "CTR");
  await expect(page.getByRole("link", { name: /点击率.*CTR/ })).toBeVisible();
  await search(page, "CPS");
  await expect(page.getByText(/CPS 与佣金结算尚待建设/)).toBeVisible();
});

test("窄屏查看待建设领域及知识缺口", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 860 });
  await authenticate(page, "/map/open-platform");
  await expect(
    page.getByRole("heading", { name: "开放平台", exact: true }),
  ).toBeVisible();
  await expect(page.getByText("建设缺口", { exact: true })).toBeVisible();
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
  await expect(page.getByText("待建设", { exact: true }).first()).toBeVisible();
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
