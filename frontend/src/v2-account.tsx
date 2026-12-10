import { useRef, useState } from "react";
import { Button, Input, Popconfirm, Select, Space, Tag } from "antd";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router";

import { ApiProblem } from "./api";
import { Breadcrumb, Feedback, Icon, LoadingState, PageHeader, TableScroll } from "./components/presentation";
import { v2DirectLoginEnabled, v2SignedOutPath } from "./v2-browser-entry";
import "./styles/workspaces.css";
import "./styles/v2-plan-account.css";

const account = "/account";
const workspaces = account + "/workspaces";
const readers = account + "/reference/readers";
const queryKey = ["v2-account"] as const;
const TEAM = "TEAM";
const REFERENCE = "REFERENCE";
const ADMIN = "ADMIN";
const ROLE_CHANGE = "role";
const scopeLabels: Record<string, string> = { PERSONAL: "个人空间", [TEAM]: "团队空间", [REFERENCE]: "参考空间" };
const teamRoleLabels = { ADMIN: "管理员", READER: "读者", EDITOR: "编辑", CONTENT_OWNER: "内容负责人", REVIEWER: "审核员", PUBLISHER: "发行员" };
const roleLabels: Record<string, string> = { OWNER: "所有者", ...teamRoleLabels };
const domainRoles: TeamRole[] = ["CONTENT_OWNER", "REVIEWER", "PUBLISHER"];
const messages: Record<number, string> = {
  400: "请检查账号或请求参数。",
  401: "请登录以查看账号和空间。",
  403: "当前登录身份无法访问此功能。",
  404: "未找到可执行此操作的账号。",
  409: "该请求已用于另一项变更。",
  503: "账号服务暂时不可用，请重试。",
};
const unbound = "AUTHORITY_ACCOUNT_UNBOUND";

type Profile = { login: string; spaces: Workspace[]; nextAfter: string | null; canManageReferenceReaders: boolean; canManageTeamRoles?: boolean };
type Workspace = { key: string; name: string; type: string; role: string; taskAccess?: boolean; reviewAccess?: boolean };
type Readers = { logins: string[]; nextAfter: string | null };
type Change = { login: string; granted: boolean; changed: boolean };
type Csrf = { headerName: string; csrfToken: string };
type TeamRole = keyof typeof teamRoleLabels;
type Assignment = { login: string; role: TeamRole; domain: string; canRevoke: boolean };
type TeamRoles = { assignments: Assignment[]; nextAfter: string | null; canChangeRoles: boolean; canRegister: boolean };
type TeamReceipt = Change & Pick<Assignment, "role" | "domain"> & { policyEpoch: number };
type TeamCommand = { kind: "register"; login: string; person: string; subject: string }
  | { kind: "role"; login: string; role: TeamRole; domain: string; granted: boolean };
const allDomains = "*";

function domainLabel(domain: string, area: string) {
  return domain === allDomains ? `全${area}` : domain;
}

function canManageRoles(profile: Profile, space: Workspace) {
  return space.role === ADMIN && (space.type === TEAM ? profile.canManageTeamRoles
    : space.key === "reference" && profile.canManageReferenceReaders);
}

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
    page: cursors.length + 1,
    previous: cursors.length ? () => setCursors((prior) => prior.slice(0, -1)) : undefined,
    next: (after: string) => setCursors((prior) => [...prior, after]),
    first: () => setCursors([]),
  };
}

function Paging({ page, count, previous, next, after }: {
  page: number; count: number; previous?: () => void; next: (after: string) => void; after: string | null;
}) {
  return <div className="v2-account-paging">
    <span>第 {page} 页 · 本页 {count} 项</span>
    {(previous || after) && <Space wrap>
      <Button disabled={!previous} onClick={previous}>上一页</Button>
      <Button disabled={!after} onClick={() => { if (after) next(after); }}>下一页</Button>
    </Space>}
  </div>;
}

function AccountError({ error, retry }: { error: ApiProblem; retry: () => void }) {
  return <Feedback error message={error.message}>
    {error.status === 401 ? <a className="primary-button" href="/oauth2/authorization/bizatlas-v2-web"
      onClick={() => sessionStorage.setItem("bizatlas-v2-reading-return", account)}>登录 V2</a>
      : <Button onClick={retry}>重新读取</Button>}
  </Feedback>;
}

