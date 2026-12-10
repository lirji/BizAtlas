import { useEffect, useRef, type ReactNode } from "react";
import { useQuery } from "@tanstack/react-query";
import { Navigate, useLocation } from "react-router";
import { Feedback, LoadingState } from "./components/presentation";

const signIn = "/oauth2/authorization/bizatlas-v2-web";
const loginPath = "/login";
const signedOutParam = "signedOut";
export const v2SignedOutPath = `${loginPath}?${signedOutParam}=1`;
export const v2DirectLoginEnabled = import.meta.env.VITE_BIZATLAS_V2_DIRECT_LOGIN === "true";
export const v2ReadingReturnKey = "bizatlas-v2-reading-return";

export function V2BrowserEntry({ children }: { children: ReactNode }) {
  const { pathname, search, hash } = useLocation();
  const loginParams = pathname === loginPath ? new URLSearchParams(search) : null;
  const loginError = loginParams?.has("error");
  const signedOut = loginParams?.get(signedOutParam) === "1";
  // 用户明确退出后等待再次登录，避免 Keycloak 的单点会话立即恢复本地会话。
  const manualSignIn = loginError || signedOut;
  const destination = pathname === loginPath ? "/" : pathname + search + hash;
  const redirecting = useRef(false);
  const session = useQuery({
    queryKey: ["v2-entry-session"],
    enabled: !manualSignIn,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: async ({ signal }) => {
      const response = await fetch("/api/v2/web/session", { signal, cache: "no-store" });
      if (response.status === 401) return "anonymous";
      if (response.status === 200 && response.headers.get("content-type")?.includes("application/json")) {
        return "authenticated";
      }
      throw new Error("无法确认 V2 会话。");
    },
  });

  useEffect(() => {
    if (manualSignIn || session.data !== "anonymous" || redirecting.current) return;
    redirecting.current = true;
    // Keycloak 完成授权后先回到网关的默认页面，再恢复同一标签页的业务位置。
    sessionStorage.setItem(v2ReadingReturnKey, destination);
    window.location.replace(signIn);
  }, [destination, manualSignIn, session.data]);

  if (manualSignIn) return <Feedback error={loginError} message={loginError ? "V2 登录未完成，请重新登录。" : "已退出 V2 会话。"}>
    <a className="primary-button" href={signIn} onClick={() => {
      if (signedOut) sessionStorage.setItem(v2ReadingReturnKey, "/");
    }}>重新登录 V2</a>
  </Feedback>;
  if (session.error) return <Feedback error message="暂时无法连接 V2 登录服务。">
    <button className="button" onClick={() => void session.refetch()}>重新连接</button>
  </Feedback>;
  if (session.data !== "authenticated") return <LoadingState message="正在连接 V2 登录服务…" />;
  return pathname === loginPath ? <Navigate replace to="/" /> : children;
}
