import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "./tests",
  fullyParallel: false,
  workers: 1,
  use: {
    baseURL: process.env.BIZATLAS_WEB_ORIGIN || "http://127.0.0.1:15173",
    viewport: { width: 1440, height: 960 },
    launchOptions: { executablePath: process.env.BIZATLAS_CHROMIUM_PATH },
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
  },
});
