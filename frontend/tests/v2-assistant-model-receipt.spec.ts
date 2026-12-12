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

test("V2 助手显示题设试算、待确认条件及精确依据，保留旧回执状态", async ({ page }, testInfo) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const session = { id: "f7a1d0c4-e81a-4be9-a5ea-89c2857a300d", label: "业务试算回执契约", archived: false };
  const sequence = 83;
  const scenarios = [
    {
      title: "活动增量试算",
      question: "如何根据两组样本试算活动净增和净贡献？",
      scope: "该结果仅按题设推算。实际业绩须另行核对。",
      quote: "用对照组和成熟实付估计净新增，用活动成本判断可否精算经营贡献。",
      trial: {
        kind: "CAMPAIGN_ESTIMATE",
        reference: { knowledgeId: "metric.growth.net-increment-campaign", version: 1, sequence },
        lines: ["两组相差约 1.5 个百分点，估计净增 18 单。", "增量净贡献 18 × 45 − 300 = 510 元。"],
        conditionsToConfirm: ["这是样本点估计，不能据此断言统计显著性。"],
      },
    },
    {
      title: "复检放行上限",
      question: "同批返工 6 件，复检 4 件合格且另外 2 件待报废审批，可以放行多少？",
      scope: "此处仅给出题设条件下的放行上限。实际放行须经批准。",
      quote: "隔离余量只被有效裁决消耗，复检通过或批准其他处置才释放。",
      trial: {
        kind: "RECHECK_LIMIT",
        reference: { knowledgeId: "rule.p2m.defect.boundary", version: 1, sequence },
        lines: ["同批返工 6 件。复检合格的 4 件须取得有效放行批准，最多可释放 4 件。", "待报废审批的 2 件继续隔离，按最终裁决办理。"],
        conditionsToConfirm: ["尚未核实实际放行和仓储过账状态。"],
      },
    },
    {
      title: "发票可匹配数量试算",
      question: "采购有效入库 36 件，前一张发票已匹配 21 件，新发票数量 18 件且净价相同。应付如何判断？",
      scope: "可匹配数量按题设推算。实际凭证和差异审批仍待核实。",
      quote: "按可匹配收货余额和净价容差两条证据判断能否完成。",
      trial: {
        kind: "INVOICE_REMAINING",
        reference: { knowledgeId: "rule.erp.invoice-receipt-remaining", version: 1, sequence },
        lines: ["可匹配净余量 36 − 21 = 15 件。", "新发票数量超过可匹配净余量 3 件，净价通过仍需单独核对数量差异。"],
        conditionsToConfirm: ["保留差异和原凭证，交有权限人员复核。"],
      },
    },
  ];
  const legacyQuestion = "部分退款还需要什么输入？";
  const unknownQuestion = "历史回执包含未识别的试算类型。";
  const prefix = "/api/v2/web/assistant/reference/sessions";
  const retrievalStatus = "已找到可查阅资料，尚未核实是否能直接回答这个问题。";
  const trialStatus = "已按题设完成试算，其他业务结论仍待核实。";
  const turns = scenarios.map(({ question, quote, trial }) => ({
    id: trial.kind, question,
    answer: { status: "RETRIEVAL_ONLY", sequence, fallbackReason: "LOCAL_INPUT",
      points: [{ reference: trial.reference, kind: "CONDITION", text: quote, quote }],
      businessTools: { scenarioTrial: trial } },
  }));
  const legacyTurn = { id: "refund", question: legacyQuestion, answer: {
    status: "RETRIEVAL_ONLY", sequence: 81, businessTools: {
      refundTrial: { status: "NEEDS_INPUT", amounts: [], conditionsToConfirm: ["请补充原成交行和订单券。"] },
    },
  } };
  const unknownTurn = { id: "unknown", question: unknownQuestion, answer: {
    status: "RETRIEVAL_ONLY", sequence, businessTools: {
      scenarioTrial: { ...scenarios[0].trial, kind: "constructor", lines: ["未识别类型的试算结果。"] },
    },
  } };

  await page.route("**/api/v2/web/**", (route) => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/v2/web/session") return route.fulfill({ json: {} });
    if (path === prefix + "/capabilities") return route.fulfill({ json: { writable: false, continuation: false } });
    if (path === prefix) return route.fulfill({ json: [session] });
    if (path === prefix + "/" + session.id) return route.fulfill({ json: { session, turns: [...turns, legacyTurn, unknownTurn] } });
    return route.fulfill({ status: 404, json: {} });
  });

  const articles = page.getByRole("region", { name: "当前会话" }).getByRole("article");
  const trialRegion = (title: string) => page.getByRole("region", { name: title, exact: true });
  const desktop = { width: 1440, height: 960 };
  const narrow = { width: 390, height: 844 };
  await page.setViewportSize(desktop);
  await page.goto("/assistant?session=" + session.id);
  for (const width of [desktop.width, narrow.width]) {
    if (width === narrow.width) {
      await page.setViewportSize(narrow);
      await page.reload();
    }
    for (const { title, question, scope, trial } of scenarios) {
      const turn = articles.filter({ hasText: question });
      const region = turn.getByRole("region", { name: title, exact: true });
      await expect(turn.getByText(trialStatus)).toBeVisible();
      await expect(turn.getByText(retrievalStatus)).toHaveCount(0);
      await expect(turn.getByText(/部分原句可供查阅|采用模型/)).toHaveCount(0);
      await expect(region.getByText(scope, { exact: true })).toBeVisible();
      await expect(region.getByText("待确认条件", { exact: true })).toBeVisible();
      await expect(region.getByRole("listitem")).toHaveText([...trial.lines, ...trial.conditionsToConfirm]);
      await expect(region.getByRole("link", { name: `试算依据 · R${sequence} · v1` })).toHaveAttribute(
        "href", `/knowledge/${trial.reference.knowledgeId}/1?release=${sequence}`,
      );
    }
    const legacy = articles.filter({ hasText: legacyQuestion });
    await expect(legacy.getByText(retrievalStatus)).toBeVisible();
    await expect(legacy.getByText(trialStatus)).toHaveCount(0);
    await expect(legacy.getByRole("region", { name: "优惠券分摊与退款试算" })).toContainText("请补充原成交行和订单券。");
    await expect(legacy.getByRole("region", { name: /活动增量试算|复检放行上限|发票可匹配数量试算/ })).toHaveCount(0);
    await expect(legacy.getByRole("link", { name: /试算依据/ })).toHaveCount(0);
    const unknown = articles.filter({ hasText: unknownQuestion });
    await expect(unknown.getByText(retrievalStatus)).toBeVisible();
    await expect(unknown.getByText(trialStatus)).toHaveCount(0);
    await expect(unknown.getByRole("region", { name: "业务工具结果" })).toHaveCount(0);
    await expect(unknown.getByText("未识别类型的试算结果。")).toHaveCount(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(width);
    await page.screenshot({ path: testInfo.outputPath(`assistant-trials-${width}.png`), fullPage: true });
  }

  for (const { title, trial } of scenarios) {
    const citation = trialRegion(title).getByRole("link", { name: /试算依据/ });
    await citation.focus();
    await expect(citation).toBeFocused();
    await page.keyboard.press("Enter");
    await expect(page).toHaveURL(new URL(`/knowledge/${trial.reference.knowledgeId}/1?release=${sequence}`, page.url()).href);
    await page.goBack();
    await expect(citation).toBeVisible();
  }
});

