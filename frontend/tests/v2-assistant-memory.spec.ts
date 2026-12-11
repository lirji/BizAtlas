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
