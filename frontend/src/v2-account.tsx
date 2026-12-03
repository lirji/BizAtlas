import { useRef, useState } from "react";
import { Button, Input, Popconfirm, Space, Tag } from "antd";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router";

import { ApiProblem } from "./api";
import { Feedback, LoadingState, PageHeader } from "./components/presentation";
import "./styles/workspaces.css";

const account = "/account";
const workspaces = account + "/workspaces";
const readers = account + "/reference/readers";
const queryKey = ["v2-account"] as const;
const scopeLabels: Record<string, string> = { PERSONAL: "个人空间", TEAM: "团队空间", REFERENCE: "参考空间" };
const roleLabels: Record<string, string> = { OWNER: "所有者", ADMIN: "管理员", READER: "读者" };
const messages: Record<number, string> = {
  400: "请检查账号或请求参数。",
  401: "请登录以查看账号和空间。",
  403: "当前登录身份无法访问此功能。",
  404: "未找到可执行此操作的账号。",
  409: "该请求已用于另一项变更。",
  503: "账号服务暂时不可用，请重试。",
};
const unbound = "AUTHORITY_ACCOUNT_UNBOUND";

type Profile = { login: string; spaces: Workspace[]; nextAfter: string | null; canManageReferenceReaders: boolean };
type Workspace = { key: string; name: string; type: string; role: string };
type Readers = { logins: string[]; nextAfter: string | null };
type Change = { login: string; granted: boolean; changed: boolean };
type Csrf = { headerName: string; csrfToken: string };

async function request<T>(path: string, options?: RequestInit): Promise<T> {
  try {
    const response = await fetch("/api/v2/web" + path, { cache: "no-store", ...options });
    if (!response.ok) {
      const type = response.headers.get("content-type") || "";
      const problem = type.includes("application/problem+json") ? await response.json() : {};
      throw new ApiProblem(response.status, problem.code ?? "V2_ACCOUNT_REQUEST_FAILED", problem.code === unbound
        ? "当前登录身份尚未绑定可用的 BizAtlas 账号。" : (messages[response.status] || messages[503]));
    }
    if (response.status === 204) return undefined as T;
    return await response.json();
  } catch (error) {
    if (options?.signal?.aborted || error instanceof ApiProblem) throw error;
    throw new ApiProblem(503, "V2_ACCOUNT_UNAVAILABLE", messages[503]);
  }
}

function usePage<T>(path: string) {
  const [cursors, setCursors] = useState<string[]>([]);
  const cursor = cursors.at(-1);
  const result = useQuery<T, ApiProblem>({ queryKey: [...queryKey, path, cursor], staleTime: 0, gcTime: 0, retry: false,
    queryFn: ({ signal }) => request(path + (cursor ? "?" + new URLSearchParams({ after: cursor }) : ""), { signal }) });
  return {
    result,
    previous: cursors.length ? () => setCursors((prior) => prior.slice(0, -1)) : undefined,
    next: (after: string) => setCursors((prior) => [...prior, after]),
    first: () => setCursors([]),
  };
}

function Paging({ previous, next, after }: { previous?: () => void; next: (after: string) => void; after: string | null }) {
  if (!previous && !after) return null;
  return <Space>
    <Button disabled={!previous} onClick={previous}>上一页</Button>
    <Button disabled={!after} onClick={() => { if (after) next(after); }}>下一页</Button>
  </Space>;
}

function AccountError({ error, retry }: { error: ApiProblem; retry: () => void }) {
  return <Feedback error message={error.message}>
    {error.status === 401 ? <a className="primary-button" href="/oauth2/authorization/bizatlas-v2-web"
      onClick={() => sessionStorage.setItem("bizatlas-v2-reading-return", account)}>登录 V2</a>
      : <Button onClick={retry}>重新读取</Button>}
  </Feedback>;
}

