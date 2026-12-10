import { createReadStream } from "node:fs";
import { lstat, realpath } from "node:fs/promises";
import { createServer, get } from "node:http";
import { extname, resolve, sep } from "node:path";

const upstream = "http://127.0.0.1:15173";
const signIn = "/oauth2/authorization/bizatlas-v2-web";
const sessionCookie = "BIZATLAS_V2_PREVIEW_SESSION=";
const port = Number(process.argv[3] ?? "15174");
if (!process.argv[2] || !Number.isInteger(port) || port < 1024 || port > 65_535 || port === 15173) {
  throw new Error("用法 node frontend/scripts/preview-v2-ui.mjs <冻结 Web 目录> [本机预览端口]");
}
const root = await realpath(resolve(process.argv[2]));
const types = {
  ".html": "text/html; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".woff2": "font/woff2",
};

function answer(response, status, message) {
  response.writeHead(status, { "Content-Type": "text/plain; charset=utf-8" }).end(message);
}

const server = createServer(async (request, response) => {
  response.setHeader("Cache-Control", "no-store");
  response.setHeader("X-Content-Type-Options", "nosniff");
  response.setHeader("Referrer-Policy", "same-origin");
  if (!["GET", "HEAD"].includes(request.method)) {
    return answer(response, 405, "只读预览，业务操作请使用日常入口。");
  }
  const requested = new URL(request.url, `http://127.0.0.1:${port}`);
  if (request.headers.host !== requested.host || requested.host !== `127.0.0.1:${port}`) {
    return answer(response, 421, "请使用预览的本机地址。");
  }
  if (requested.pathname === signIn) return response.writeHead(302, { Location: upstream + signIn }).end();
  if (requested.pathname.startsWith("/api/v2/web/")) {
    // 仅转发当前浏览器已有的业务会话和只读请求，由日常 Gateway 重新验证权限。
    // 日常 Gateway 可在首次读取会话时轮换标识，预览只回送同主机的 Gateway 会话 Cookie。
    const target = new URL(upstream);
    target.pathname = requested.pathname;
    target.search = requested.search;
    const proxy = get(target, {
      headers: { cookie: request.headers.cookie ?? "", accept: request.headers.accept ?? "*/*" },
      timeout: 20_000,
    }, (result) => {
      const status = result.statusCode ?? 503;
      if (status >= 300 && status < 400) {
        result.resume();
        return answer(response, 401, "请先登录日常入口，再返回预览。");
      }
      const cookies = result.headers["set-cookie"]?.filter((value) => value.startsWith(sessionCookie));
      if (cookies?.length) response.setHeader("Set-Cookie", cookies);
      response.writeHead(status, { "Content-Type": result.headers["content-type"] ?? "application/octet-stream" });
      if (request.method === "HEAD") {
        result.resume();
        response.end();
      } else result.pipe(response);
    });
    proxy.on("timeout", () => proxy.destroy());
    proxy.on("error", () => {
      if (response.headersSent) response.destroy();
      else answer(response, 503, "日常读取暂时不可用。");
    });
    response.on("close", () => proxy.destroy());
    return;
  }
  if (requested.pathname.startsWith("/api/")) return answer(response, 404, "此预览仅支持 V2。");
  try {
    const file = requested.pathname.startsWith("/assets/")
      ? resolve(root, "." + decodeURIComponent(requested.pathname))
      : resolve(root, "index.html");
    if (!file.startsWith(root + sep) || !(await lstat(file)).isFile() || await realpath(file) !== file) {
      return answer(response, 404, "前端资源不存在。");
    }
    response.writeHead(200, { "Content-Type": types[extname(file)] ?? "application/octet-stream" });
    if (request.method === "HEAD") response.end();
    else createReadStream(file).pipe(response);
  } catch {
    answer(response, 404, "前端资源不存在。");
  }
});

server.listen(port, "127.0.0.1", () => console.log(`BizAtlas V2 只读预览 http://127.0.0.1:${port}`));