function useAccountCommand<T extends object, R>(target: (payload: T) => { path: string; body: object }, onSuccess: () => void) {
  const previous = useRef<{ signature: string; key: string } | undefined>(undefined);
  const cache = useQueryClient();
  return useMutation<R, ApiProblem, T>({
    mutationFn: async (payload) => {
      const { path, body } = target(payload);
      const json = JSON.stringify(body);
      const signature = JSON.stringify([path, json]);
      if (previous.current?.signature !== signature) previous.current = { signature, key: crypto.randomUUID() };
      const command = previous.current.key;
      const csrf = await request<Csrf>("/session");
      return request(path, { method: "PUT", body: json,
        headers: { [csrf.headerName]: csrf.csrfToken, "Content-Type": "application/json", "Idempotency-Key": command } });
    },
    onSuccess: () => {
      previous.current = undefined;
      onSuccess();
      void cache.invalidateQueries({ queryKey });
    },
  });
}

export default function V2Account() {
  const { result, page, previous, next } = usePage<Profile>(workspaces);
  const profile = result.data;
  const [team, setTeam] = useState<string>();
  const selectedTeam = profile?.spaces.find((space) => space.key === team && canManageRoles(profile, space));
  const signOut = useMutation<void, ApiProblem>({
    mutationFn: async () => {
      const csrf = await request<Csrf>("/session");
      return request<void>("/logout", { method: "POST", headers: { [csrf.headerName]: csrf.csrfToken } });
    },
    onSuccess: () => {
      if (v2DirectLoginEnabled) window.location.replace(v2SignedOutPath);
      else window.location.reload();
    },
  });
  const actions = profile || result.error?.status === 403
    ? <Button onClick={() => signOut.mutate()} loading={signOut.isPending}>退出此会话</Button> : null;
  return <div className="workspace-stack v2-plan-account">
    <PageHeader title="我的账号与授权空间" eyebrow={<Breadcrumb current="我的账号" />}
      description="查看当前账号、各空间角色与可用入口。" actions={actions} />
    {signOut.error && <AccountError error={signOut.error} retry={() => signOut.mutate()} />}
    {result.isPending && <LoadingState />}
    {result.error && <AccountError error={result.error} retry={() => void result.refetch()} />}
    {profile && !result.error && <>
      <section className="workspace-panel v2-account-identity">
        <span className="v2-account-icon"><Icon name="user" size={22} /></span>
        <div><h2>当前账号</h2><p className="workspace-lines">{profile.login}</p></div>
      </section>
      <section className="workspace-panel">
        <div className="v2-plan-section-heading"><h2><Icon name="atlas" />授权空间</h2></div>
        {profile.spaces.length ? <ul className="v2-account-spaces">{profile.spaces.map((space) => <li key={space.key}>
          <h3>{space.name}</h3>
          <dl className="v2-business-facts">
            <div><dt>空间类型</dt><dd>{scopeLabels[space.type] || space.type}</dd></div>
            <div><dt>空间标识</dt><dd>{space.key}</dd></div>
            <div><dt>我的角色</dt><dd><Tag className="v2-business-status">{roleLabels[space.role] || space.role}</Tag></dd></div>
          </dl>
          <Space wrap className="v2-account-space-actions">
            {canManageRoles(profile, space) &&
              <Button aria-expanded={team === space.key} aria-controls={team === space.key ? "team-role-manager" : undefined}
                onClick={() => setTeam(team === space.key ? undefined : space.key)}>管理角色</Button>}
            {space.key === "reference" && import.meta.env.VITE_BIZATLAS_V2_READING === "true" &&
              <Link to="/map/atlas">打开业务地图</Link>}
            {space.taskAccess && import.meta.env.VITE_BIZATLAS_V2_GOVERNANCE === "true" &&
              <Link to={"/workbench?" + new URLSearchParams({ workspace: space.key })}>打开工作台</Link>}
            {space.reviewAccess && import.meta.env.VITE_BIZATLAS_V2_GOVERNANCE === "true" &&
              <Link to={"/manage?" + new URLSearchParams({ workspace: space.key })}>审核与发行</Link>}
          </Space>
        </li>)}</ul> : <Feedback message="当前没有可访问的空间。" />}
        <Paging page={page} count={profile.spaces.length} previous={previous} next={next} after={profile.nextAfter} />
      </section>
      {selectedTeam && <TeamRoleManager key={selectedTeam.key} space={selectedTeam} />}
      {profile.canManageReferenceReaders && <ReaderManager />}
    </>}
  </div>;
}

