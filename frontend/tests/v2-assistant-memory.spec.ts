import { expect, test } from "@playwright/test";

test("V2 会话记忆显式启用并清除，历史回放只披露有效来源", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const session = { id: "db2c3238-7ba0-4f62-b8a1-1345f4f785cc", label: "售后项目", archived: false };
  const stored = { id: "recorded-turn", question: "继续设计统一电商售后",
    answer: { status: "RETRIEVAL_ONLY", sequence: 81, fallbackReason: "LOCAL_MEMORY_CONTEXT",
      memoryUsage: { sourceCount: 3, estimatedTokens: 103 }, evidence: [] } };
  let memory = { enabled: false, configured: false, generation: 0 };
  const prefix = "/api/v2/web/assistant/reference";
  const sessionEndpoint = `${prefix}/sessions/${session.id}`;
  await page.route("**/api/v2/web/**", async (route) => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/v2/web/session") return route.fulfill({ json: { headerName: "X-CSRF-TOKEN", csrfToken: "fixture" } });
    if (path === prefix + "/sessions/capabilities") return route.fulfill({ json: { writable: true, continuation: true } });
    if (path === prefix + "/sessions") return route.fulfill({ json: [session] });
    if (path === prefix + "/models") return route.fulfill({ json: { choices: ["auto"] } });
    if (path === sessionEndpoint) return route.fulfill({
      json: { session, turns: memory.generation === 1 ? [stored] : memory.generation > 1 ? [{ ...stored, answer: null }] : [] },
    });
    if (path === sessionEndpoint + "/memory" && route.request().method() === "GET") return route.fulfill({ json: memory });
    if (path === sessionEndpoint + "/memory" && route.request().method() === "PUT") {
      const command = route.request().postDataJSON();
      expect(route.request().headers()["x-csrf-token"]).toBe("fixture");
      expect(command.expectedGeneration).toBe(memory.generation);
      expect(command.clear).toBe(memory.configured ? true : undefined);
      memory = { enabled: command.enabled, configured: true, generation: memory.generation + 1 };
      return route.fulfill({ json: memory });
    }
    return route.fulfill({ status: 404, json: {} });
  });

  await page.goto("/assistant?session=" + session.id);
  await page.getByRole("button", { name: "启用会话记忆" }).click();
  await expect(page.getByText(/本地会话上下文窗口 · 3 条来源 · 约 103 Token/)).toBeVisible();
  await expect(page.getByText(/本轮使用的会话上下文已在本地处理/)).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  const clear = page.getByRole("button", { name: "清除会话记忆" });
  await clear.focus();
  await expect(clear).toBeFocused();
  await clear.press("Enter");
  await page.getByRole("button", { name: /^清\s*除$/ }).click();
  await expect(page.getByText("已清除可用于续问的上下文。")).toBeVisible();
  await expect(page.getByText("继续设计统一电商售后")).toBeVisible();
  await expect(page.getByText(/本地会话上下文窗口 · 3 条来源/)).toHaveCount(0);
  await page.reload();
  await expect(page.getByText("当前来源已不可用，此回合仅保留原问题。")).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("V2 临时问答使用无会话入口", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const prefix = "/api/v2/web/assistant/reference";
  let questions = 0;
  const writes: string[] = [];
  await page.route("**/api/v2/web/**", (route) => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/v2/web/session") return route.fulfill({
      json: { headerName: "X-CSRF-TOKEN", csrfToken: "fixture", assistantAvailable: true },
    });
    if (path === prefix + "/sessions/capabilities") return route.fulfill({ json: { writable: true, continuation: true } });
    if (path === prefix + "/sessions" && route.request().method() === "GET") return route.fulfill({ json: [] });
    if (path.includes("/sessions") && route.request().method() === "PUT") writes.push(path);
    if (path === prefix + "/models") return route.fulfill({ json: { choices: ["auto"] } });
    if (path === prefix + "/releases/head") return route.fulfill({ json: { sequence: 81 } });
    if (path === prefix + "/releases/81/answers" && route.request().method() === "POST") {
      expect(route.request().postDataJSON()).toEqual({ question: "退款凭据如何核对？" });
      questions++;
      return route.fulfill({ json: { sequence: 81, status: "RETRIEVAL_ONLY", evidence: [] } });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto("/assistant");
  await page.getByRole("button", { name: "临时问答", exact: true }).click();
  await page.getByRole("textbox", { name: "临时问题" }).fill("退款凭据如何核对？");
  await page.getByRole("button", { name: "提交临时问题" }).click();
  await expect(page.getByText("助手回答")).toBeVisible();
  expect(questions).toBe(1);
  expect(writes).toEqual([]);
  await expect(page).toHaveURL(/\/assistant$/);
});

