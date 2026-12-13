import { type ReactNode } from "react";
import { useQuery, type UseQueryOptions, type UseQueryResult } from "@tanstack/react-query";
import { Link, useLocation } from "react-router";
import { ApiProblem } from "./api";
import { Feedback, LoadingState } from "./components/presentation";

const webApi = "/api/v2/web";
const signIn = "/oauth2/authorization/bizatlas-v2-web";
const messages: Record<number, string> = {
  400: "请核对发行号与知识版本。",
  401: "请登录以阅读 V2 发行。",
  403: "当前账号没有阅读参考空间的权限。",
  404: "此发行、专题或知识版本已不可读。",
  429: "读取请求过于频繁，请稍后再试。",
  503: "知识权威服务暂时不可用，请稍后重试。",
};
type ReadRequest<T> = Pick<UseQueryOptions<T, ApiProblem>, "refetchOnWindowFocus" | "refetchOnReconnect"> & {
  area?: "reading" | "planning";
  // 同一路径的预读与确认后读取不能共用旧响应，尤其是离线暂停时。
  queryScope?: string;
};

export function useReading<T>(path: string, enabled = true, { area = "reading", queryScope, ...refresh }: ReadRequest<T> = {}) {
  return useQuery<T, ApiProblem>({
    queryKey: ["v2-" + area, path, ...(queryScope ? [queryScope] : [])], enabled, retry: false, gcTime: 0, staleTime: 0,
    ...refresh,
    queryFn: async ({ signal }) => {
      try {
        const response = await fetch(webApi + "/" + area + path, { signal, cache: "no-store" });
        if (!response.ok) throw new ApiProblem(response.status, "V2_READING_FAILED", messages[response.status] || messages[503]);
        return await response.json();
      } catch (issue) {
        if (signal.aborted || issue instanceof ApiProblem) throw issue;
        throw new ApiProblem(503, "V2_READING_UNAVAILABLE", messages[503]);
      }
    },
  });
}

export function ReadResult<T>({ state, children, errors = messages }: {
  state: UseQueryResult<T, ApiProblem>; children: (data: T) => ReactNode; errors?: Record<number, string>;
}) {
  const location = useLocation();
  if (state.isPending || state.isFetching) return <LoadingState />;
  if (state.error) return <Feedback error message={errors[state.error.status] || state.error.message}>
    {state.error.status === 401 ? <a className="primary-button" href={signIn}
      onClick={() => sessionStorage.setItem("bizatlas-v2-reading-return", location.pathname + location.search + location.hash)}>登录 V2</a>
      : state.error.status === 503 || state.error.status === 429
        ? <button className="button" onClick={() => state.refetch()}>重试读取</button>
        : <Link className="button" to="/map/atlas">返回业务地图</Link>}
  </Feedback>;
  return state.data ? children(state.data) : null;
}
