import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

const proxy = {
  "/api": {
    target: process.env.BIZATLAS_API_ORIGIN || "http://127.0.0.1:18701",
    changeOrigin: true,
  },
};

export default defineConfig({
  plugins: [react()],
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