test("V2 带精确知识的临时回答在重新验权后收起", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const browser = "/api/v2/web";
  const assistant = browser + "/assistant/reference";
  const reading = browser + "/reading";
  const reference = { knowledgeId: "ux.aftersale.split-refund-desk", version: 1, sequence: 83 };
  const title = "分渠道退款核对台";
  const quote = "受控回执中的引用";
  const questionText = "退款";
  const knowledgePath = reading + "/releases/83/knowledge/" + reference.knowledgeId + "/1";
  let allowed = true;
  let rechecks = 0;
  await page.route("**/api/v2/web/**", route => {
    const path = new URL(route.request().url()).pathname;
    if (path === browser + "/session") return route.fulfill({
      json: { headerName: "X-CSRF-TOKEN", csrfToken: "fixture", assistantAvailable: true },
    });
    if (path === reading + "/maps/atlas") return route.fulfill({ json: { sequence: 83, topics: [] } });
    if (path === reading + "/releases/83/search-page") return route.fulfill({ json: {
      sequence: 83, total: 1, facets: [], items: [{ ref: { id: reference.knowledgeId, version: 1 }, type: "UX_PATTERN", title, summary: "" }],
    } });
    if (path === knowledgePath) {
      rechecks++;
      return allowed ? route.fulfill({ json: { reference, title, purpose: "EXPLORATION" } })
        : route.fulfill({ status: 404, json: {} });
    }
    if (path === assistant + "/sessions/capabilities") return route.fulfill({ json: { writable: true, continuation: true } });
    if (path === assistant + "/sessions") return route.fulfill({ json: [] });
    if (path === assistant + "/models") return route.fulfill({ json: { choices: ["auto"] } });
    if (path === assistant + "/releases/83/answers" && route.request().method() === "POST") {
      expect(route.request().postDataJSON()).toEqual({
        question: questionText, knowledgeReference: { knowledgeId: reference.knowledgeId, version: 1 },
      });
      return route.fulfill({ json: { sequence: reference.sequence, status: "RETRIEVAL_ONLY",
        points: [{ reference, text: quote, quote }] } });
    }
    return route.fulfill({ status: 404, json: {} });
  });

  await page.goto("/search?q=退款&release=83");
  await page.getByRole("button", { name: `用“${title}”问 AI` }).click();
  await page.getByRole("button", { name: "临时问答", exact: true }).click();
  const send = page.getByRole("button", { name: "提交临时问题" });
  await send.click();
  const oldAnswer = page.getByRole("link", { name: new RegExp(quote) });
  await expect(oldAnswer).toBeVisible();

  allowed = false;
  await page.evaluate(() => window.dispatchEvent(new Event("visibilitychange")));
  await expect(page.getByText(/当前无法核对选中的知识/)).toBeVisible();
  await expect(oldAnswer).toHaveCount(0);
  await expect(send).toBeDisabled();

  allowed = true;
  const before = rechecks;
  await page.getByRole("button", { name: "重新核对引用" }).click();
  await expect.poll(() => rechecks).toBeGreaterThan(before);
  await expect(send).toBeEnabled();
  await expect(oldAnswer).toHaveCount(0);
  await expect(page.getByRole("textbox", { name: "临时问题" })).toHaveValue(questionText);
});

