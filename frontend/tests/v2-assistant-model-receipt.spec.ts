import { expect, test } from "@playwright/test";

test("V2 助手区分尝试与采用模型，刷新保留通过校验的部分原句", async ({ page }, testInfo) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const session = { id: "9a73935c-6abb-4085-8ee6-5cc7b8fdedc2", label: "助手回执契约", archived: false };
  const reference = { knowledgeId: "rule.coupon.line-allocation", version: 1, sequence: 81 };
  const passage = "多商品订单按实际优惠承担口径记录各行分摊。";
  const evidence = [{ reference, title: "优惠券分摊规则", excerpt: passage }];
  const point = { reference, kind: "CONDITION", text: passage, quote: passage };
  const model = { provider: "openai", model: "gpt-4.1-mini-2025-04-14" };
  const sessionDetail = {
    session,
    turns: [
      { id: "partial", question: "如何核对分摊算例？", answer: {
        status: "RETRIEVAL_ONLY", sequence: 81, fallbackReason: "EXAMPLE_SCOPE_MISMATCH",
        attemptedModelUsage: model, points: [point], evidence,
      } },
      { id: "full", question: "核对优惠承担口径", answer: {
        status: "REFERENCES", sequence: 81, model, points: [point], evidence,
      } },
      { id: "missing", question: "需要确认什么材料？", answer: {
        status: "INSUFFICIENT_EVIDENCE", sequence: 81, evidence: [],
        missingEvidence: { code: "INPUT_REQUIRED", guidance: "请补充退款凭证。" },
      } },
    ],
  };

  // 用受控历史回执验证显示契约，执行过程中不请求模型或写入会话。
  const prefix = "/api/v2/web/assistant/reference/sessions";
  await page.route("**/api/v2/web/**", (route) => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/v2/web/session") return route.fulfill({ json: {} });
    if (path === prefix + "/capabilities") return route.fulfill({ json: { writable: false, continuation: false } });
    if (path === prefix) return route.fulfill({ json: [session] });
    if (path === prefix + "/" + session.id) return route.fulfill({ json: sessionDetail });
    return route.fulfill({ status: 404, json: {} });
  });

  await page.goto("/assistant?session=" + session.id);
  const turns = page.getByRole("region", { name: "当前会话" }).getByRole("article");
  const partial = turns.filter({ hasText: "如何核对分摊算例？" });
  const full = turns.filter({ hasText: "核对优惠承担口径" });
  const missing = turns.filter({ hasText: "需要确认什么材料？" });
  await expect(partial.getByText("已尝试模型 · OpenAI · " + model.model, { exact: true })).toBeVisible();
  await expect(partial.getByText(/采用模型/)).toHaveCount(0);
  await expect(partial.getByText(/部分原句可供查阅，其余结论仍待核实/)).toBeVisible();
  await expect(partial.getByRole("link", { name: new RegExp(passage) })).toHaveAttribute(
    "href", "/knowledge/rule.coupon.line-allocation/1?release=81",
  );
  await expect(full.getByText("采用模型 · OpenAI · " + model.model, { exact: true })).toBeVisible();
  await expect(missing.getByText("请补充退款凭证。")).toBeVisible();
  await page.screenshot({ path: testInfo.outputPath("assistant-model-desktop.png"), fullPage: true });

  await page.setViewportSize({ width: 390, height: 844 });
  await page.reload();
  const citation = partial.getByRole("link", { name: new RegExp(passage) });
  await expect(citation).toBeVisible();
  await citation.focus();
  await expect(citation).toBeFocused();
  await expect(partial.getByText(/已尝试模型/)).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
  await page.screenshot({ path: testInfo.outputPath("assistant-model-narrow.png"), fullPage: true });
});