function TeamRoleManager({ space }: { space: Workspace }) {
  const reference = space.type === REFERENCE;
  const area = reference ? "参考空间" : "团队";
  const team = reference ? account + "/reference" : account + "/teams/" + encodeURIComponent(space.key);
  const roles = team + "/roles";
  const members = team + "/members";
  const { result, page, previous, next, first } = usePage<TeamRoles>(roles);
  const [login, setLogin] = useState("");
  const [role, setRole] = useState<TeamRole>(reference ? "CONTENT_OWNER" : "READER");
  const [domain, setDomain] = useState(allDomains);
  const [registration, setRegistration] = useState({ login: "", person: "", subject: "" });
  const save = useAccountCommand<TeamCommand, TeamReceipt>(({ kind, ...body }) => ({ path: kind === ROLE_CHANGE ? roles : members, body }), () => {
    first();
  });
  const canChooseDomain = domainRoles.includes(role);
  const values = { login: registration.login.trim(), person: registration.person.trim(), subject: registration.subject.trim() };
  const canRegister = Boolean(values.login && values.person && values.subject);
  return <section className="workspace-panel" id="team-role-manager" aria-label={`${space.name}${area}角色`}>
    <div className="v2-plan-section-heading"><h2><Icon name="lock" />{space.name} · {area}角色</h2></div>
    {result.isPending && <LoadingState />}
    {result.error && <AccountError error={result.error} retry={() => void result.refetch()} />}
    {result.data && !result.error && <>
      {result.data.canRegister && <form className="v2-business-form" aria-label="登记团队账号" onSubmit={(event) => {
        event.preventDefault();
        if (canRegister && !save.isPending) save.mutate({ kind: "register", ...values });
      }}>
        <label className="v2-business-input">待登记账号
          <Input placeholder="BizAtlas 账号" required maxLength={191} value={registration.login}
            onChange={(event) => setRegistration({ ...registration, login: event.target.value })} />
        </label>
        <label className="v2-business-input">人员标识
          <Input required maxLength={191} value={registration.person}
            onChange={(event) => setRegistration({ ...registration, person: event.target.value })} />
        </label>
        <label className="v2-business-input">已核对的身份主体
          <Input required maxLength={255} value={registration.subject}
            onChange={(event) => setRegistration({ ...registration, subject: event.target.value })} />
        </label>
        <Button htmlType="submit" disabled={save.isPending || !canRegister}
          loading={save.isPending && save.variables.kind === "register"}>登记团队账号</Button>
      </form>}
      {result.data.canChangeRoles && <form className="v2-business-form" aria-label={`授予${area}角色`} onSubmit={(event) => {
        event.preventDefault();
        if (login.trim() && !save.isPending) save.mutate({ kind: ROLE_CHANGE, login: login.trim(), role,
          domain: canChooseDomain ? domain.trim() || allDomains : allDomains, granted: true });
      }}>
        <label className="v2-business-input">{`待授权${area}账号`}
          <Input placeholder="已绑定的 BizAtlas 账号" required maxLength={191} value={login}
            onChange={(event) => setLogin(event.target.value)} />
        </label>
        <label className="v2-business-input">{area}角色
          <Select<TeamRole> aria-label={`${area}角色`} value={role} onChange={setRole} virtual={false}
            options={(reference ? domainRoles : Object.keys(teamRoleLabels) as TeamRole[])
              .map((value) => ({ value, label: teamRoleLabels[value] }))} />
        </label>
        <label className="v2-business-input">授权领域编码
          <Input placeholder={`留空表示全${area}`} disabled={!canChooseDomain}
            value={canChooseDomain ? domain : allDomains} maxLength={191} onChange={(event) => setDomain(event.target.value)} />
        </label>
        <Button type="primary" htmlType="submit" disabled={save.isPending || !login.trim()}
          loading={save.isPending && save.variables.kind === ROLE_CHANGE && save.variables.granted}>授予{area}角色</Button>
      </form>}
      {save.error && <AccountError error={save.error} retry={() => save.mutate(save.variables)} />}
      {save.data && <p role="status">{save.data.login} · {roleLabels[save.data.role]} · {domainLabel(save.data.domain, area)} ·
        {save.data.changed ? (save.data.granted ? " 已授予" : " 已撤销") : " 已处于目标状态"}。</p>}
      {result.data.assignments.length ? <TableScroll label={`${area}角色分配`}><table className="workspace-table v2-plan-project-table">
        <thead><tr><th scope="col">账号</th><th scope="col">角色</th><th scope="col">授权范围</th><th scope="col">操作</th></tr></thead>
        <tbody>{result.data.assignments.map((grant) => {
        const description = `${grant.login} 的${roleLabels[grant.role] || grant.role}角色（${domainLabel(grant.domain, area)}）`;
        return <tr key={JSON.stringify([grant.login, grant.role, grant.domain])}>
          <th scope="row">{grant.login}</th><td><Tag className="v2-business-status">{roleLabels[grant.role] || grant.role}</Tag></td>
          <td>{domainLabel(grant.domain, area)}</td><td>
            {grant.canRevoke && <Popconfirm title={`撤销 ${description}？`} okText="撤销" cancelText="取消"
              onConfirm={() => save.mutate({ kind: ROLE_CHANGE, login: grant.login, role: grant.role, domain: grant.domain, granted: false })}>
              <Button danger disabled={save.isPending} aria-label={`撤销 ${description}`}>撤销角色</Button>
            </Popconfirm>}
          </td>
        </tr>;
      })}</tbody></table></TableScroll> : <Feedback message={`当前没有${area}角色。`} />}
      <Paging page={page} count={result.data.assignments.length} previous={previous} next={next} after={result.data.nextAfter} />
    </>}
  </section>;
}

