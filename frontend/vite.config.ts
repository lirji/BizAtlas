import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

const browserGateway = process.env.BIZATLAS_V2_WEB_ORIGIN;
const browserPreview = process.env.VITE_BIZATLAS_V2_WEB_PREVIEW === "true"
  || process.env.VITE_BIZATLAS_V2_GOVERNANCE === "true"
  || process.env.VITE_BIZATLAS_V2_ACCOUNT === "true"
  || process.env.VITE_BIZATLAS_V2_READING === "true";
const browserPort = browserGateway?.match(/^http:\/\/127\.0\.0\.1:([1-9]\d{0,4})$/)?.[1];
if (browserPreview && (!browserPort || Number(browserPort) > 65_535)) {
  throw new Error("V2 浏览器预览需要配置回环网关地址");
}
const browserProxy = browserPreview && browserGateway
  ? Object.fromEntries([
      "/api/v2/web",
      "/oauth2/authorization/bizatlas-v2-web",
      "/login/oauth2/code/bizatlas-v2-web",
    ].map((path) => [path, { target: browserGateway, changeOrigin: false }]))
  : {};
const proxy = {
  ...browserProxy,
  "/api": {
    target: process.env.BIZATLAS_API_ORIGIN || "http://127.0.0.1:18701",
    changeOrigin: true,
  },
};

export default defineConfig({
  plugins: [react()],
  cacheDir: browserPreview ? fileURLToPath(new URL("../.runtime/bizatlas-v2/vite-preview-cache/", import.meta.url)) : undefined,
  css: {
    postcss: {
      plugins: [{
        postcssPlugin: "bizatlas-breakpoints",
        AtRule: {
          media(rule, { result }) {
            if (!rule.params.includes("var(--bp-")) return;
            const tokenFile = new URL("./src/styles/tokens.css", import.meta.url);
            const breakpointEntries = readFileSync(tokenFile, "utf8").matchAll(/--(bp-[\w-]+):\s*(\d+px)\s*;/g);
            const breakpoints = new Map(Array.from(breakpointEntries, ([, name, value]) => [name, value]));
            result.messages.push({ type: "dependency", plugin: "bizatlas-breakpoints", file: fileURLToPath(tokenFile) });
            rule.params = rule.params.replace(/var\(--(bp-[\w-]+)\)/g, (_, name: string) => {
              const value = breakpoints.get(name);
              if (!value) throw rule.error(`未定义的响应式断点 --${name}`);
              return value;
            });
          },
        },
      }],
    },
  },
  server: {
    host: "127.0.0.1",
    port: 15173,
    strictPort: true,
    proxy,
    fs: { allow: [".."] },
  },
  preview: { host: "127.0.0.1", port: 15173, strictPort: true, proxy },
});