export default function V2Account() {
  const { result, previous, next } = usePage<Profile>(workspaces);
  const profile = result.data;
  const signOut = useMutation<void, ApiProblem>({
    mutationFn: async () => {
      const csrf = await request<Csrf>("/session");
      return request<void>("/logout", { method: "POST", headers: { [csrf.headerName]: csrf.csrfToken } });
    },
    onSuccess: () => window.location.reload(),
  });
  const actions = profile || result.error?.status === 403
    ? <Button onClick={() => signOut.mutate()} loading={signOut.isPending}>退出此会话</Button> : null;
  return <div className="workspace-stack">
    <PageHeader title="我的账号与授权空间" actions={actions} />
    {signOut.error && <AccountError error={signOut.error} retry={() => signOut.mutate()} />}
    {result.isPending && <LoadingState />}
    {result.error && <AccountError error={result.error} retry={() => void result.refetch()} />}
    {profile && !result.error && <>
      <section className="workspace-panel">
        <h2>账号</h2>
        <p className="workspace-lines">{profile.login}</p>
      </section>
      <section className="workspace-panel">
        <h2>授权空间</h2>
        {profile.spaces.length ? <ul className="workspace-list">{profile.spaces.map((space) => <li key={space.key}>
          <div className="workspace-lines"><strong>{space.name}</strong>
            <p>{scopeLabels[space.type] || space.type} · {space.key}</p></div>
          <Space wrap>
            <Tag>{roleLabels[space.role] || space.role}</Tag>
            {space.key === "reference" && import.meta.env.VITE_BIZATLAS_V2_READING === "true" &&
              <Link to="/map/atlas">打开业务地图</Link>}
          </Space>
        </li>)}</ul> : <Feedback message="当前没有可访问的空间。" />}
        <Paging previous={previous} next={next} after={profile.nextAfter} />
      </section>
      {profile.canManageReferenceReaders && <ReaderManager />}
    </>}
  </div>;
}

function ReaderManager() {
  const { result, previous, next, first } = usePage<Readers>(readers);
  const [login, setLogin] = useState("");
  const change = useRef<(Pick<Change, "login" | "granted"> & { key: string }) | undefined>(undefined);
  const cache = useQueryClient();
  const save = useMutation<Change, ApiProblem, Pick<Change, "login" | "granted">>({
    mutationFn: async (target) => {
      let command = change.current;
      if (!command || command.login !== target.login || command.granted !== target.granted) {
        command = { ...target, key: crypto.randomUUID() };
        change.current = command;
      }
      const csrf = await request<Csrf>("/session");
      return request(readers, {
        method: "PUT", body: JSON.stringify(target),
        headers: { [csrf.headerName]: csrf.csrfToken, "Content-Type": "application/json", "Idempotency-Key": command.key },
      });
    },
    onSuccess: () => {
      change.current = undefined;
      setLogin("");
      first();
      void cache.invalidateQueries({ queryKey });
    },
  });
  return <section className="workspace-panel">
    <h2>参考空间读者</h2>
    {result.isPending && <LoadingState />}
    {result.error && <AccountError error={result.error} retry={() => void result.refetch()} />}
    {result.data && !result.error && <>
      <form className="workspace-filters" onSubmit={(event) => {
        event.preventDefault();
        if (login.trim() && !save.isPending) save.mutate({ login: login.trim(), granted: true });
      }}>
        <Input aria-label="待授权的 BizAtlas 账号" value={login} maxLength={191} required
          placeholder="输入已绑定的 BizAtlas 账号" onChange={(event) => setLogin(event.target.value)} />
        <Button type="primary" htmlType="submit" disabled={!login.trim()} loading={save.isPending && save.variables.granted}>授予读者权限</Button>
      </form>
      {save.error && <AccountError error={save.error} retry={() => save.mutate(save.variables)} />}
      {save.data && <p role="status">{save.data.login} 的读者权限已{save.data.granted ? "授予" : "撤销"}。</p>}
      {result.data.logins.length ? <ul className="workspace-list">{result.data.logins.map((name) => <li key={name}>
        <span className="workspace-lines">{name}</span>
        <Popconfirm title={`撤销 ${name} 的参考空间读者权限？`} okText="撤销" cancelText="取消"
          onConfirm={() => save.mutate({ login: name, granted: false })}>
          <Button danger disabled={save.isPending} aria-label={`撤销 ${name} 的读者权限`}>撤销权限</Button>
        </Popconfirm>
      </li>)}</ul> : <Feedback message="当前没有参考空间读者。" />}
      <Paging previous={previous} next={next} after={result.data.nextAfter} />
    </>}
  </section>;
}
