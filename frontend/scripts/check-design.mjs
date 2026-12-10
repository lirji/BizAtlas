import { readdirSync, readFileSync } from "node:fs";
import { join, relative } from "node:path";
import { fileURLToPath } from "node:url";
import postcss from "postcss";

const source = fileURLToPath(new URL("../src/", import.meta.url));
const tokenFile = fileURLToPath(new URL("../src/styles/tokens.css", import.meta.url));
const tokens = new Map();
const errors = [];
const allowedPageValues = new Set(["--tree-depth", "--lanes"]);
const variablePattern = /var\(\s*(--[\w-]+)/g;
const literalColor = /#[0-9a-f]{3,8}\b|\b(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color)\(/i;
const colorProperty = /(^color$|color$|^fill$|^stroke$)/;
const roleProperty = /^(?:font(?:-family|-size|-weight)?|line-height|(?:row-|column-)?gap|padding(?:-.+)?|margin(?:-.+)?|border(?:-.+)?-radius|(?:box|text)-shadow|z-index)$/;
const neutral = new Set(["0", "auto", "none", "normal", "inherit", "initial", "revert", "unset", "transparent", "currentcolor"]);

function report(file, line, message) {
  errors.push(`${relative(source, file)}:${line} ${message}`);
}

function filesIn(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
    const path = join(directory, entry.name);
    return entry.isDirectory() ? filesIn(path) : [path];
  });
}

function checkVariables(file, line, value) {
  for (const [, name] of value.matchAll(variablePattern)) {
    if (!tokens.has(name) && !allowedPageValues.has(name)) report(file, line, `未定义 ${name}`);
  }
}

const tokenStyles = postcss.parse(readFileSync(tokenFile, "utf8"), { from: tokenFile });
tokenStyles.walkDecls(/^--/, (decl) => {
  if (!tokens.has(decl.prop)) tokens.set(decl.prop, decl.value);
});

for (const file of filesIn(source)) {
  if (!/\.(?:css|tsx?)$/.test(file)) continue;
  const code = readFileSync(file, "utf8");
  if (file.endsWith(".css")) {
    const sheet = postcss.parse(code, { from: file });
    sheet.walkDecls((decl) => {
      const { prop, value } = decl;
      const line = decl.source.start.line;
      checkVariables(file, line, value);
      if (file === tokenFile) return;
      const previous = decl.prev();
      if (previous?.type === "comment" && /^design-exception:\s*\S.{7,}$/.test(previous.text)) return;
      const usesNamedBackground = prop === "background" && /^[a-z]+$/i.test(value);
      if (literalColor.test(value) || ((colorProperty.test(prop) || usesNamedBackground)
        && !value.includes("var(") && !neutral.has(value.toLowerCase()))) {
        report(file, line, `${prop} 使用语义颜色变量`);
      }
      const withoutVariables = value.replace(/var\([^)]*\)/g, "").trim();
      const fixedValues = /(?:^|[,(\s])-?(?:\d*\.)?\d+(?:px|rem|em|ms)\b/;
      const fluidValues = /(?:^|[,(\s])-?(?:\d*\.)?\d+(?:vh\b|vw\b|%)/;
      const isTokenExpression = value.includes("var(") && !fixedValues.test(withoutVariables)
        && (!fluidValues.test(withoutVariables) || value.includes("clamp(var(--space-"));
      if (roleProperty.test(prop) && !isTokenExpression && withoutVariables && !withoutVariables.split(/\s+/).every((part) => neutral.has(part))) {
        report(file, line, `${prop} 使用全局设计变量`);
      }
    });
    sheet.walkAtRules("media", (rule) => {
      checkVariables(file, rule.source.start.line, rule.params);
      if (/\b(?:min-|max-)?width\s*:\s*\d|\bwidth\s*[<>]=?\s*\d/.test(rule.params)) {
        report(file, rule.source.start.line, "响应式媒体查询使用 --bp-*");
      }
    });
  } else if (/\.tsx?$/.test(file)) {
    // JSX 允许尺寸、布局数据和结构属性，常见的 JSX 硬编码颜色和排版仍纳入检查。
    code.split("\n").forEach((line, index) => {
      for (const match of line.matchAll(/\b(?:fill|stroke|color|background(?:Color)?)\s*(?:=|:)\s*["']([^"']+)["']/g)) {
        if (!neutral.has(match[1].toLowerCase()) && !match[1].startsWith("var(") && !match[1].startsWith("url(")) {
          report(file, index + 1, "展示颜色使用语义变量");
        }
      }
      if (/\b(?:fontSize|fontFamily|fontWeight|lineHeight|borderRadius|boxShadow|zIndex)\s*:\s*(?:\d|["'](?!var\())/.test(line)) {
        report(file, index + 1, "内联排版或视觉配置使用全局设计变量");
      }
    });
  }
}

// 使用文本实际相邻的表面色，包含控件边框、焦点与图形连线。
const contrastPairs = [
  ["color-text-heading", "color-bg-surface", 4.5],
  ["color-text-primary", "color-bg-page", 4.5],
  ["color-text-primary", "color-bg-surface", 4.5],
  ["color-text-secondary", "color-bg-surface", 4.5],
  ["color-text-secondary", "color-bg-page", 4.5],
  ["color-text-secondary", "color-bg-subtle", 4.5],
  ["color-primary", "color-primary-light", 4.5],
  ["color-primary", "color-bg-surface", 4.5],
  ["color-text-inverse", "color-primary", 4.5],
  ["color-text-inverse", "color-brand-strong", 4.5],
  ["color-success-text", "color-success-bg", 4.5],
  ["color-warning-text", "color-warning-bg", 4.5],
  ["color-danger-text", "color-danger-bg", 4.5],
  ["color-border-control", "color-bg-surface", 3],
  ["color-focus", "color-bg-page", 3],
  ["color-diagram-edge", "color-bg-surface", 3],
  ["color-atlas-ink", "color-atlas-canvas", 4.5],
  ["color-atlas-ink", "color-bg-surface", 4.5],
  ["color-atlas-text", "color-bg-surface", 4.5],
  ["color-atlas-muted", "color-atlas-canvas", 4.5],
  ["color-atlas-muted", "color-primary-wash", 4.5],
  ["color-atlas-primary", "color-bg-surface", 4.5],
  ["color-text-inverse", "color-atlas-primary", 4.5],
];

function luminance(name) {
  const value = tokens.get(`--${name}`);
  if (!value || !/^#[0-9a-f]{6}$/i.test(value)) {
    throw new Error(`对比度检查需要 ${name} 为六位十六进制颜色，实际为 ${value}`);
  }
  const linear = value.slice(1).match(/../g).map((part) => {
    const channel = parseInt(part, 16) / 255;
    return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
  });
  return linear[0] * 0.2126 + linear[1] * 0.7152 + linear[2] * 0.0722;
}

for (const [foreground, surface, minimum] of contrastPairs) {
  const levels = [luminance(foreground), luminance(surface)];
  const ratio = (Math.max(...levels) + 0.05) / (Math.min(...levels) + 0.05);
  if (ratio < minimum) report(tokenFile, 1, `${foreground} 与 ${surface} 对比度 ${ratio.toFixed(2)}，要求 ${minimum}`);
}

if (errors.length) {
  console.error(errors.join("\n"));
  process.exitCode = 1;
} else {
  console.log(`Design System 样式检查通过 · ${tokens.size} 项变量 · ${contrastPairs.length} 组语义对比度`);
}
