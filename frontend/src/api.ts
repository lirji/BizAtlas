import { useQuery } from "@tanstack/react-query";
import type { Ref, Session } from "./contracts";

export class ApiProblem extends Error {
  status: number;
  code: string;
  constructor(status: number, code: string, message: string) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

async function request(path: string, init?: RequestInit): Promise<Response> {
  const response = await fetch("/api/v1" + path, {
    credentials: "same-origin",
    ...init,
  });
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new ApiProblem(
      response.status,
      body.code || "HTTP_ERROR",
      body.message || body.title || "暂时无法读取，请重试",
    );
  }
  return response;
}

export async function api<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await request(path, init);
  return response.status === 204 ? (undefined as T) : response.json();
}

async function csrf() {
  return api<{ token: string; headerName: string }>("/session/csrf");
}

export async function mutateApi<T>(path: string, method: "POST" | "PUT", data: object | FormData, additionalHeaders?: Record<string, string>): Promise<T> {
  const token = await csrf();
  const headers: Record<string, string> = { ...additionalHeaders, [token.headerName]: token.token };
  if (!(data instanceof FormData)) headers["Content-Type"] = "application/json";
  return api<T>(path, { method, headers, body: data instanceof FormData ? data : JSON.stringify(data) });
}

export async function researchPackRequest(path: string, selection: Record<string, unknown>) {
  const token = await csrf();
  return request(path, {
    method: "POST",
    headers: { "Content-Type": "application/json", [token.headerName]: token.token },
    body: JSON.stringify(selection),
  });
}

export async function login(username: string, password: string) {
  const token = await csrf();
  return api<Session>("/session", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      [token.headerName]: token.token,
    },
    body: JSON.stringify({ username, password }),
  });
}

export async function logout() {
  const token = await csrf();
  await api("/session", {
    method: "DELETE",
    headers: { [token.headerName]: token.token },
  });
}

export function useRead<T>(path: string, enabled = true) {
  return useQuery<T, ApiProblem>({
    queryKey: [path],
    queryFn: () => api<T>(path),
    retry: false,
    enabled,
    staleTime: 0,
  });
}

export const refLink = (ref: Pick<Ref, "id" | "version">, release?: number) =>
  "/knowledge/" +
  encodeURIComponent(ref.id) +
  "/" +
  ref.version +
  (release ? "?release=" + release : "");
export const currentLink = (id: string) =>
  "/knowledge/" + encodeURIComponent(id);

export async function streamApi(path: string, body: object, signal: AbortSignal,
                                onEvent: (event: string, data: unknown) => void) {
  const token = await csrf();
  const response = await request(path, {
    method: "POST", signal,
    headers: { "Content-Type": "application/json", Accept: "text/event-stream", [token.headerName]: token.token },
    body: JSON.stringify(body),
  });
  await readStreamEvents(response, onEvent);
}

/** 浏览器会话与既有助手客户端使用同一套 SSE 报文解析。 */
export async function readStreamEvents(response: Response, onEvent: (event: string, data: unknown) => void) {
  if (!response.body || !response.headers.get("content-type")?.includes("text/event-stream")) {
    throw new ApiProblem(502, "STREAM_FAILED", "生成连接未返回有效事件，请重试");
  }
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
  let pending = "";
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      pending += value;
      let delimiter: RegExpExecArray | null;
      while ((delimiter = /\r?\n\r?\n/.exec(pending))) {
        const frame = pending.slice(0, delimiter.index);
        pending = pending.slice(delimiter.index + delimiter[0].length);
        const lines = frame.split(/\r?\n/);
        const event = lines.find((line) => line.startsWith("event:"))?.slice(6).trim();
        const data = lines.filter((line) => line.startsWith("data:")).map((line) => line.slice(5).trimStart()).join("\n");
        if (event && data) onEvent(event, JSON.parse(data));
      }
      if (pending.length > 512 * 1024) throw new ApiProblem(502, "STREAM_FAILED", "生成连接返回了过大的事件，请重试");
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}