function ReaderManager() {
  const { result, page, previous, next, first } = usePage<Readers>(readers);
  const [login, setLogin] = useState("");
  const save = useAccountCommand<Pick<Change, "login" | "granted">, Change>((body) => ({ path: readers, body }), () => {
    setLogin("");
    first();
  });
  return <section className="workspace-panel">
    <div className="v2-plan-section-heading"><h2><Icon name="people" />参考空间读者</h2></div>
    {result.isPending && <LoadingState />}
    {result.error && <AccountError error={result.error} retry={() => void result.refetch()} />}
    {result.data && !result.error && <>
      <form className="v2-business-form" onSubmit={(event) => {
        event.preventDefault();
        if (login.trim() && !save.isPending) save.mutate({ login: login.trim(), granted: true });
      }}>
        <label className="v2-business-input">待授权的 BizAtlas 账号
          <Input value={login} maxLength={191} required
            placeholder="输入已绑定的 BizAtlas 账号" onChange={(event) => setLogin(event.target.value)} />
        </label>
        <Button type="primary" htmlType="submit" disabled={!login.trim()} loading={save.isPending && save.variables.granted}>授予读者权限</Button>
      </form>
      {save.error && <AccountError error={save.error} retry={() => save.mutate(save.variables)} />}
      {save.data && <p role="status">{save.data.login} 的读者权限已{save.data.granted ? "授予" : "撤销"}。</p>}
      {result.data.logins.length ? <TableScroll label="参考空间读者列表"><table className="workspace-table v2-plan-project-table">
        <thead><tr><th scope="col">账号</th><th scope="col">操作</th></tr></thead>
        <tbody>{result.data.logins.map((name) => <tr key={name}><th scope="row">{name}</th><td>
          <Popconfirm title={`撤销 ${name} 的参考空间读者权限？`} okText="撤销" cancelText="取消"
          onConfirm={() => save.mutate({ login: name, granted: false })}>
          <Button danger disabled={save.isPending} aria-label={`撤销 ${name} 的读者权限`}>撤销权限</Button>
          </Popconfirm>
        </td></tr>)}</tbody></table></TableScroll> : <Feedback message="当前没有参考空间读者。" />}
      <Paging page={page} count={result.data.logins.length} previous={previous} next={next} after={result.data.nextAfter} />
    </>}
  </section>;
}
