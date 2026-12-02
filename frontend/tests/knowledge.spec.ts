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

async function systemArea(page: Page, area: string, section?: string) {
  await page.getByRole("tab", { name: area, exact: true }).click();
  if (section) await page.getByRole("tab", { name: new RegExp("^" + section) }).click();
}

test("商业化对账练习可切换计费方式并核算有效事件更正", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await authenticate(page, "/knowledge/check.commercial.rate-unit-comparison/1?release=56");
  const rates = page.getByRole("figure", { name: "按合同方式试算及冲减 · 模拟数据" });
  await expect(rates).toContainText("2,000 元");
  await rates.getByRole("radiogroup").getByText("CPC", { exact: true }).click();
  await expect(rates).toContainText("6,000 元");
  await expect(rates).toContainText("5,998 元");
  await rates.getByRole("radiogroup").getByText("CPA", { exact: true }).click();
  await expect(rates).toContainText("4,760 元");
  await rates.getByRole("radiogroup").getByText("CPS", { exact: true }).click();
  await expect(rates).toContainText("708 元");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("复购演练保留原报表并对照更正后的分母", async ({ page }) => {
  await authenticate(page, "/knowledge/check.commercial.retention-cohort/1?release=56");
  const comparison = page.getByRole("figure", { name: "复购客户数与重算分母 · 模拟数据" });
  await expect(comparison).toContainText("100 人");
  await comparison.getByRole("radiogroup").getByText("更正口径", { exact: true }).click();
  await expect(comparison).toContainText("98 人");
  await expect(comparison).toContainText("15 人");
});

test("搜索意图案例可核对同一型号的旧策略和新策略", async ({ page }) => {
  await authenticate(page, "/knowledge/check.discovery.query-intent-operator-receipts/1?release=57");
  const comparison = page.getByRole("figure", { name: "相同构拟词组的可用候选数 · 模拟数据" });
  await expect(comparison).toContainText("仅收录真正有权可读的原型号");
  await comparison.getByRole("radiogroup").getByText("范围词", { exact: true }).click();
  await expect(comparison).toContainText("9 个");
});

test("跨日签到案例展示独立发放的两笔积分", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await authenticate(page, "/knowledge/check.marketing.checkin-operator-receipts/1?release=58");
  const image = page.getByRole("img", { name: /跨午夜后只确认同一笔原签到/ });
  await image.scrollIntoViewIfNeeded();
  await expect(image).toHaveJSProperty("naturalWidth", 1080);
  await expect(page.getByText("日常 1 分，连签额外 10 分。", { exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("B 端待办原型可核对超时、失权和原单回执", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.b-end.workbench-operator-receipts/1?release=59");
  const preview = page.locator("#preview");
  await expect(preview).toContainText("T4 / 原单 W3");
  await preview.getByRole("button", { name: "核对并发起复核", exact: true }).last().click();
  await expect(preview.getByRole("status")).toContainText("迟到通知不恢复已完成任务");
  await preview.getByRole("tab", { name: "状态演示" }).click();
  await preview.getByRole("button", { name: "待核", exact: true }).click();
  await expect(preview).toContainText("权限变化须重新检查操作");
});

test("移动端分享原型用独立凭证续办私有订单", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await authenticate(page, "/knowledge/ux.c-end.sharing-operator-receipts/1?release=60");
  const preview = page.locator("#preview");
  await preview.getByRole("button", { name: "核对并发起复核", exact: true }).last().click();
  await expect(preview.getByRole("status")).toContainText("真订单继续办理要核验本人");
  await preview.getByRole("tab", { name: "状态演示" }).click();
  await preview.getByRole("button", { name: "待核", exact: true }).click();
  await expect(preview).toContainText("来源归因不能作为订单所有权");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("会员退款演练分别显示积分退回、到期和回收", async ({ page }) => {
  await authenticate(page, "/knowledge/check.points.refund-kind-and-expiry/1?release=61");
  const comparison = page.getByRole("figure", { name: "退款后原积分的候选账变 · 模拟数据" });
  await expect(comparison).toContainText("店铺规则按其版本计算新有效期");
  const selector = comparison.getByRole("radiogroup");
  await selector.getByText("单品兑换已到期", { exact: true }).click();
  await expect(comparison).toContainText("适用条件为有赞开启退款还积分的示例");
  await selector.getByText("获得积分后退款", { exact: true }).click();
  await expect(comparison).toContainText("由原发放来源冲回");
});

test("店铺品牌续期原型保留历史订单履约", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.ecommerce.brand-operator-receipts/1?release=62");
  const preview = page.locator("#preview");
  await expect(preview).toContainText("3 单履约");
  await preview.getByRole("button", { name: "预检品牌续期范围", exact: true }).last().click();
  await expect(preview.getByRole("status")).toContainText("历史订单仍能查并续办");
});

test("签名校验演练区分验证成功、授权撤回及处理去重", async ({ page }) => {
  await authenticate(page, "/knowledge/check.open-platform.signature-operator-receipts/1?release=63");
  const comparison = page.getByRole("figure", { name: "验证、授权和业务处理结果 · 模拟数据" });
  await expect(comparison).toContainText("按实际事件标识一次处理");
  const choices = comparison.getByRole("radiogroup");
  await choices.getByText("相同事件的重复", { exact: true }).click();
  await expect(comparison).toContainText("保留独立尝试，读原结果");
  await choices.getByText("签署有效但已撤回授权", { exact: true }).click();
  await expect(comparison).toContainText("保留拒绝范围或原因");
});

test("事件治理表区分重复购买、空标识和退款", async ({ page }) => {
  await authenticate(page, "/knowledge/check.analytics.events.purchase-contract/1?release=64");
  const comparison = page.getByRole("figure", { name: "事件校验和报表记录数 · 模拟数据" });
  await expect(comparison).toContainText("实际唯一交易");
  const choices = comparison.getByRole("radiogroup");
  await choices.getByText("空标识待核", { exact: true }).click();
  await expect(comparison).toContainText("进入数据治理");
  await choices.getByText("合法退款", { exact: true }).click();
  await expect(comparison).toContainText("作为退款事实保留");
});

test("ERP 主数据预检能复核 BOM 分配与已下达历史", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.erp.master-data-operator-receipts/1?release=65");
  const preview = page.locator("#preview");
  await expect(preview).toContainText("5 项中 1 个未批准");
  await preview.getByRole("button", { name: "预检组织与 BOM 依赖", exact: true }).last().click();
  await expect(preview.getByRole("status")).toContainText("老工单能查原料与历史单位");
});

test("租户续期回执图和权益算例可在移动端读取", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await authenticate(page, "/knowledge/check.saas.entitlement-billing-fence/1?release=66");
  const figure = page.getByRole("img", { name: /租户 A 仅开通一次/ });
  await figure.scrollIntoViewIfNeeded();
  await expect(figure).toHaveJSProperty("naturalWidth", 1080);
  const comparison = page.getByRole("figure", { name: "按当前权限核对功能是否可用 · 模拟数据" });
  await comparison.getByRole("radiogroup").getByText("B 的旧付费回执", { exact: true }).click();
  await expect(comparison).toContainText("当前订阅或角色失效");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("SaaS 分段账单对照增席和重复计量", async ({ page }) => {
  await authenticate(page, "/knowledge/check.saas.seat-usage-invoice-replay/1?release=67");
  const comparison = page.getByRole("figure", { name: "同周期内席位及用量事件的分段金额 · 模拟数据" });
  const choices = comparison.getByRole("radiogroup");
  await choices.getByText("加席后构拟", { exact: true }).click();
  await expect(comparison).toContainText("合计 1439 元");
  await choices.getByText("重传同一用量事件", { exact: true }).click();
  await expect(comparison).toContainText("原计量提交已入账，只回读");
  await expect(comparison).toContainText("100 元");
});

test("业务助手从自然问句找新人系统并保留精确引用", async ({ page }) => {
  await authenticate(page, "/assistant");
  await page.getByLabel("业务问题", { exact: true }).fill("我想做一个新人增长系统，需要哪些业务功能？");
  await expect(page.getByLabel("业务关键词", { exact: true })).toHaveValue("");
  await page.getByRole("button", { name: /检索业务知识|分析业务问题/ }).click();
  await expect(page.getByRole("heading", { name: "知识检索结果" })).toBeVisible();
  await expect(page.locator('a[href*="module=module.marketing.new-users&release="]').first()).toBeVisible();
  await expect(page.locator('a[href*="module=module.marketing.invite&release="]').first()).toBeVisible();
  await expect(page.locator('a[href*="/knowledge/"][href*="?release="]').first()).toBeVisible();
});

test("计费问句能打开各个计费系统入口", async ({ page }) => {
  await authenticate(page, "/assistant");
  await page.getByLabel("业务问题", { exact: true }).fill("广告按点击计费和千次展示计费，报出 CPA 很高到底哪个指标扣钱？");
  await page.getByRole("button", { name: /检索业务知识|分析业务问题/ }).click();
  await expect(page.getByRole("heading", { name: "匹配的系统与研究包" })).toBeVisible();
  for (const method of ["cpc", "cpm", "cpa"]) {
    await expect(page.locator('a[href*="module=module.commercialization.' + method + '&release="]')).toBeVisible();
  }
});

test("店铺研究包对经营资格保留未知、适用及不适用", async ({ page }) => {
  await authenticate(page, "/map/ecommerce?module=module.ecommerce.store&release=53");
  await page.getByRole("button", { name: "导出系统知识包" }).click();
  const dialog = page.getByRole("dialog");
  const preview = dialog.getByRole("button", { name: "预览选集" });
  await preview.click();
  await expect(dialog.getByText("必要依赖的适用条件尚未确定。")).toBeVisible();
  await dialog.getByRole("radio", { name: "仅核对资料" }).check();
  await preview.click();
  await expect(dialog.getByRole("heading", { name: "选集预览" })).toBeVisible();
  await dialog.getByRole("radio", { name: "授予经营资格" }).check();
  const qualified = page.waitForResponse((response) => response.url().includes("/system-pack") && response.ok());
  await preview.click();
  const pack = await (await qualified).json();
  expect(pack.members).toEqual(expect.arrayContaining([expect.objectContaining({
    includedAsDependency: true,
    summary: expect.objectContaining({ ref: expect.objectContaining({ id: "cap.generic.audit", version: 2 }) }),
  })]));
});

test("全站矩阵可核对每个适用空栏及空白原因", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await authenticate(page, "/workbench?release=55");
  await page.getByRole("tab", { name: "模块完整性", exact: true }).click();
  const matrix = page.getByRole("region", { name: "业务模块完整性矩阵" });
  await expect(matrix).toContainText(/适用栏目为空的模块 \d+ 个/);
  const select = matrix.getByRole("combobox", { name: "按适用空白栏目筛选" });
  await select.click();
  await select.fill("案例为空");
  await select.press("Enter");
  await expect(matrix.getByTitle("案例为空", { exact: true })).toBeVisible();
  await matrix.getByLabel("查找模块").fill("module.discovery.query-intent");
  await matrix.getByRole("button", { name: /^核对/ }).click();
  await expect(matrix.locator("#module-completeness-detail")).toContainText("案例 · 必查栏目缺少可读引用");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("SaaS 混合计费按有效用量和席位实时复算", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await authenticate(page, "/knowledge/case.saas.hybrid-bill/1?release=38");
  const calculation = page.getByRole("figure", { name: "SaaS 混合计费试算 · 模拟数据" });
  const total = calculation.getByText("每月预计费用");
  const calls = calculation.getByRole("spinbutton", { name: "当月有效调用次数" });
  const seats = calculation.getByRole("spinbutton", { name: "企业付费席位数" });
  const price = calculation.getByRole("spinbutton", { name: "每席月费（元）" });
  await expect(total).toContainText("1,339.00");
  await calls.fill("10000");
  await expect(total).toContainText("1,299.00");
  await calls.fill("10003");
  await expect(total).toContainText("1,299.01");
  await seats.fill("0");
  await expect(total).toContainText("299.01");
  await price.clear();
  await expect(calculation.getByText("填写席位、单价和调用次数即可更新试算。")).toBeVisible();
  await expect(total).toHaveCount(0);
  await calculation.getByRole("button", { name: "恢复示例" }).press("Enter");
  await expect(total).toContainText("1,339.00");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("搜索运营总览可预览选集并下载带精确版本的 Markdown 和 JSON", async ({ page }) => {
  await authenticate(page, "/map/discovery?module=module.discovery.search-ops");
  await expect(page.getByRole("heading", { name: "搜索运营", exact: true, level: 1 })).toBeVisible();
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
  await systemArea(page, "功能与设计", "运营菜单");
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
  await page.getByRole("button", { name: "商家与店铺", exact: true }).click();
  await page.getByRole("link", { name: "查看领域百科" }).click();
  await expect(
    page.getByRole("heading", { name: "商家与店铺", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("link", { name: /店铺生命周期管理/ }),
  ).toBeVisible();
});

test("店铺资质审核可查场景和规则", async ({ page }) => {
  await authenticate(page, "/map/ecommerce?view=tree");
  await page.getByRole("textbox", { name: "搜索能力节点" }).fill("店铺资质审核");
  await page.getByRole("button", { name: "店铺资质审核", exact: true }).click();
  await page.getByRole("link", { name: "查看完整知识" }).click();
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
  await openOldHistory(page);
  await page.locator('.version-list').getByRole("link", { name: "卡片 v2", exact: true })
    .and(page.locator('a[href$="?release=1"]')).click();
  await expect(page).toHaveURL(/release=1$/);
  await page.getByText("开发者视图", { exact: true }).click();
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
  await page.getByText("探索发行 4", { exact: true }).click();
  await expect(page.getByText("建设缺口", { exact: true })).toBeVisible();
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(390);
  await expect(
    page.getByRole("button", { name: /开发者入驻.*待建设/ }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: /Webhook 事件交付.*项知识/ }),
  ).toBeVisible();
  await page.goto("/map/open-platform");
  await expect(
    page.getByRole("button", { name: /开发者入驻.*项知识/ }),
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
  await systemArea(page, "功能与设计", "运营菜单");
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
  await systemArea(page, "功能与设计", "运营菜单");
  await page.getByRole("link", { name: "用户运营 / 会员分群" }).click();
  await expect(
    page.getByRole("heading", { name: "会员分群快照与影响预览页" }),
  ).toBeVisible();
  await search(page, "开放平台接入全链路");
  await page.getByRole("link", { name: /开放平台接入全链路/ }).click();
  await expect(
    page.getByRole("heading", { name: /开放平台接入全链路/ }),
  ).toBeVisible();
  await expect(page.getByRole("button", { name: "范围变更要求重审", exact: true })).toBeVisible();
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

test("系统规划保存选型、保留历史修订并从真实发行导出", async ({ page }) => {
  await authenticate(page, "/plan");
  const latestProject = /\/api\/v1\/projects\/[^/?]+$/;
  const oldReadFetched = Promise.withResolvers<void>();
  const releaseOldRead = Promise.withResolvers<void>();
  await page.route(latestProject, async (route) => {
    const old = await route.fetch();
    oldReadFetched.resolve();
    await releaseOldRead.promise;
    await route.fulfill({ response: old });
  }, { times: 1 });
  const title = "构拟项目 · 导入治理 " + Date.now();
  await page.getByLabel("项目名称").fill(title);
  await page.getByLabel("建设目标").fill("让数据运营逐行恢复失败导入");
  await page.getByLabel("行业", { exact: true }).fill("企业服务");
  const systems = page.getByLabel("业务系统", { exact: true });
  await systems.fill("导入导出");
  await expect(page.getByRole("option", { name: /导入导出 · B 端通用能力/ })).toBeAttached();
  await systems.press("ArrowDown");
  await systems.press("Enter");
  await page.getByRole("button", { name: "创建项目", exact: true }).click();
  await expect(page.getByRole("heading", { name: title, exact: true })).toBeVisible();
  await oldReadFetched.promise;
  const current = page.url();
  await page.getByText("导入导出 · 待确认", { exact: true }).click();
  await expect(page.getByRole("link", { name: "打开系统总览与知识包" })).toHaveAttribute("href", /module=module\.b-end\.exchange&release=\d+/);
  await page.getByLabel("建设目标").fill("让数据运营先查回执，再恢复失败行");
  const saved = page.waitForResponse((response) => response.url().endsWith("/choices") && response.status() === 200);
  await page.getByRole("button", { name: "保存新修订" }).click();
  expect((await (await saved).json()).revision).toBe(2);
  await expect(page.locator("p").getByText("让数据运营先查回执，再恢复失败行", { exact: true })).toBeVisible();
  const stale = page.waitForResponse(latestProject);
  releaseOldRead.resolve();
  expect((await (await stale).json()).revision).toBe(1);
  await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))));
  await expect(page.locator("p").getByText("让数据运营先查回执，再恢复失败行", { exact: true })).toBeVisible();
  await page.goto(current + "&revision=1");
  await expect(page.locator("p").getByText("让数据运营逐行恢复失败导入", { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "保存新修订" })).toHaveCount(0);
  const download = page.waitForEvent("download");
  await page.getByRole("button", { name: "下载 JSON" }).click();
  const data = JSON.parse(readFileSync((await (await download).path())!, "utf8"));
  expect(data.revision).toBe(1);
  expect(data.use).toBe("RESEARCH");
  expect(data.systems[0].choice.module).toBe("module.b-end.exchange");
  expect(data.systems[0].overview.references).toEqual(expect.arrayContaining([
    expect.objectContaining({ ref: expect.objectContaining({ id: "ux.admin.import-recovery-desk", version: 1 }) }),
  ]));
  await page.setViewportSize({ width: 390, height: 900 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("知识工作台标识构拟导入回执", async ({ page }) => {
  await authenticate(page, "/workbench");
  await page.getByRole("tab", { name: "导入预览" }).click();
  await expect(page.getByText("构拟回执")).toBeVisible();
  await expect(page.getByText("IMPORTED_DRAFT").first()).toBeVisible();
});

test("订单中心聚合展示菜单、功能、状态流程和历史引用", async ({ page }) => {
  await authenticate(page, "/map/ecommerce");
  await page.getByRole("button", { name: /^订单中心.*项知识/ }).click();
  await page.getByRole("link", { name: "打开模块总览" }).click();
  await expect(
    page.getByRole("heading", { name: "订单中心", exact: true }),
  ).toBeVisible();
  await systemArea(page, "功能与设计", "系统功能清单");
  await expect(page.getByRole("columnheader", { name: "业务职责" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "运营菜单", exact: true })).toHaveCount(0);
  await systemArea(page, "研发参考", "上下游依赖");
  await expect(page.getByRole("heading", { name: "上下游依赖", exact: true })).toBeVisible();
  await expect(page.getByRole("link", { name: /账号|订单已关闭后收到成功支付/ }).first()).toBeVisible();
  await systemArea(page, "功能与设计", "运营菜单");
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
  await page.getByRole("button", { name: /^订单中心.*项知识/ }).click();
  await page.getByRole("link", { name: "打开模块总览" }).click();
  await expect(
    page.getByRole("heading", { name: "订单中心", exact: true }),
  ).toBeVisible();
  await systemArea(page, "流程与规则", "业务流程");
  await expect(page).toHaveURL(/systemTab=operations/);
  await expect(page.getByRole("heading", { name: "业务流程", exact: true })).toBeVisible();
  const flows = page.getByRole("combobox", { name: "选择业务流程" });
  await flows.fill("电商逆向全链路");
  await page.getByText(/电商逆向全链路/).last().click();
  await expect(page).toHaveURL(/systemAsset=flow\.commerce\.reverse-after-sale/);
  await page.getByRole("link", { name: "查看完整知识" }).click();
  await expect(
    page.getByRole("heading", { name: /电商逆向全链路/ }),
  ).toBeVisible();
  await expect(page.getByRole("button", { name: "券回补失败独立重试", exact: true })).toBeVisible();
  await page.goto("/map/ecommerce?module=module.ecommerce.order&release=2");
  await expect(
    page.getByRole("heading", { name: "订单中心", exact: true }),
  ).toBeVisible();
  await expect(page.getByRole("link", { name: /电商逆向全链路/ })).toHaveCount(
    0,
  );
  await page.goto("/map/ecommerce?module=module.ecommerce.order&release=2#module-FLOW");
  await expect(page.getByRole("heading", { name: "业务流程", exact: true })).toBeVisible();
});

test("商品模块可打开结构化表单，专题业务流程可切换", async ({ page }) => {
  await authenticate(page, "/map/ecommerce");
  await page.getByRole("button", { name: /^商品中心.*项知识/ }).click();
  await page.getByRole("link", { name: "打开模块总览" }).click();
  await expect(
    page.getByRole("heading", { name: "商品中心", exact: true }),
  ).toBeVisible();
  await systemArea(page, "功能与设计", "运营菜单");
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
    page.getByRole("button", { name: /优惠券从发布到核销及回补/ }),
  ).toBeVisible();
});

test("全景预览保留搜索和选中模块，并从总览返回原位", async ({ page }) => {
  await authenticate(page, "/map/marketing?release=9");
  const query = page.getByRole("textbox", { name: "搜索业务模块" });
  await query.fill("营销活动中心");
  await page.getByRole("button", { name: /^营销活动中心.*项知识/ }).click();
  const pane = page.getByRole("complementary", { name: "模块快速预览" });
  await expect(pane.getByText("D2 · 限定范围走查")).toBeVisible();
  await expect(pane.getByRole("link", { name: /运营菜单/ })).toBeVisible();
  await pane.getByRole("link", { name: "打开模块总览" }).click();
  await expect(page).toHaveURL(/module=module.marketing.campaign-center/);
  await page.getByRole("button", { name: "返回全景地图" }).click();
  await expect(query).toHaveValue("营销活动中心");
  await expect(pane.getByRole("heading", { name: "营销活动中心" })).toBeVisible();
});

test("流程从原文呈现泳道、异常、关联知识和受支持的状态迁移", async ({ page }) => {
  await authenticate(page, "/map/marketing?view=flow");
  await page.getByRole("button", { name: /权益履约.*权益中心/ }).click();
  const step = page.locator(".flow-step-detail");
  await expect(step).toContainText("权益发放、领取和核销");
  await expect(step.getByRole("link").first()).toHaveAttribute("href", /release=[1-9]\d*/);
  await page.getByText("跨系统泳道", { exact: true }).click();
  await expect(page.getByLabel("跨系统泳道，可横向滚动")).toBeVisible();
  await expect(page.locator(".lane-connectors path")).toHaveCount(7);
  await page.getByRole("button", { name: /抽奖活动生命周期/ }).click();
  await expect(page.getByText("当前缺少可确认的结构化步骤，保留流程原文。")).toBeVisible();
  await page.goto("/map/membership?view=flow");
  await page.getByText("状态流转", { exact: true }).click();
  await expect(page.getByLabel("状态流转图")).toContainText("确认撤销后释放");
});

test("R46 的词表监控可从原批次重放生效探针", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.search.lexicon-release-receipts/1?release=46");
  const prototype = page.getByRole("navigation", { name: "原型操作流程" });
  await prototype.getByRole("button", { name: "按索引比较" }).click();
  const canvas = page.locator(".prototype-canvas");
  await expect(canvas).toContainText("X-160 保留");
  await expect(canvas).toContainText("L18 / L17");
  await expect(canvas.getByRole("button", { name: "重放有效性探针" })).toBeVisible();
});

test("R47 在窄屏以同一订单比较包裹异常并回查售后", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await authenticate(page, "/knowledge/ux.consumer.order-parcel-service/1?release=47");
  const prototype = page.getByRole("navigation", { name: "原型操作流程" });
  await prototype.getByRole("button", { name: "查看 A 与 B 的差异" }).click();
  await expect(page.locator(".prototype-canvas")).toContainText("A 签收 / B 运输中");
  await prototype.getByRole("button", { name: "对照售后与积分" }).click();
  await expect(page.locator(".prototype-canvas")).toContainText("AS-201 / 积分待调整");
  const illustration = page.getByRole("img", { name: /实付与包裹进度在不同区域/ });
  await illustration.scrollIntoViewIfNeeded();
  await expect(illustration).toHaveJSProperty("naturalWidth", 1080);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("R48 在拼团运营预演中查看发布版本及退款说明", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.groupbuy.campaign-release-workbench/1?release=48");
  const prototype = page.getByRole("navigation", { name: "原型操作流程" });
  await prototype.getByRole("button", { name: "配置参与条件" }).click();
  await expect(page.locator(".prototype-canvas")).toContainText("3 人 / 每人 1 份 / 20 分钟");
  await prototype.getByRole("button", { name: "看用户条款与批准" }).click();
  await expect(page.locator(".prototype-canvas")).toContainText("失败后发起原路退款，到账另查");
  await expect(page.locator(".prototype-canvas")).toContainText("V3 / 预检通过");
  await page.goto("/knowledge/ux.groupbuy.participation-exception-desk/1?release=48");
  const illustration = page.getByRole("img", { name: /活动失败终态保留/ });
  await illustration.scrollIntoViewIfNeeded();
  await expect(illustration).toHaveJSProperty("naturalWidth", 1080);
  const comparison = page.getByRole("figure", { name: "三人成团失败的退款口径 · 模拟数据" });
  await comparison.getByText("已确认退款", { exact: true }).first().click();
  await expect(comparison.getByText("39 构拟人民币元", { exact: true })).toBeVisible();
  await expect(comparison.getByText("117 构拟人民币元", { exact: true })).toBeVisible();
  await page.goto("/map/marketing?view=flow&flow=flow.groupbuy.from-launch-to-refund%401&release=48");
  await page.getByText("状态流转", { exact: true }).click();
  const transitions = page.getByLabel("状态流转图");
  await expect(transitions).toContainText("截止前有效付款达到团人数");
  await expect(transitions).toContainText("截止前未达付款人数");
  await expect(transitions).toContainText("发现已付或晚到实付的参与单");
});

test("设计中心按系统切换功能、菜单与精确页面结构", async ({ page }) => {
  await authenticate(page, "/design?kind=MENU&module=module.membership.points&release=9");
  await expect(page.getByRole("heading", { name: "产品设计中心" })).toBeVisible();
  await page.getByRole("link", { name: "个人中心 / 积分明细" }).click();
  await expect(page.getByRole("heading", { name: "页面结构预览" })).toBeVisible();
  await expect(page).toHaveURL(/ux\.points\.consumer-wallet\/1\?release=9/);
  await page.goBack();
  await page.getByText("系统功能", { exact: true }).click();
  await page.getByRole("textbox", { name: "搜索设计知识" }).fill("积分");
  await page.getByRole("textbox", { name: "搜索设计知识" }).press("Enter");
  await expect(page.getByRole("heading", { name: "功能清单" })).toBeVisible();
  await expect(page.getByRole("link", { name: /订单积分计算与入账/ })).toBeVisible();
  await page.getByRole("radiogroup", { name: "设计知识类型" }).getByText("页面设计", { exact: true }).click();
  await expect(page.getByRole("radio", { name: "页面设计", exact: true })).toBeChecked();
  await page.getByRole("textbox", { name: "搜索设计知识" }).fill("订单列表");
  await page.getByRole("textbox", { name: "搜索设计知识" }).press("Enter");
  await page.getByRole("button", { name: /^订单列表/ }).click();
  const preview = page.getByRole("complementary", { name: "页面字段与交互预览" });
  await expect(preview.getByRole("heading", { name: "展示字段" })).toBeVisible();
  await expect(preview.getByRole("heading", { name: "筛选条件" })).toBeVisible();
  await expect(preview.getByRole("heading", { name: "页面操作" })).toBeVisible();
  await expect(preview.getByRole("link", { name: "查看完整页面规范" })).toHaveAttribute("href", /ux\.order\.list\/1\?release=9/);
});

test("只读账号可浏览页面并保持工作台和导出边界", async ({ page }) => {
  await page.goto("/map/ecommerce?module=module.ecommerce.order&release=9");
  await page.getByLabel("账号", { exact: true }).fill("reader");
  await page.getByLabel("密码", { exact: true }).fill(env.BIZATLAS_READER_PASSWORD);
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await expect(page.getByRole("heading", { name: "订单中心", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "导出系统知识包" })).toHaveCount(0);
  await page.goto("/workbench");
  await expect(page.getByText("当前账号没有工作台访问权限")).toBeVisible();
});

test("搜推广告支持角色阅读、模拟漏斗、真实流程及旧版对照", async ({ page }) => {
  const article = "/knowledge/flow.discovery.search-reco-ad-delivery";
  await authenticate(page, article);
  await expect(page.getByRole("heading", { name: "一分钟读懂" })).toBeVisible();
  await page.getByText("读懂本文术语", { exact: true }).click();
  await expect(page.locator("#reading .reader-terms")).toBeVisible();
  await page.locator("#audiences").getByText("运营", { exact: true }).click();
  await expect(page.getByRole("heading", { name: "运营视角" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "产品视角" })).toHaveCount(0);
  await expect(page.locator("#example")).toContainText("转化漏斗 · 模拟数据");
  await expect(page.locator("#example")).toContainText("10,000");
  await expect(page.getByRole("list", { name: "业务流程步骤" })).toBeVisible();
  await page.locator("#content").getByText("跨系统泳道", { exact: true }).click();
  await expect(page.getByLabel("跨系统泳道，可横向滚动")).toBeVisible();
  await expect(page.getByRole("heading", { name: "待核验与知识缺口" })).toBeVisible();
  await page.goto(article + "/1?release=9");
  await expect(page.locator(".context-band")).toContainText("广告单元");
  await expect(page.getByRole("heading", { name: "一分钟读懂" })).toHaveCount(0);
});

test("不同知识类型采用任务导向的阅读布局", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.generic.list");
  for (const [id, title] of [
    ["cap.inventory.availability", "能力目标与边界"],
    ["scn.search.zero-result-investigation", "业务情境与处理过程"],
    ["fn.points.reserve-and-settle", "功能操作与结果"],
    ["rule.ads.effective-serving", "业务判断与边界"],
    ["flow.coupon.lifecycle", "业务流程与协作"],
    ["ux.generic.list", "页面规范与继承"],
    ["metric.ads.attributed-conversion", "指标口径"],
    ["model.discovery.delivery-event", "业务对象与约束"],
    ["access.ads.account-approval", "角色与操作权限"],
    ["tech.ads.event-reconciliation", "技术方案与取舍"],
    ["check.order.pickup-vs-cancel", "验收检查清单"],
    ["case.ads.edited-asset-review", "案例背景与观察"],
  ]) {
    await page.goto("/knowledge/" + id);
    await expect(page.locator("#content").getByRole("heading", { name: title, exact: true })).toBeVisible();
    await expect(page.getByRole("heading", { name: "一分钟读懂" })).toBeVisible();
  }
});

test("开放平台授权和回调可从角色菜单进入精确页面设计", async ({ page }) => {
  await authenticate(page, "/map/open-platform?module=module.open-platform.authorization&release=11");
  await systemArea(page, "功能与设计", "运营菜单");
  const merchant = page.getByRole("link", { name: "应用管理 / 授权范围与回执" });
  await expect(merchant).toHaveAttribute("href", /ux\.integration\.access-requests\/1\?release=11$/);
  await merchant.click();
  await expect(page.getByRole("heading", { name: "页面结构预览" })).toBeVisible();
  await expect(page.locator("#preview")).toContainText("申请与生效范围");
  await page.goto("/knowledge/ux.integration.event-log/1?release=11");
  await expect(page.locator("#preview")).toContainText("投递结果");
  await expect(page.locator("#preview")).toContainText("业务处理结果");
  await page.goto("/knowledge/ux.integration.event-log/1?release=10");
  await expect(page.getByRole("heading", { name: "订阅交付与对账日志页", exact: true })).toBeVisible();
  await expect(page.locator("#preview")).toHaveCount(0);
});

test("营销运营可逐步说明活动审批、发放异常和成本复盘", async ({ page }) => {
  await authenticate(page, "/map/marketing?view=flow&release=12");
  const panel = page.getByRole("region", { name: "当前步骤详情" });
  await expect(panel.getByRole("heading", { name: "活动版本审批" })).toBeVisible();
  await expect(panel).toContainText("初始预算 800 元");
  await expect(panel).toContainText("重新核验审批");
  await expect(panel.getByRole("button", { name: "上一步" })).toBeDisabled();
  await panel.getByRole("button", { name: "下一步" }).click();
  await expect(panel).toContainText("最后一份只能归一个成功意图");
  await page.getByRole("button", { name: /资格确认.*用户与风控/ }).click();
  await expect(panel).toContainText("分群快照");
  await page.getByRole("button", { name: /权益履约.*权益中心/ }).click();
  await expect(panel).toContainText("按原意图查到券实例");
  await panel.getByRole("button", { name: "下一步" }).click();
  await expect(panel).toContainText("核销率 70%");
  await expect(panel.getByRole("button", { name: "下一步" })).toBeDisabled();
  await page.getByText("横向流程", { exact: true }).click();
  await expect(page.locator(".flow-graph-panel.is-horizontal")).toBeVisible();
  await expect.poll(() => page.getByRole("list", { name: "业务流程步骤" }).evaluate((rail) => rail.scrollLeft))
    .toBeGreaterThan(0);
  await page.goto("/map/marketing?view=flow&release=11");
  await expect(panel.getByRole("heading", { name: "活动版本审批" })).toBeVisible();
  await expect(panel.getByText("模拟案例", { exact: true })).toHaveCount(0);
});

test("优惠券手册支持产品配置与研发验收的独立阅读路径", async ({ page }) => {
  await authenticate(page, "/map/marketing?module=module.marketing.coupon&release=12");
  await page.getByText(/运营手册与学习指南/).click();
  const guide = page.getByRole("region", { name: "业务手册" });
  await expect(guide).toContainText("优惠券系统业务手册");
  await guide.getByText("做产品", { exact: true }).click();
  await expect(guide).toContainText("刚好达标");
  await expect(guide.getByRole("heading", { name: "锁定、退款和可追溯设计" })).toHaveCount(0);
  await guide.getByRole("button", { name: "从满减试算到退款回补" }).click();
  await expect(page).toHaveURL(/guide=coupon-practice/);
  await guide.getByText("建系统", { exact: true }).click();
  await expect(guide).toContainText("没有生成第二张可用券");
  await expect(guide.getByRole("link", { name: "按订单恢复优惠券可用状态" })).toHaveAttribute("href", /fn\.coupon\.restore\/1\?release=12$/);
});

test("抽奖运营可区分超时、发放失败与领取率分母", async ({ page }) => {
  await authenticate(page, "/map/marketing?module=module.marketing.draw&release=13");
  await page.getByText(/运营手册与学习指南/).click();
  const guide = page.getByRole("region", { name: "业务手册" });
  await expect(guide.getByRole("heading", { name: "抽奖活动配置与风险治理" })).toBeVisible();
  await guide.getByText("学业务", { exact: true }).click();
  await expect(guide).toContainText("客服先按原参与号查询");
  await expect(guide).toContainText("30÷50＝60%");
  await expect(guide.getByRole("link", { name: "抽奖权益发放异常队列" })).toHaveAttribute("href", /release=13$/);
});

test("CPS 退款走查可定位原结算与单笔跨期冲减", async ({ page }) => {
  await authenticate(page, "/map/commercialization?module=module.commercialization.cps&release=13");
  await page.getByText(/运营手册与学习指南/).click();
  const guide = page.getByRole("region", { name: "业务手册" });
  await guide.getByText("建系统", { exact: true }).click();
  await expect(guide).toContainText("同一退款标识重放两次");
  await expect(guide).toContainText("5 元佣金冲减");
  await page.goto("/map/commercialization?view=flow&flow=flow.commercial.billing-settlement@1&release=13");
  await page.getByRole("button", { name: /结算、分佣与跨期冲减.*合作方结算/ }).click();
  const panel = page.getByRole("region", { name: "当前步骤详情" });
  await expect(panel).toContainText("重复事件不能多冲减");
  await expect(panel.getByRole("link", { name: "审核并确认跨期冲减明细" })).toHaveAttribute("href", /release=13$/);
});

test("统一排版、键盘焦点与历史发行对比保持可用", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.shop.list");
  const title = page.getByRole("heading", { level: 1 });
  await expect(title).toHaveCSS("font-size", "28px");
  await expect(title).toHaveCSS("font-weight", "600");
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(title).toHaveCSS("font-size", "26px");
  await openOldHistory(page);
  const compare = page.getByRole("button", { name: "对比原始字段" });
  await page.keyboard.press("Tab");
  await compare.focus();
  await expect(compare).toHaveCSS("outline-style", "solid");
  await page.keyboard.press("Enter");
  const baseVersion = page.getByRole("combobox", { name: "基准版本" });
  await expect(baseVersion).toBeVisible();
  await baseVersion.press("Enter");
  const otherRelease = page.getByRole("option", { name: /发行 #1$/, includeHidden: false }).first();
  await expect(otherRelease).toBeAttached();
  const diff = page.waitForResponse((response) =>
    response.url().includes("/diff?") && new URL(response.url()).searchParams.get("baseRelease") === "1");
  await otherRelease.click();
  expect((await diff).ok()).toBeTruthy();
});

async function openOldHistory(page: Page) {
  const history = page.locator(".version-list");
  const oldest = history.getByText("探索发行 #1", { exact: true });
  await expect(history.getByRole("link").first()).toBeAttached();
  const more = page.getByRole("button", { name: "加载更早发行" });
  while (!(await oldest.isVisible())) {
    const next = page.waitForResponse((response) => response.url().includes("/versions?cursor="));
    await more.click();
    expect((await next).ok()).toBeTruthy();
    await expect(page.getByRole("button", { name: "正在加载" })).toHaveCount(0);
  }
}

test("生产构建不会展示或提供设计系统入口", async ({ page }) => {
  test.skip(process.env.BIZATLAS_DEV_GALLERY === "1", "仅用于生产预览");
  await authenticate(page, "/dev/design-system");
  await expect(page.getByText("未找到此页面", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "账号菜单" }).click();
  await expect(page.getByRole("link", { name: "设计系统", exact: true })).toHaveCount(0);
});

test("开发设计系统展示真实组件及知识版本", async ({ page }) => {
  test.skip(process.env.BIZATLAS_DEV_GALLERY !== "1", "需运行 Vite 开发服务");
  await authenticate(page, "/dev/design-system");
  await expect(page.getByRole("heading", { name: "BizAtlas Design System" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "字体与排版" })).toBeVisible();
  const evidence = process.env.BIZATLAS_DESIGN_SCREENSHOTS;
  if (evidence) await page.screenshot({ path: evidence + "/gallery-1440-tokens.png", fullPage: true });
  await page.getByRole("tab", { name: "基础组件" }).click();
  const trigger = page.getByRole("button", { name: "打开对话框" });
  await trigger.focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog", { name: "操作确认" })).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog", { name: "操作确认" })).toBeHidden();
  await expect(trigger).toBeFocused();
  const drawerTrigger = page.getByRole("button", { name: "打开抽屉" });
  await drawerTrigger.focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog", { name: "详情抽屉" })).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog", { name: "详情抽屉" })).toBeHidden();
  await expect(drawerTrigger).toBeFocused();
  await expect(page.getByRole("button", { name: "禁用状态" })).toBeDisabled();
  await expect(page.getByLabel("必填校验")).toHaveAttribute("aria-invalid", "true");
  if (evidence) await page.screenshot({ path: evidence + "/gallery-1440-components.png", fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole("tab", { name: "知识组件" }).click();
  await expect(page.getByRole("heading", { name: "页面结构预览" })).toBeVisible();
  await expect(page.getByRole("region", { name: "当前步骤详情" })).toContainText("活动版本审批");
  await page.getByText("跨系统泳道", { exact: true }).click();
  await expect(page.getByLabel("跨系统泳道，可横向滚动")).toBeVisible();
  await expect(page.getByRole("link", { name: /个人中心.*积分明细/ })).toBeVisible();
  await expect(page.getByRole("radiogroup", { name: "券预算如何变化" })).toBeVisible();
  const original = page.getByRole("img", { name: /四个框对比授权/ });
  await original.scrollIntoViewIfNeeded();
  await expect.poll(() => original.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
  await expect(page.getByRole("link", { name: "阅读此精确版本" })).toHaveAttribute("href", /\/knowledge\/.+\/\d+\?release=\d+/);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
  if (evidence) await page.screenshot({ path: evidence + "/gallery-390-knowledge.png", fullPage: true });
  await page.getByRole("tab", { name: "页面模板" }).click();
  await expect(page.getByRole("link", { name: "系统总览", exact: true })).toBeVisible();
});

test("账户联系方式原型说明验证、冲突和恢复，并保留旧发行页面", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.account.identity-detail");
  const preview = page.locator("#preview");
  await expect(preview).toHaveCount(1);
  const steps = preview.getByRole("navigation", { name: "原型操作流程" });
  await steps.getByRole("button", { name: "填写新邮箱", exact: true }).click();
  await preview.getByRole("button", { name: "提交并验证新邮箱", exact: true }).click();
  await expect(preview.getByRole("status")).toContainText("原邮箱仍可登录");
  await preview.getByRole("tab", { name: "展示字段", exact: true }).click();
  await expect(preview.getByRole("region", { name: "展示字段", exact: true })).toContainText("不能替代当前身份验证");
  await preview.getByRole("tab", { name: "状态演示", exact: true }).click();
  await preview.getByRole("button", { name: "原验证方式不可用", exact: true }).click();
  await expect(preview).toContainText("转到账户恢复页面");
  await page.setViewportSize({ width: 390, height: 900 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
  await page.goto("/knowledge/ux.account.identity-detail/1?release=13");
  await expect(page.getByText("安全更换账户联系方式", { exact: true })).toBeVisible();
  await expect(preview).toHaveCount(0);
});

test("虚拟交付流程的售后节点说明退款范围并链接精确页面", async ({ page }) => {
  await authenticate(page, "/knowledge/flow.commerce.digital-rights-reconciliation");
  await page.getByRole("button", { name: /核对退款范围/ }).click();
  const detail = page.getByRole("region", { name: "当前步骤详情" });
  await expect(detail).toContainText("了解权益是否已消耗");
  await expect(detail).toContainText("信息不足时保留申请");
  await expect(detail.getByRole("link", { name: /售后受理与验收详情/ })).toHaveAttribute("href", /\/knowledge\/ux\.aftersale\.case-detail\/1\?release=\d+/);
  await page.getByText("跨系统泳道", { exact: true }).click();
  await expect(page.getByLabel("跨系统泳道，可横向滚动")).toBeVisible();
});

test("可从发行解读检索到精确账户页面，并在系统总览读到相同摘要", async ({ page }) => {
  await authenticate(page);
  await page.goto("/search?q=" + encodeURIComponent("待确认联系地址") + "&release=18");
  const result = page.getByRole("link", { name: /^账户联系方式变更页面/ });
  await expect(result).toHaveAttribute("href", "/knowledge/ux.account.identity-detail/2?release=18");
  await expect(result).toContainText("新邮箱能收信只能证明地址可达");
  await page.goto("/map/membership?module=module.membership.account&release=18");
  await systemArea(page, "功能与设计", "页面设计参考");
  const references = page.getByRole("combobox", { name: "选择页面设计参考" });
  if (await references.isVisible()) {
    await references.fill("账户联系方式变更页面");
    await page.getByText("账户联系方式变更页面", { exact: true }).last().click();
  }
  await expect(page.getByText(/新邮箱能收信只能证明地址可达/).first()).toBeVisible();
  await page.setViewportSize({ width: 390, height: 900 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("授权研究包下载与优惠券详情使用同一流程讲解", async ({ page }) => {
  await authenticate(page, "/map/marketing?module=module.marketing.coupon");
  await page.getByRole("button", { name: "导出系统知识包" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByRole("button", { name: "预览选集" }).click();
  await expect(dialog.getByRole("heading", { name: "选集预览" })).toBeVisible();
  const json = page.waitForEvent("download");
  await dialog.getByRole("button", { name: "下载 JSON" }).click();
  const bundle = JSON.parse(readFileSync((await (await json).path())!, "utf8"));
  const coupon = bundle.members.find((item: { summary: { ref: { id: string } } }) => item.summary.ref.id === "flow.coupon.lifecycle");
  expect(coupon.detail.flowView.steps).toHaveLength(5);
  expect(coupon.detail.flowView.steps.every((step: { guide?: { why?: string } }) => step.guide?.why)).toBe(true);
  const markdown = page.waitForEvent("download");
  await dialog.getByRole("button", { name: "下载 Markdown" }).click();
  const text = readFileSync((await (await markdown).path())!, "utf8");
  expect(text).toContain(coupon.detail.flowView.steps[0].guide.why);
});

test("优惠券预算演示可切换、对照和打开授权原图", async ({ page }) => {
  const path = "/knowledge/model.coupon.funding-receipt/1";
  await authenticate(page, path + "?release=23");
  const comparison = page.locator(".reader-comparison");
  const stages = comparison.getByRole("radiogroup", { name: "券预算如何变化" });
  await expect(comparison.getByText("300 元", { exact: true })).toBeVisible();
  await stages.getByText("B 部分退款", { exact: true }).click();
  await expect(comparison.getByText("282 元", { exact: true })).toBeVisible();
  await expect(comparison.getByText("18 元", { exact: true })).toBeVisible();
  await comparison.getByText("对照全部阶段").click();
  await expect(comparison.getByRole("row", { name: "A 支付失败 270 0 30" })).toBeVisible();
  const image = page.locator(".reader-illustration img");
  await image.scrollIntoViewIfNeeded();
  await expect.poll(() => image.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
  const popup = page.waitForEvent("popup");
  await page.getByRole("link", { name: "查看大图 · 券预算的占用、核销与冲回" }).click();
  await expect(await popup).toHaveURL(/illustration\?workspace=.*release=23/);
  await page.setViewportSize({ width: 390, height: 900 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("在 CRM 专题可走查销售手册、授权流程和原型，旧发行保留原范围", async ({ page }) => {
  await authenticate(page, "/map");
  await page.getByRole("link", { name: /CRM 客户管理/ }).first().click();
  await expect(page).toHaveURL(/\/map\/crm/);
  await page.goto("/map/crm?module=module.crm.leads&release=24");
  await expect(page.getByRole("heading", { name: "销售线索与跟进", exact: true })).toBeVisible();
  await page.getByText(/运营手册与学习指南/).click();
  const handbook = page.getByRole("region", { name: "业务手册" });
  await expect(handbook.getByRole("heading", { name: "销售如何把线索办到商机确认" })).toBeVisible();
  await handbook.getByRole("link", { name: "CRM 客户档案去重复核台" }).click();
  await expect(page).toHaveURL(/ux\.crm\.identity-review\/1\?release=24/);
  await page.getByRole("button", { name: "确认归并影响" }).click();
  await page.getByRole("button", { name: "提交归并审核" }).click();
  await expect(page.getByText("样例已受理，待审批")).toBeVisible();
  await page.goto("/map?release=23");
  await expect(page.getByRole("link", { name: /CRM 客户管理/ })).toHaveCount(0);
  await page.getByRole("link", { name: /电商交易/ }).last().click();
  await expect(page).toHaveURL(/\/map\/ecommerce\?release=23/);
});

test("CRM 转化漏斗和客户模型来自固定发行的构拟案例", async ({ page }) => {
  await authenticate(page, "/knowledge/metric.crm.qualification-cohort/1?release=24");
  const funnel = page.locator(".reader-funnel");
  await expect(funnel.getByRole("meter", { name: "合格" })).toHaveAttribute("value", "20");
  await expect(funnel.getByRole("meter", { name: "已确认商机" })).toHaveAttribute("value", "16");
  await page.goto("/knowledge/model.crm.customer-lead-deal/1?release=24");
  const image = page.locator(".reader-illustration img");
  await page.setViewportSize({ width: 390, height: 900 });
  await image.scrollIntoViewIfNeeded();
  await expect.poll(() => image.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
  await expect(page.getByText("③ 商机回执", { exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("系统总览在窄屏保留全部导航、真实图表与空分类", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 900 });
  await authenticate(page, "/map/analytics?module=module.analytics.funnel&release=26");
  const title = page.getByRole("heading", { name: "路径漏斗与转化诊断", level: 1 });
  await expect(title).toBeVisible();
  const stats = page.getByRole("region", { name: "知识资产概览" });
  await expect(stats).toContainText("10 项可读知识");
  await expect(page.getByRole("region", { name: "业务手册" })).toBeHidden();
  for (const name of ["业务概览", "业务能力", "业务场景", "功能与设计", "流程与规则", "研发参考", "知识缺口"]) {
    const tab = page.getByRole("tab", { name, exact: true });
    await tab.scrollIntoViewIfNeeded();
    const bounds = await tab.boundingBox();
    expect(bounds?.x).toBeGreaterThanOrEqual(0);
    expect((bounds?.x ?? 0) + (bounds?.width ?? 0)).toBeLessThanOrEqual(390);
  }
  await systemArea(page, "流程与规则", "数据指标");
  await expect(page.getByRole("meter", { name: "付款完成" })).toHaveAttribute("value", "96");
  await page.reload();
  await expect(page.getByRole("tab", { name: /^数据指标/ })).toHaveAttribute("aria-selected", "true");
  await systemArea(page, "研发参考", "权限参考");
  await expect(page.getByText("此分类待建设。", { exact: true })).toBeVisible();
  await systemArea(page, "知识缺口");
  await expect(page.getByText(/跨设备身份、实时与离线对账/)).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});


test("发行 27 的导入恢复案例、原型及发行 26 隔离", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.admin.import-recovery-desk/1?release=27");
  await expect(page.getByRole("heading", { name: "导入失败恢复工作台", exact: true })).toBeVisible();
  await expect(page.getByRole("figure", { name: /原始回执与修订的处理范围/ })).toBeVisible();
  await expect(page.getByRole("button", { name: "回查原结果", exact: true })).toBeVisible();
  await page.getByRole("button", { name: "预览修订范围", exact: true }).click();
  await expect(page.getByRole("button", { name: "预览本次修订", exact: true })).toBeVisible();
  await page.goto("/knowledge/ux.admin.import-recovery-desk/1?release=26");
  await expect(page.getByText(/知识、发行或目录不存在|当前不可读/).first()).toBeVisible();
});


test("发行 28 的 WMS 图表及 ERP 业务手册可从真实知识打开", async ({ page }) => {
  await authenticate(page, "/knowledge/flow.wms.inbound-handoffs/1?release=28");
  const diagram = page.getByRole("img", { name: /实收 96 件/ });
  await diagram.scrollIntoViewIfNeeded();
  await expect(diagram).toBeVisible();
  await expect.poll(() => diagram.evaluate((image: HTMLImageElement) => image.naturalWidth)).toBeGreaterThan(1000);
  await page.goto("/map/erp?module=module.erp.procure-pay&release=28");
  await page.getByText(/运营手册与学习指南/).click();
  await expect(page.getByRole("region", { name: "业务手册" })).toContainText("应付岗位怎样完成三单匹配");
  await systemArea(page, "功能与设计", "运营菜单");
  const menus = page.locator("#module-menus");
  await menus.getByRole("link", { name: /应付账款.*匹配差异/ }).click();
  await expect(page).toHaveURL(/ux\.erp\.invoice-match-review\/1\?release=28/);
  await expect(page.getByRole("heading", { name: "页面结构预览" })).toBeVisible();
});

test("按目标推荐系统并显示与排除范围冲突的精确依赖", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await authenticate(page, "/plan");
  await page.getByLabel("建设目标").fill("采购应付三单匹配，排除仓库收货");
  await page.getByRole("button", { name: "分析目标并推荐系统" }).click();
  const region = page.getByRole("region", { name: "系统推荐结果" });
  await expect(region).toContainText("与排除范围冲突");
  await expect(region.getByRole("link", { name: /收货/ }).last()).toHaveAttribute("href", /release=\d+/);
  await region.getByText(/采购收货与应付匹配 · 命中/).click();
  await region.getByRole("button", { name: "采纳采购收货与应付匹配" }).click();
  await expect(page.getByText(/选型决定 · 采购收货与应付匹配/)).toBeVisible();
  await page.getByLabel("建设目标").fill("仓库收货");
  await expect(region).toBeHidden();
});

test("建设批次可用持久化链接恢复并逐项显示状态", async ({ page }) => {
  await authenticate(page, "/manage/tasks");
  const topic = page.getByRole("combobox", { name: "批次专题" });
  await topic.fill("搜索推荐广告");
  await expect(page.getByRole("option", { name: "搜索推荐广告", exact: true })).toBeAttached();
  await topic.press("ArrowDown");
  await topic.press("Enter");
  await page.getByText(/发行 \d+ 的目录缺口/).click();
  await page.getByText("模块类型覆盖", { exact: true }).click();
  const coverage = page.getByText(/^查询理解 · 无直接引用 /);
  await expect(coverage).toBeVisible();
  const labels = (await coverage.innerText()).replace("查询理解 · 无直接引用 ", "").split("、");
  const titles = labels.map((label) => "查询理解 · " + label);
  await page.getByRole("button", { name: "加入查询理解缺项", exact: true }).click();
  if (titles.length === 1) {
    const validationTitle = "查询理解 · 验收报告";
    await page.getByLabel("知识标题 2", { exact: true }).fill(validationTitle);
    const kind = page.getByRole("combobox", { name: /知识类型 2$/ });
    await kind.fill("验证场景");
    await expect(page.getByRole("option", { name: "验证场景", exact: true })).toBeAttached();
    await kind.press("ArrowDown");
    await kind.press("Enter");
    titles.push(validationTitle);
  }
  for (const [index, title] of titles.entries()) {
    await expect(page.getByLabel("知识标题 " + (index + 1), { exact: true })).toHaveValue(title);
  }
  const response = page.waitForResponse((reply) => reply.url().endsWith("/manage/content-tasks/batches") && reply.request().method() === "POST");
  await page.getByRole("button", { name: "登记批次", exact: true }).click();
  const saved = await response;
  expect(saved.status()).toBe(200);
  const tasks = await saved.json();
  const region = page.getByRole("region", { name: "批次进度" });
  expect(tasks.map(({ title }: { title: string }) => title)).toEqual(titles);
  await expect(region).toContainText(titles[0]);
  await expect(region).toContainText("已生成 0 / " + tasks.length);
  await expect(region.getByRole("button", { name: "生成剩余草稿" })).toBeDisabled();
  await page.reload();
  for (const title of titles) {
    await expect(region).toContainText(title);
  }
});


test("发行 29 的 SCM 在途台、SRM 类目资格和 OA 审批原型可直接打开", async ({ page }) => {
  await authenticate(page, "/map/scm?module=module.scm.transfer&release=29");
  await page.getByText(/运营手册与学习指南/).click();
  await expect(page.getByRole("region", { name: "业务手册" })).toContainText("调拨协调员如何核对发运与在途差异");
  await page.goto("/knowledge/flow.srm.qualification-handoffs/1?release=29");
  await expect(page.getByRole("figure", { name: "构拟资格范围矩阵 · 模拟数据" })).toBeVisible();
  await page.goto("/knowledge/ux.oa.expense-approval-desk/1?release=29");
  await expect(page.getByRole("heading", { name: "页面结构预览" })).toBeVisible();
  await expect(page.getByText("授权范围与到期", { exact: true }).first()).toBeVisible();
  await page.goto("/map?release=28");
  await expect(page.getByRole("link", { name: /SRM 供应商管理/ })).toHaveCount(0);
});

test("完整性矩阵显示历史空白、当前登记深度和不适用原因", async ({ page }) => {
  await authenticate(page, "/workbench?release=39");
  await page.getByRole("tab", { name: "模块完整性", exact: true }).click();
  const matrix = page.getByRole("region", { name: "业务模块完整性矩阵" });
  await expect(page.getByText("可交互设计原型", { exact: true })).toBeHidden();
  const filter = matrix.getByRole("textbox", { name: "查找模块" });
  await filter.fill("注册登录");
  const onboarding = matrix.getByRole("row", { name: /注册登录/ });
  await expect(onboarding).toContainText("基础知识");
  await onboarding.getByRole("button", { name: "核对注册登录" }).press("Enter");
  const details = matrix.getByRole("region", { name: "注册登录栏目核对" });
  await expect(details).toBeFocused();
  await expect(details).toContainText("场景 · 关联知识未编入模块");
  await expect(details.getByRole("link", { name: "更换账户登录邮箱" })).toHaveAttribute("href", /scn\.account\.change-email\/1\?release=39/);
  await filter.fill("module.b-end.list");
  await matrix.getByRole("row").last().getByRole("button", { name: /^核对/ }).press("Enter");
  await expect(matrix.getByText("此模块提供跨业务页面模式。菜单和终端入口由采用它的具体系统维护。")).toBeVisible();

  await page.goto("/workbench?release=40");
  await page.getByRole("tab", { name: "模块完整性", exact: true }).click();
  await filter.fill("注册登录");
  await expect(onboarding).toContainText("可参考系统建设");
  const link = onboarding.getByRole("link", { name: "注册登录" });
  await expect(link).toHaveAttribute("href", /module=module.membership.onboarding&release=40/);
  await page.setViewportSize({ width: 390, height: 844 });
  const table = matrix.getByRole("region", { name: "模块各栏目内容、深度与待建节点" });
  await table.evaluate(element => { element.scrollLeft = element.scrollWidth; });
  const tableBox = await table.boundingBox();
  const linkBox = await link.boundingBox();
  expect(linkBox!.x).toBeGreaterThanOrEqual(tableBox!.x);
  expect(linkBox!.x + linkBox!.width).toBeLessThanOrEqual(tableBox!.x + tableBox!.width);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("R40 注册示意、登录原型和会话流转仍按精确发行开放", async ({ page }) => {
  await authenticate(page, "/knowledge/cap.account.self-register/1?release=40");
  const image = page.getByRole("img", { name: /从注册申请、身份验证到账号创建和会话/ });
  await image.scrollIntoViewIfNeeded();
  await expect.poll(() => image.evaluate((item: HTMLImageElement) => item.naturalWidth)).toBeGreaterThan(0);
  const comparison = page.getByRole("figure", { name: "三个独立观察指标 · 模拟数据" });
  await comparison.getByText("对照全部阶段").click();
  await expect(comparison.getByRole("row", { name: /注册转化/ })).toContainText("60");
  await page.goto("/knowledge/ux.account.login-entry/1?release=40");
  const preview = page.locator("#preview");
  await preview.getByRole("navigation", { name: "原型操作流程" }).getByRole("button", { name: "完成新设备补充验证" }).click();
  await preview.getByRole("button", { name: "完成新设备补充验证", exact: true }).last().click();
  await expect(preview.getByRole("status")).toContainText("给出可操作和受限范围");
  await page.goto("/knowledge/flow.account.register-to-session/1?release=40");
  await page.getByText("跨系统泳道", { exact: true }).click();
  await expect(page.getByLabel("跨系统泳道，可横向滚动")).toBeVisible();
});

test("R41 临时授权示意、决策表及工作流恢复原型可操作", async ({ page }) => {
  await authenticate(page, "/knowledge/cap.operation.role-permissions/1?release=41");
  const image = page.getByRole("img", { name: /授权范围预检、批准、实际生效和期满回收/ });
  await image.scrollIntoViewIfNeeded();
  await expect.poll(() => image.evaluate((item: HTMLImageElement) => item.naturalWidth)).toBeGreaterThan(0);
  const comparison = page.getByRole("figure", { name: "区域代班的构拟权限决策 · 模拟数据" });
  await comparison.getByRole("radiogroup").getByText("代班到期", { exact: true }).click();
  await expect(comparison).toContainText("停止代班授予");
  await page.goto("/knowledge/ux.operation.workflow.workspace/1?release=41");
  const preview = page.locator("#preview");
  await expect(preview.getByRole("navigation", { name: "原型操作流程" })).toBeVisible();
  await preview.getByRole("tab", { name: "状态演示" }).click();
  await preview.getByRole("button", { name: "授权、版本或回执待确认" }).click();
  await expect(preview).toContainText("历史实例按旧规则继续");
  await page.goto("/knowledge/flow.operation.workflow.lifecycle/1?release=41");
  await page.getByText("跨系统泳道", { exact: true }).click();
  await expect(page.getByLabel("跨系统泳道，可横向滚动")).toBeVisible();
});

test("R42 ERP 全景编入原采购参考，并呈现物料组织投用原型与计算对照", async ({ page }) => {
  const map = "/map/erp?module=module.erp.operating-map";
  await authenticate(page, map + "&release=41");
  await systemArea(page, "功能与设计", "系统功能清单");
  await expect(page.getByRole("tab", { name: /^系统功能清单\s*0$/ })).toHaveAttribute("aria-selected", "true");
  await page.goto(map + "&release=42");
  await systemArea(page, "功能与设计", "系统功能清单");
  await expect(page.getByRole("link", { name: /预览采购、收货和发票差异/ })).toHaveAttribute("href", /versions|\/1\?release=42/);
  await page.goto("/knowledge/ux.module-assembly.master-effective.review/1?release=42");
  const preview = page.locator("#preview");
  await expect(preview.getByRole("navigation", { name: "原型操作流程" })).toBeVisible();
  await page.goto("/knowledge/cap.module-assembly.master-effective/1?release=42");
  const comparison = page.getByRole("figure", { name: "同一采购量在旧版和新版的读数 · 模拟数据" });
  await comparison.getByRole("radiogroup").getByText("5箱预计库存件数", { exact: true }).click();
  await expect(comparison).toContainText("60 件");
  await expect(comparison).toContainText("50 件");
});

test("R68 和 R69 的交接原型按发行可用，旧发行继续保留原范围", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.hrm.transition-desk/1?release=68");
  const preview = page.locator("#preview");
  await expect(preview.getByRole("navigation", { name: "原型操作流程" })).toBeVisible();
  await preview.getByRole("navigation", { name: "原型操作流程" })
    .getByRole("button", { name: "核对交接回执", exact: true }).press("Enter");
  await expect(preview.locator(".prototype-canvas")).toContainText("当前法人范围");

  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/knowledge/ux.support.agent-case-workspace/1?release=69");
  await preview.getByRole("navigation", { name: "原型操作流程" })
    .getByRole("button", { name: "预检续单", exact: true }).click();
  await expect(preview.locator(".prototype-canvas")).toContainText("原单已关闭");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);

  await page.goto("/knowledge/check.support.case-routing/1?release=69");
  await expect(page.getByRole("figure", { name: "CS-42 两种合同暂停策略 · 模拟数据" })).toBeVisible();
  await page.goto("/map?release=68");
  await expect(page.getByRole("link", { name: /人力资源管理/ }).first()).toBeVisible();
  await expect(page.getByRole("link", { name: /客户服务与工单/ })).toHaveCount(0);
});

test("三个行业方案的岗位原型及可复算案例按发行打开", async ({ page }) => {
  await authenticate(page, "/knowledge/ux.automotive.test-drive.request/1?release=70");
  const preview = page.locator("#preview");
  const steps = preview.getByRole("navigation", { name: "原型操作流程" });
  await steps.getByRole("button", { name: "查看预约结果", exact: true }).press("Enter");
  await expect(preview.locator(".prototype-canvas")).toContainText("稳定请求编号");

  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/knowledge/ux.local-life.reservation-redemption.redeem/1?release=71");
  await steps.getByRole("button", { name: "回读与检查撤销", exact: true }).click();
  await expect(preview.locator(".prototype-canvas")).toContainText("原核销凭证");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);

  await page.goto("/knowledge/check.retail.store-transfer/1?release=73");
  await expect(page.getByRole("figure", { name: "构拟 10 件分批签收 · 模拟数据" })).toBeVisible();
  await page.goto("/map?release=69");
  await expect(page.getByRole("link", { name: /汽车交易与营销|本地生活服务|连锁零售/ })).toHaveCount(0);
});

test("行业解决方案入口按发行展示真实方案并保留原型和返回路径", async ({ page }) => {
  await authenticate(page, "/map?release=73");
  await page.getByRole("link", { name: "行业解决方案", exact: true }).press("Enter");
  await expect(page.getByRole("heading", { name: "行业解决方案", exact: true })).toBeVisible();
  const catalog = page.getByLabel("行业解决方案列表");
  await expect(catalog.getByRole("link")).toHaveCount(3);

  await page.goto("/map?view=solutions&release=74");
  await expect(catalog.getByRole("link")).toHaveCount(4);
  await catalog.getByRole("link", { name: /餐饮堂食桌台点单与后厨履约/ }).click();
  await expect(page.getByRole("heading", { name: "餐饮堂食桌台点单与后厨履约", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "导出系统知识包" })).toBeVisible();
  await page.goBack();
  await expect(catalog.getByRole("link")).toHaveCount(4);

  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/map?view=solutions&release=75");
  await expect(catalog.getByRole("link")).toHaveCount(5);
  await catalog.getByRole("link", { name: /成人培训班级排课与课时核销/ }).click();
  await expect(page.getByRole("heading", { name: "成人培训班级排课与课时核销", exact: true })).toBeVisible();
  await page.goto("/knowledge/ux.education.lesson-credits.ledger/1?release=75");
  const preview = page.locator("#preview");
  await preview.getByRole("button", { name: "预检并回读更正", exact: true }).first().press("Enter");
  await expect(preview.locator(".prototype-canvas")).toContainText("原课消凭证");
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);

  await page.goto("/knowledge/check.restaurant.table-service/1?release=74");
  await expect(page.getByRole("figure", { name: "构拟台次 S-19 原单对比 · 模拟数据" })).toBeVisible();
  await page.goto("/map?view=solutions&release=69");
  await expect(page.getByText("此发行暂无可浏览的行业解决方案", { exact: true })).toBeVisible();
});

test("旅游住宿方案展示三岗位原型与退款凭证", async ({ page }) => {
  await authenticate(page, "/map?view=solutions&release=76");
  const catalog = page.getByLabel("行业解决方案列表");
  await expect(catalog.getByRole("link")).toHaveCount(6);
  await catalog.getByRole("link", { name: /住宿渠道预订与取消/ }).press("Enter");
  await expect(page.getByRole("heading", { name: "住宿渠道预订与取消", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "导出系统知识包" })).toBeVisible();

  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/knowledge/ux.travel.accommodation-booking.cancel/1?release=76");
  const preview = page.locator("#preview");
  await preview.getByRole("button", { name: "启动或核对原路退款", exact: true }).first().press("Enter");
  await expect(preview.locator(".prototype-canvas")).toContainText("退款单及入账状态");

  await page.goto("/knowledge/check.travel.accommodation-booking/1?release=76");
  const image = page.getByRole("img", { name: /原付 600 元，供应商确认取消并扣 80 元/ });
  await expect(image).toBeVisible();
  await expect.poll(() => image.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
  await expect(page.getByRole("figure", { name: "构拟订单 B-065 的退款核对 · 模拟数据" })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);

  await page.goto("/map?view=solutions&release=75");
  await expect(catalog.getByRole("link")).toHaveCount(5);
  await expect(catalog.getByRole("link", { name: /住宿渠道预订与取消/ })).toHaveCount(0);
});

test("生产质量放行审批和仓库回执可分别核对", async ({ page }) => {
  const module = "module.manufacturing.quality-disposition";
  await authenticate(page, `/map/manufacturing?module=${module}&release=77`);
  await expect(page.getByRole("heading", { name: "QMS 质量检验和处置", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "导出系统知识包" })).toBeVisible();

  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/knowledge/ux.manufacturing.release-reconciliation/1?release=77");
  const preview = page.locator("#preview");
  await preview.getByRole("navigation", { name: "原型操作流程" })
    .getByRole("button", { name: "按原申请回读", exact: true }).press("Enter");
  await preview.getByRole("button", { name: "回读原入库请求", exact: true }).first().press("Enter");
  await expect(preview.locator(".prototype-canvas")).toContainText("待确认申请占用");
  await expect(preview.locator(".prototype-canvas")).toContainText("RQ-03");

  await page.goto("/knowledge/check.manufacturing.release-reconciliation/1?release=77");
  const illustration = page.getByRole("img", { name: /48 件中放行 45/ });
  await expect(illustration).toBeVisible();
  await expect.poll(() => illustration.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
  await expect(page.getByRole("figure", { name: "构拟 QL-17 放行和入库对账 · 模拟数据" })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);

  await page.goto(`/map/manufacturing?module=${module}&release=76`);
  await page.getByRole("tab", { name: "功能与设计", exact: true }).click();
  await page.getByRole("tab", { name: /页面设计参考/ }).click();
  await expect(page.getByRole("link", { name: "质量放行额度和入库回执核对台" })).toHaveCount(0);
});

test("薄弱项保留非空栏目的编辑证据，并将问题带入建设任务", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await authenticate(page, "/workbench?release=44");
  await page.getByRole("tab", { name: "模块完整性", exact: true }).click();
  const matrix = page.getByRole("region", { name: "业务模块完整性矩阵" });
  const concern = matrix.getByRole("combobox", { name: "按薄弱项筛选" });
  await concern.click();
  await concern.press("ArrowDown");
  await concern.press("Enter");
  await matrix.getByLabel("查找模块").fill("module.discovery.synonyms");
  await matrix.getByRole("button", { name: /^核对/ }).click();
  const detail = matrix.locator("#module-completeness-detail");
  await expect(detail).toBeFocused();
  await expect(detail.getByText("规则与异常 · 编辑走查")).toBeVisible();
  await expect(detail.getByRole("link", { name: "搜索同义词与结果对照页" })).toHaveAttribute("href", /release=44/);
  await detail.getByRole("link", { name: "登记规则与异常任务" }).click();
  await expect(page.getByLabel("任务标题")).toHaveValue(/规则与异常/);
  await expect(page.getByLabel("建设说明")).toHaveValue(/R44.*module\.discovery\.synonyms/);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("APS 试排工作台以同一版本核对甘特、负荷和派工回执", async ({ page }) => {
  const module = "module.manufacturing.aps-scheduling";
  await authenticate(page, `/map/manufacturing?module=${module}&release=78`);
  await expect(page.getByRole("heading", { name: "APS 高级计划与排程", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "导出系统知识包" })).toBeVisible();

  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/knowledge/ux.manufacturing.aps-scheduling.simulate/1?release=78");
  const preview = page.locator("#preview");
  await preview.getByRole("button", { name: "试排并比较变更", exact: true }).first().press("Enter");
  await expect(preview.locator(".prototype-canvas")).toContainText("有效产能和负荷");
  await expect(preview.locator(".prototype-canvas")).toContainText("U01");

  await page.goto("/knowledge/check.manufacturing.aps-scheduling/1?release=78");
  const illustration = page.getByRole("img", { name: /A 锁定 J01/ });
  await expect(illustration).toBeVisible();
  await expect.poll(() => illustration.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
  await expect(page.getByRole("figure", { name: "构拟 R17 试排 V2 的资源负荷 · 模拟数据" })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);

  await page.goto("/map/manufacturing?release=77");
  await expect(page.getByRole("link", { name: "APS 高级计划与排程", exact: true })).toHaveCount(0);
});

test("ITSM 服务目录按原任务区分部分履约和超时", async ({ page }) => {
  const module = "module.itsm.service-requests";
  await authenticate(page, `/map/itsm?module=${module}&release=79`);
  await expect(page.getByRole("heading", { name: "ITSM 服务目录与标准请求履约", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "导出系统知识包" })).toBeVisible();

  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/knowledge/ux.itsm.service-requests.fulfill/1?release=79");
  const preview = page.locator("#preview");
  await preview.getByRole("button", { name: "查询原任务并复算时限", exact: true }).first().press("Enter");
  await expect(preview.locator(".prototype-canvas")).toContainText("部分履约");
  await expect(preview.locator(".prototype-canvas")).toContainText("ID-02");

  await page.goto("/knowledge/check.itsm.service-requests/1?release=79");
  const illustration = page.getByRole("img", { name: /身份行待回执时为部分履约/ });
  await expect(illustration).toBeVisible();
  await expect.poll(() => illustration.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
  await expect(page.getByRole("figure", { name: "构拟 SR-52 计时与暂停反例 · 模拟数据" })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);

  await page.goto("/map?release=78");
  await expect(page.getByRole("link", { name: "IT 服务管理", exact: true })).toHaveCount(0);
});

const parallelKnowledgeCases = [
  {
    title: "PLM 工程变更与生产交接", topic: "manufacturing", module: "module.manufacturing.plm-change",
    prototype: "ux.plm.engineering-change.handoff", step: "查询原键并确认换版", evidence: /ERP 与 MES 均业务确认/,
    check: "check.plm.engineering-change", alt: /已开工 W30 的 30 件保留 R06/,
  },
  {
    title: "EAM 设备维修与复机", topic: "manufacturing", module: "module.manufacturing.eam-maintenance",
    prototype: "ux.manufacturing.eam-maintenance.restore", step: "确认生产和计划接收范围", evidence: /原恢复通知可按工单与当前修订查询/,
    check: "check.manufacturing.eam-maintenance", alt: /生产日历损失 135 分钟/,
  },
  {
    title: "AI 应用发布与运行运营", topic: "ai-application-platform", module: "module.ai-application-platform.release-operations",
    prototype: "ux.ai-platform.run-log", step: "拆开主备尝试", evidence: /按原请求回查用量/,
    check: "check.ai-platform.published-channel-verification", alt: /API 发布前仍用 v1/,
  },
];

for (const scenario of parallelKnowledgeCases) {
  test(`R81 ${scenario.title}可从地图进入岗位原型并回查构拟案例`, async ({ page }) => {
    await authenticate(page, `/map/${scenario.topic}?module=${scenario.module}&release=81`);
    await expect(page.getByRole("heading", { name: scenario.title, exact: true })).toBeVisible();
    await expect(page.getByRole("button", { name: "导出系统知识包" })).toBeVisible();

    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(`/knowledge/${scenario.prototype}/1?release=81`);
    const preview = page.locator("#preview");
    await preview.getByRole("button", { name: scenario.step, exact: true }).first().press("Enter");
    await expect(preview.locator(".prototype-canvas")).toContainText(scenario.evidence);

    await page.goto(`/knowledge/${scenario.check}/1?release=81`);
    const image = page.getByRole("img", { name: scenario.alt });
    await expect(image).toBeVisible();
    await expect.poll(() => image.evaluate((element: HTMLImageElement) => element.naturalWidth)).toBeGreaterThan(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);

    await page.goto(`/map/${scenario.topic === "manufacturing" ? scenario.topic : ""}?release=80`);
    await expect(page.getByRole("navigation", { name: "主导航" })).toBeVisible();
    await expect(page.getByRole("link", { name: scenario.title, exact: true })).toHaveCount(0);
  });
}
