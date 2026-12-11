import { createHash } from "node:crypto";
import { expect, test, type Page } from "@playwright/test";

const endpoint = "/api/v2/web/governance/exploration-batches/1";
const detail = "/manage/exploration-batches/1";
const manifest = '{"baseRelease":81,"candidateRelease":82}';
const sha256 = createHash("sha256").update(manifest).digest("hex");

async function gateway(page: Page, deploymentMode: "PERSONAL" | "ENTERPRISE") {
  const batch = {
    id: 1, baseRelease: 81, candidateRelease: 82, sha256, status: "SUBMITTED", deploymentMode,
    reviewMode: null as null | "PERSONAL", mayPersonallyReview: deploymentMode === "PERSONAL", mayPersonallyPublish: false,
  };
  const calls: { action: string; body: object }[] = [];
  const keys: string[] = [];
  const confirmed = ["catalog", "search", "graph"];
  const delivery: { type: string; policyEpoch: number; brokerConfirmed: boolean; confirmedComponents: string[] }[] = [];
  let sessionStatus = 200;
  let failPreparation = false;
  await page.route("**/api/v2/web/**", async (route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    if (path === "/api/v2/web/session") return route.fulfill({
      status: sessionStatus, json: { headerName: "X-CSRF-TOKEN", csrfToken: "fixture-session" },
    });
    if (path === endpoint) return route.fulfill({ json: batch });
    if (path === endpoint + "/manifest") return route.fulfill({ contentType: "application/json", body: manifest });
    if (path === endpoint + "/delivery") return route.fulfill({ json: delivery });
    if (!path.startsWith(endpoint + "/") || request.method() !== "POST") return route.fulfill({ status: 404 });
    expect(request.headers()["x-csrf-token"]).toBe("fixture-session");
    const key = request.headers()["idempotency-key"];
    expect(key).toMatch(/^[0-9a-f-]{36}$/);
    keys.push(key);
    const action = path.slice(endpoint.length + 1);
    calls.push({ action, body: request.postDataJSON() });
    if (action === "decision") {
      batch.status = "APPROVED";
      batch.reviewMode = "PERSONAL";
      batch.mayPersonallyReview = false;
      batch.mayPersonallyPublish = true;
    }
    if (action === "prepare") {
      if (failPreparation) { failPreparation = false; return route.fulfill({ status: 503 }); }
      delivery.push({ type: "ExplorationBatchPrepared.v1", policyEpoch: 81 + delivery.length, brokerConfirmed: true, confirmedComponents: confirmed });
    }
    if (action === "publish") {
      delivery.push({ type: "ExplorationBatchPublished.v1", policyEpoch: 82, brokerConfirmed: false, confirmedComponents: [] });
    }
    return route.fulfill({ json: {} });
  });
  return { calls, keys, failNextPreparation: () => { failPreparation = true; },
    completeMedia: () => confirmed.push("media"), expireSession: () => { sessionStatus = 401; } };
}

test("个人建设批次分别确认本人复核和本人发行，并等待四项预装回执", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_BATCH_REVIEW_UI !== "1", "需要 V2 知识管理前端候选。");
  const backend = await gateway(page, "PERSONAL");
  await page.goto("/manage/exploration-batches");
  await page.getByRole("textbox", { name: "探索批次编号" }).fill("1");
  await page.getByRole("button", { name: "查看批次" }).press("Enter");
  await expect(page).toHaveURL(new RegExp(detail + "$"));
  await expect(page.getByRole("heading", { name: "批次 1 · R82" })).toBeVisible();

  const download = page.waitForEvent("download");
  await page.getByRole("button", { name: "下载冻结清单" }).click();
  expect((await download).suggestedFilename()).toBe("bizatlas-R82-batch-1.json");
  await page.setViewportSize({ width: 390, height: 844 });
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
  const review = page.getByRole("button", { name: "提交本人复核" });
  const report = page.getByRole("textbox", { name: "AI 辅助质量报告" });
  const qualityCheck = { manifestSha256: sha256, report: "已核对 R82 的精确出处和条件，当前没有待处理的阻塞项。", blockingIssues: 0 };
  await report.fill(JSON.stringify({ ...qualityCheck, manifestSha256: "a".repeat(64) }));
  await page.getByRole("textbox", { name: "复核理由" }).fill("核对固定版本，通过本人复核。");
  await expect(page.getByText("AI 辅助报告的清单 SHA-256 与当前批次不一致。", { exact: true })).toBeVisible();
  await expect(page.getByRole("checkbox", { name: /确认报告对应此清单/ })).toBeDisabled();
  await expect(review).toBeDisabled();
  await report.fill(JSON.stringify({ ...qualityCheck, blockingIssues: 1 }));
  await expect(page.getByText("AI 辅助报告仍有待处理的阻塞项。", { exact: true })).toBeVisible();
  await expect(review).toBeDisabled();
  await report.fill(JSON.stringify(qualityCheck));
  await expect(review).toBeDisabled();
  await page.getByRole("checkbox", { name: /确认报告对应此清单/ }).check();
  await review.click();
  expect(backend.calls).toEqual([]);
  await page.getByRole("button", { name: "确认通过" }).click();
  await expect(page.getByText("本人复核（AI 辅助）", { exact: true })).toBeVisible();
  expect(backend.calls[0]).toEqual({ action: "decision", body: {
    sha256, action: "APPROVED", reason: "核对固定版本，通过本人复核。", reviewMode: "PERSONAL",
    confirmPersonalReview: true, qualityCheck,
  } });
  const publish = page.getByRole("button", { name: "本人确认发行" });
  await page.getByRole("textbox", { name: "发行操作理由" }).fill("确认按冻结清单发行。");
  await expect(publish).toBeDisabled();
  const prepare = page.getByRole("button", { name: "预装投影" });
  backend.failNextPreparation();
  await prepare.click();
  await expect(page.getByText("V2 服务暂时不可用，请重试原操作。")).toBeVisible();
  await prepare.click();
  await expect(page.getByText("媒体 待确认", { exact: true })).toBeVisible();
  await expect(publish).toBeDisabled();
  expect(backend.calls[1]).toEqual({ action: "prepare", body: { sha256, reason: "确认按冻结清单发行。" } });
  expect(backend.keys[2]).toBe(backend.keys[1]);
  await prepare.click();
  await expect.poll(() => backend.keys.length).toBe(4);
  expect(backend.keys[3]).not.toBe(backend.keys[2]);
  backend.completeMedia();
  await page.getByRole("button", { name: "刷新状态" }).click();
  await expect(publish).toBeEnabled();
  await publish.click();
  expect(backend.calls).toHaveLength(4);
  await page.getByRole("button", { name: "确认发行", exact: true }).click();
  await expect(page.getByText("已发行", { exact: true })).toBeVisible();
  expect(backend.calls[4]).toEqual({ action: "publish", body: {
    sha256, reason: "确认按冻结清单发行。", confirmPersonalPublication: true,
  } });
  await expect(publish).toHaveCount(0);
});

test("企业模式显示独立复核状态，过期会话清理批次操作", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_BATCH_REVIEW_UI !== "1", "需要 V2 知识管理前端候选。");
  const backend = await gateway(page, "ENTERPRISE");
  await page.goto(detail);
  await expect(page.getByText("企业协作", { exact: true })).toBeVisible();
  await expect(page.getByText("该批次等待独立人员复核。", { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "提交本人复核" })).toHaveCount(0);
  backend.expireSession();
  await page.reload();
  await expect(page.getByRole("link", { name: "登录 V2" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "批次 1 · R82" })).toHaveCount(0);
  expect(backend.calls).toEqual([]);
});
