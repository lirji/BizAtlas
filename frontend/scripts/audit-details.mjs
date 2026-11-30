// Load the real web application and compare rendered projections with the exact-version API inventory.
import { chromium } from "playwright";
import { readFileSync, writeFileSync } from "node:fs";

const [inventoryPath, reportPath] = process.argv.slice(2);
if (!inventoryPath || !reportPath) throw new Error("Usage: node frontend/scripts/audit-details.mjs <api-inventory.json> <browser-report.json>");
const inventory = JSON.parse(readFileSync(inventoryPath, "utf8"));
const origin = process.env.BIZATLAS_WEB_ORIGIN || "http://127.0.0.1:15173";
const env = readFileSync(new URL("../../.runtime/local.env", import.meta.url), "utf8");
const password = env.match(/^BIZATLAS_LOCAL_PASSWORD=(.*)$/m)?.[1];
if (!password) throw new Error("Local owner account is unavailable");

const browser = await chromium.launch();
try {
  const context = await browser.newContext({ viewport: { width: 1280, height: 900 } });
  const signin = await context.newPage();
  await signin.goto(origin);
  await signin.getByLabel("账号", { exact: true }).fill("owner");
  await signin.getByLabel("密码", { exact: true }).fill(password);
  await signin.getByRole("button", { name: "登录", exact: true }).click();
  await signin.getByRole("navigation", { name: "主导航" }).waitFor();
  await signin.close();

  const results = {};
  const entries = Object.entries(inventory.items);
  let cursor = 0;
  async function sweep() {
    const page = await context.newPage();
    while (cursor < entries.length) {
      const [exact, row] = entries[cursor++];
      const [id, version] = exact.split("@");
      try {
        await page.goto(`${origin}/knowledge/${encodeURIComponent(id)}/${version}?release=${inventory.release}`, { waitUntil: "domcontentloaded" });
        await page.getByRole("heading", { name: row.title, level: 1, exact: true }).waitFor({ timeout: 6000 });
        results[exact] = await page.evaluate(() => ({
          heading: document.querySelector("h1")?.textContent,
          body: Boolean(document.querySelector("#content :is(.sections, .reader-decision, .reader-sequence, .flow-article, .reader-prototype-outline)")),
          reading: Boolean(document.querySelector("#reading")),
          preview: Boolean(document.querySelector("#preview")),
          prototype: Boolean(document.querySelector(".design-prototype")),
          evidence: Boolean(document.querySelector("#evidence")),
          overflow: document.documentElement.scrollWidth - document.documentElement.clientWidth,
        }));
      } catch (error) {
        results[exact] = { error: error.message.split("\n")[0] };
      }
    }
    await page.close();
  }
  await Promise.all(Array.from({ length: 4 }, sweep));
  writeFileSync(reportPath, JSON.stringify({ release: inventory.release, items: results }, null, 2) + "\n");
  const failures = Object.entries(results).filter(([exact, actual]) => {
    const row = inventory.items[exact];
    return actual.error || actual.heading !== row.title || !actual.body || !actual.evidence || actual.overflow > 1
      || row.reading !== actual.reading || row.preview !== actual.preview || row.prototype !== actual.prototype;
  });
  console.log(`R${inventory.release}: ${entries.length - failures.length}/${entries.length} exact pages matched the visible projection`);
  if (failures.length) {
    console.error(failures.slice(0, 12));
    process.exitCode = 1;
  }
} finally {
  await browser.close();
}