test("V2 助手先呈现部分业务依据，展开精确引用，失权后只保留原题", async ({ page }, testInfo) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const session = { id: "effc09a3-b482-48c3-96bb-631b05f1201a", label: "业务依据复核", archived: false };
  const question = "发货指令被拒绝后，如何核对仓库实际处理状态？";
  const quote = "凭原发货请求号查询仓库处理回执。";
  const gap = "仍需取得这笔请求的仓库回执，确认实际处理状态。";
  const reference = { knowledgeId: "rule.shipping.reply", version: 2, sequence: 83 };
  const answer = {
    status: "RETRIEVAL_ONLY", sequence: 83,
    points: [{ reference, text: quote, quote }],
    businessAnswer: {
      version: "reference-business-answer-v5", status: "PARTIAL_EVIDENCE", sections: [
        { dimension: "CONCLUSION", kind: "FACT", text: "按引用所列步骤与条件办理。", pointIndexes: [0] },
        { dimension: "HANDOFF", kind: "UNKNOWN", text: gap, pointIndexes: [] },
      ],
    },
  };
  let available = true;
  const prefix = "/api/v2/web/assistant/reference/sessions";
  await page.route("**/api/v2/web/**", (route) => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/v2/web/session") return route.fulfill({ json: {} });
    if (path === prefix + "/capabilities") return route.fulfill({ json: { writable: false, continuation: false } });
    if (path === prefix) return route.fulfill({ json: [session] });
    if (path === prefix + "/" + session.id) {
      return route.fulfill({ json: { session, turns: [{ id: "handoff", question, answer: available ? answer : null }] } });
    }
    return route.fulfill({ status: 404, json: {} });
  });

  await page.setViewportSize({ width: 1440, height: 960 });
  await page.goto("/assistant?session=" + session.id);
  const region = page.getByRole("region", { name: "业务回答" });
  const source = region.getByRole("link", { name: new RegExp(quote) });
  for (const width of [1440, 390]) {
    if (width === 390) {
      await page.setViewportSize({ width, height: 844 });
      await page.reload();
    }
    await expect(page.getByText("本机取证", { exact: true })).toBeVisible();
    await expect(region.getByText("已核对部分业务依据，仍有事项待确认。")).toBeVisible();
    await expect(region.getByText(gap)).toBeVisible();
    await expect(region.getByText(quote, { exact: true })).toBeVisible();
    await expect(source).toBeHidden();
    const disclosure = region.getByText("核对原文", { exact: true });
    await disclosure.focus();
    await page.keyboard.press("Enter");
    await expect(source).toBeVisible();
    await expect(source).toHaveAttribute("href", "/knowledge/rule.shipping.reply/2?release=83");
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(width);
    await page.screenshot({ path: testInfo.outputPath(`assistant-business-${width}.png`), fullPage: true });
  }

  available = false;
  await page.reload();
  await expect(page.getByText(question, { exact: true })).toBeVisible();
  await expect(page.getByText("当前来源已不可用，此回合仅保留原问题。")).toBeVisible();
  await expect(region).toHaveCount(0);
  await expect(page.getByText(gap)).toHaveCount(0);
});