test("V2 个人记忆显式保存并选入新会话", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const prefix = "/api/v2/web/assistant/reference";
  const url = prefix + "/memory/personal";
  const entry = { id: "", category: "BUSINESS", text: "统一电商支持虚拟权益和售后", revision: 1 };
  let received = false;
  let removed = false;
  let sessionId = "";
  await page.route("**/api/v2/web/**", async (route) => {
    const path = new URL(route.request().url()).pathname;
    const method = route.request().method();
    if (path === "/api/v2/web/session") return route.fulfill({
      json: { headerName: "X-CSRF-TOKEN", csrfToken: "fixture" },
    });
    if (path === prefix + "/sessions/capabilities") return route.fulfill({ json: { continuation: true, writable: true } });
    if (path === prefix + "/sessions") return route.fulfill({ json: [] });
    if (path === prefix + "/models") return route.fulfill({ json: { choices: ["auto"] } });
    if (path === prefix + "/releases/head") return route.fulfill({ json: { sequence: 81 } });
    if (path === url && method === "GET") return route.fulfill({ json: entry.id && !removed ? [entry] : [] });
    if (path.startsWith(url + "/") && method === "PUT") {
      expect(route.request().postDataJSON()).toEqual({ category: "BUSINESS", text: entry.text, expectedRevision: 0 });
      entry.id = path.split("/").at(-1)!;
      return route.fulfill({ json: entry });
    }
    if (path.startsWith(url + "/") && method === "DELETE") {
      expect(new URL(route.request().url()).searchParams.get("expectedRevision")).toBe("1");
      removed = true;
      return route.fulfill({ status: 204 });
    }
    if (path.startsWith(prefix + "/sessions/") && method === "PUT" && !path.endsWith("/stream")) {
      sessionId = path.split("/").at(-1)!;
      return route.fulfill({ json: { id: sessionId, label: "新的售后问题", archived: false } });
    }
    if (path.endsWith("/stream") && method === "PUT") {
      expect(route.request().postDataJSON().personalMemory).toEqual({ id: entry.id, revision: 1 });
      const id = path.split("/").at(-2)!;
      received = true;
      return route.fulfill({ contentType: "text/event-stream", body: `event:answer\ndata:${JSON.stringify({ id })}\n\n` });
    }
    if (sessionId && path === prefix + "/sessions/" + sessionId) return route.fulfill({
      json: { session: { id: sessionId, label: "新的售后问题", archived: false }, turns: [] },
    });
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto("/assistant");
  await page.getByRole("button", { name: "个人记忆", exact: true }).click();
  await page.getByRole("button", { name: "新增记忆" }).click();
  await page.getByRole("textbox", { name: "记忆内容" }).fill(entry.text);
  await page.getByRole("button", { name: "确认保存" }).click();
  await page.getByRole("button", { name: "用于下一问" }).click();
  await expect(page.getByText(/下一问使用个人记忆 · 业务 · v1/)).toBeVisible();
  await page.getByRole("textbox", { name: "业务问题" }).fill("新的售后问题");
  await page.getByRole("button", { name: "提交问题" }).click();
  await expect(page.getByText("回合已保存。")).toBeVisible();
  expect(received).toBe(true);
  await page.getByRole("button", { name: "个人记忆", exact: true }).click();
  await page.getByRole("button", { name: "删除记忆" }).click();
  await page.getByRole("button", { name: /^删\s*除$/ }).click();
  await expect(page.getByText("没有匹配的个人记忆。")).toBeVisible();
});

test("V2 助手使用规划指定发行和精确项目修订", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const id = "50280f16-f038-4fa1-910e-c4fb8bb1235d";
  const prefix = "/api/v2/web/assistant/reference";
  let received = false;
  let sessionId = "";
  await page.route("**/api/v2/web/**", (route) => {
    const path = new URL(route.request().url()).pathname;
    const method = route.request().method();
    if (path === "/api/v2/web/session") return route.fulfill({ json: { headerName: "X-CSRF-TOKEN", csrfToken: "fixture" } });
    if (path === prefix + "/sessions/capabilities") return route.fulfill({ json: { continuation: true, writable: true } });
    if (path === prefix + "/sessions") return route.fulfill({ json: [] });
    if (path === prefix + "/models") return route.fulfill({ json: { choices: ["auto"] } });
    if (path.startsWith(prefix + "/sessions/") && method === "PUT" && !path.endsWith("/stream")) {
      sessionId = path.split("/").at(-1)!;
      return route.fulfill({ json: { id: sessionId, label: "规划接续", archived: false } });
    }
    if (path.endsWith("/stream") && method === "PUT") {
      expect(route.request().postDataJSON()).toMatchObject({ sequence: 81, workMode: "system-planning",
        question: "还有哪些售后流程待设计", projectMemory: { id, revision: 3 } });
      received = true;
      return route.fulfill({ contentType: "text/event-stream",
        body: `event:answer\ndata:${JSON.stringify({ id: path.split("/").at(-2)! })}\n\n` });
    }
    if (sessionId && path === prefix + "/sessions/" + sessionId) {
      return route.fulfill({ json: { session: { id: sessionId, label: "规划接续", archived: false },
        turns: received ? [{ id: "reference", question: "还有哪些售后流程待设计",
          answer: { sequence: 81, status: "RETRIEVAL_ONLY", businessTools: { project: { status: "VERIFIED",
            title: "统一电商", revision: 3, systemCount: 1, background: "线上与门店售后",
            choices: [{ topic: "commerce", module: "after-sales", decision: "REQUIRED" }] } } } }] : [] } });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  await page.goto(`/assistant?projectReference=${id}&projectRevision=3&projectRelease=81`);
  await expect(page.getByText("项目依据 · R81 · 修订 3")).toBeVisible();
  await page.getByRole("textbox", { name: "业务问题" }).fill("还有哪些售后流程待设计");
  await page.getByRole("button", { name: "提交问题" }).click();
  await expect(page.getByText("线上与门店售后")).toBeVisible();
  await expect(page.getByText("after-sales · 必选")).toBeVisible();
  expect(received).toBe(true);
  await page.getByRole("button", { name: "移除项目引用" }).click();
  await expect(page.getByText("项目依据 · R81 · 修订 3")).toHaveCount(0);
});

test("V2 自动个人记忆开关、候选修正和冲突确认在窄屏可操作", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const prefix = "/api/v2/web/assistant/reference";
  const base = prefix + "/memory/personal";
  const source = { sessionId: "db2c3238-7ba0-4f62-b8a1-1345f4f785cc", turnId: "27aeb833-b6d6-4e1b-bc3d-af43f59da66b" };
  const conflict = { id: "93953c3d-990f-4adc-9985-f098b25421db", revision: 2 };
  const candidate = { id: "f6cd27b3-8e6f-4e65-8a26-ff84b81be483", category: "DECISION",
    text: "结算周期：仓库退款次日结算", source, conflict, expiresAt: "2026-12-31T00:00:00" };
  const changedText = "结算周期：仓库退款隔日结算";
  let enabled = false;
  let revision = 0;
  let confirmed = false;
  await page.route("**/api/v2/web/**", async (route) => {
    const path = new URL(route.request().url()).pathname;
    const method = route.request().method();
    if (path === "/api/v2/web/session") return route.fulfill({ json: { headerName: "X-CSRF-TOKEN", csrfToken: "fixture" } });
    if (path === prefix + "/sessions/capabilities") return route.fulfill({ json: { continuation: true, writable: true } });
    if (path === prefix + "/sessions") return route.fulfill({ json: [] });
    if (path === prefix + "/models") return route.fulfill({ json: { choices: ["auto"] } });
    if (path === base + "/settings") {
      if (method === "PUT") {
        const request = route.request().postDataJSON();
        expect(request).toEqual({ enabled: !enabled, expectedRevision: revision });
        expect(route.request().headers()["x-csrf-token"]).toBe("fixture");
        enabled = request.enabled;
        revision++;
      }
      return route.fulfill({ json: { available: true, enabled, revision } });
    }
    if (path === base + "/candidates") return route.fulfill({ json: enabled && !confirmed ? [candidate] : [] });
    if (path === base + "/candidates/" + candidate.id) {
      expect(route.request().postDataJSON()).toEqual({ action: "ACCEPT", text: changedText, replace: conflict });
      confirmed = true;
      return route.fulfill({ json: { state: "ACCEPTED", reference: { id: conflict.id, revision: 3 } } });
    }
    if (path === base) return route.fulfill({ json: confirmed
      ? [{ ...conflict, revision: 3, category: "DECISION", text: changedText, source }] : [] });
    return route.fulfill({ status: 404, json: {} });
  });

  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/assistant");
  await page.getByRole("button", { name: "个人记忆", exact: true }).click();
  const open = page.getByRole("button", { name: "开启自动记忆" });
  await open.focus();
  await open.press("Enter");
  await expect(page.getByText("与已确认记忆 v2 冲突")).toBeVisible();
  await expect(page.getByRole("link", { name: "来源会话" })).toHaveAttribute("href", "/assistant?session=" + source.sessionId);
  await page.getByRole("button", { name: /^审\s*阅$/ }).click();
  await page.getByRole("textbox", { name: "确认内容" }).fill(changedText);
  await page.getByRole("button", { name: "确认替代旧修订" }).click();
  await expect(page.getByText(changedText, { exact: true })).toBeVisible();
  await expect(page.getByText("没有待确认记忆。")).toBeVisible();
  await page.getByRole("button", { name: "关闭自动记忆" }).click();
  await expect(page.getByRole("button", { name: "开启自动记忆" })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test("V2 项目续作在同名选项中由用户选定精确引用", async ({ page }) => {
  test.skip(process.env.BIZATLAS_V2_ASSISTANT_CONTRACT !== "1", "需要本机 V2 助手候选前端。");
  const prefix = "/api/v2/web/assistant/reference";
  const session = { id: "db2c3238-7ba0-4f62-b8a1-1345f4f785cc", label: "交易中心续作", archived: false };
  const first = { key: "27aeb833-b6d6-4e1b-bc3d-af43f59da66b", title: "交易中心", release: 81, revision: 2 };
  const second = { key: "93953c3d-990f-4adc-9985-f098b25421db", title: "交易中心", release: 81, revision: 2 };
  const turn = { id: "26d8bb2e-cc5d-47c3-9dd4-d86d927a439b", question: "继续设计交易中心",
    answer: { sequence: 81, status: "RETRIEVAL_ONLY", businessTools: { project: { status: "NEEDS_INPUT", options: [first, second] } } } };
  await page.route("**/api/v2/web/**", (route) => {
    const path = new URL(route.request().url()).pathname;
    if (path === "/api/v2/web/session") return route.fulfill({ json: { headerName: "X-CSRF-TOKEN", csrfToken: "fixture" } });
    if (path === prefix + "/sessions/capabilities") return route.fulfill({ json: { continuation: true, writable: true } });
    if (path === prefix + "/sessions") return route.fulfill({ json: [session] });
    if (path === prefix + "/models") return route.fulfill({ json: { choices: ["auto"] } });
    if (path === prefix + "/sessions/" + session.id) return route.fulfill({ json: { session, turns: [turn] } });
    return route.fulfill({ status: 404, json: {} });
  });

  await page.goto("/assistant?session=" + session.id);
  await expect(page.getByRole("button", { name: "交易中心 · 修订 2 · 27aeb833" })).toBeVisible();
  await page.getByRole("button", { name: "交易中心 · 修订 2 · 93953c3d" }).click();
  await expect(page).toHaveURL(new RegExp("projectReference=" + second.key + "&projectRevision=2&projectRelease=81"));
  await expect(page.getByText("项目依据 · R81 · 修订 2")).toBeVisible();
});
