import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { chromium } from "../frontend/node_modules/playwright/index.mjs";

const [input, output] = process.argv.slice(2);
const report = JSON.parse(readFileSync(input, "utf8"));
const origin = process.env.BIZATLAS_BROWSER_ORIGIN ?? "http://127.0.0.1:15173";
const passwordKey = "BIZATLAS_LOCAL_PASSWORD=";
const password = readFileSync(".runtime/local.env", "utf8").split("\n")
  .find(line => line.startsWith(passwordKey)).slice(passwordKey.length);
const browser = await chromium.launch();

async function examine(context, row, width) {
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  try {
    await page.setViewportSize({ width, height: 900 });
    const [topic] = row.primary.split(".");
    const url = `${origin}/map/${topic}?module=module.${row.primary}&release=${report.release}`;
    await page.goto(url, { waitUntil: "domcontentloaded" });
    const module = page.locator(".system-workspace");
    await module.getByRole("heading", { name: "业务全景", exact: true }).waitFor();
    const title = await module.getByRole("heading", { level: 1 }).innerText();
    await module.getByRole("tab", { name: "功能与设计", exact: true }).click();
    await module.getByRole("tab", { name: /页面设计参考/ }).click();
    if (!row.reading) {
      return { id: row.id, title, width, reading: null, read: false };
    }
    const [stable, version] = row.reading.split("@");
    await page.goto(`${origin}/knowledge/${stable}/${version}?release=${report.release}`, { waitUntil: "domcontentloaded" });
    await page.getByRole("heading", { name: row.keyword, exact: true, level: 1 }).waitFor();
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), width);
    return { id: row.id, title, width, reading: row.reading, read: true };
  } catch (error) {
    return { id: row.id, width, read: false, error: String(error).split("\n")[0] };
  } finally {
    await page.close();
  }
}

try {
  const context = await browser.newContext();
  const login = await context.newPage();
  await login.goto(origin);
  await login.getByLabel("账号", { exact: true }).fill("owner");
  await login.getByLabel("密码", { exact: true }).fill(password);
  await login.getByRole("button", { name: "登录", exact: true }).click();
  await login.getByRole("button", { name: "账号菜单" }).waitFor();
  await login.close();
  const results = [];
  await Promise.all(Array.from({ length: 4 }, async (_, worker) => {
    for (let i = worker; i < report.tasks.length; i += 4) {
      const width = report.tasks[i].primary.startsWith("c-end.") || i === 6 ? 390 : 1440;
      results.push(await examine(context, report.tasks[i], width));
    }
  }));
  results.sort((a, b) => a.id.localeCompare(b.id));
  writeFileSync(output, JSON.stringify({ release: report.release, tasks: results }, null, 2) + "\n");
  for (const row of results) console.log(row.id, row.read ? "已读精确知识" : "未完成", row.title ?? row.error);
} finally {
  await browser.close();
}
