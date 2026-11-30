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

export async function mutateApi<T>(path: string, method: "POST" | "PUT", data: object | FormData): Promise<T> {
  const token = await csrf();
  const headers: Record<string, string> = { [token.headerName]: token.token };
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
