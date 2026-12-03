import { useRef, useState } from "react";
import type { FormEvent } from "react";
import { Alert, Button, Input, Popconfirm, Select, Space } from "antd";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useLocation, useSearchParams } from "react-router";

import { ApiProblem } from "./api";
import { RichText } from "./authored-content";
import { Feedback, LoadingState, PageHeader } from "./components/presentation";
import "./styles/workspaces.css";

const web = "/api/v2/web";
const api = "/assistant/reference";
const sessions = api + "/sessions";
const sessionKey = ["v2-assistant-history"] as const;
const sessionPath = (id: string) => `${sessions}/${encodeURIComponent(id)}`;
const commandHeader = "Idempotency-Key";
const signIn = "/oauth2/authorization/bizatlas-v2-web";
const messages: Record<number, string> = {
  400: "请核对会话地址、标题或问题长度。",
  401: "请登录以查看你的 V2 会话。",
  403: "当前账号没有执行此操作的权限。",
  404: "此会话已不可读，请从当前会话列表打开。",
  409: "会话或来源状态已变化。请刷新后重试。",
  429: "当前请求较多，请稍后重试。",
  503: "会话服务暂时不可用，请重试原操作。",
};

interface Session { id: string; label: string; archived: boolean }
interface Capabilities { writable: boolean; continuation: boolean }
interface Turn { id: string; question: string; answer?: Answer | null }
interface History { session: Session; turns: Turn[] }
interface ExactCitation { knowledgeId: string; version: number; sequence: number }
interface Answer {
  status: string;
  release?: { sequence: number };
  findings?: { text: string }[];
  knowledge?: { ref: { id: string; version: number }; title: string; summary: string }[];
  evidence?: { reference: ExactCitation; title: string; excerpt: string }[];
}

async function read<T>(path: string, init?: RequestInit): Promise<T> {
  try {
    const result = await fetch(web + path, { credentials: "same-origin", cache: "no-store", ...init });
    if (!result.ok) throw new ApiProblem(result.status, "V2_ASSISTANT_HISTORY_FAILED", messages[result.status] || messages[503]);
    if (result.status === 204) return undefined as T;
    return await result.json();
  } catch (failure) {
    if (init?.signal?.aborted || failure instanceof ApiProblem) throw failure;
    throw new ApiProblem(503, "V2_ASSISTANT_HISTORY_UNAVAILABLE", messages[503]);
  }
}

function useHistory<T>(path: string, enabled = true) {
  return useQuery<T, ApiProblem>({ queryKey: [...sessionKey, path], enabled, gcTime: 0, staleTime: 0,
    retry: false, queryFn: ({ signal }) => read(path, { signal }) });
}

async function mutate<T>(path: string, method: "PUT" | "POST", body?: object, command?: string) {
  const csrf = await read<{ headerName: string; csrfToken: string }>("/session");
  const headers: Record<string, string> = { [csrf.headerName]: csrf.csrfToken };
  if (body) headers["Content-Type"] = "application/json";
  if (command) headers[commandHeader] = command;
  return read<T>(path, { method, headers, body: body && JSON.stringify(body) });
}

function ReadError({ error, retry }: { error: ApiProblem; retry: () => void }) {
  const location = useLocation();
  return <Feedback error message={error.message}>
    {error.status === 401 ? <a className="primary-button" href={signIn}
      onClick={() => sessionStorage.setItem("bizatlas-v2-reading-return", location.pathname + location.search)}>登录 V2</a>
      : <Button onClick={retry}>重新读取</Button>}
  </Feedback>;
}

export default function V2AssistantHistory() {
  const capabilities = useHistory<Capabilities>(sessions + "/capabilities");
  return <div className="workspace-stack">
    <PageHeader title="AI 业务助手" />
    {capabilities.isPending && <LoadingState />}
    {capabilities.error && <ReadError error={capabilities.error} retry={() => void capabilities.refetch()} />}
    {capabilities.data && !capabilities.error && <Conversations capabilities={capabilities.data} />}
  </div>;
}

type TurnAttempt = {
  session: string; turn: string; question: string; sequence: number; followUp: boolean; originalSelection: string;
};

function Conversations({ capabilities }: { capabilities: Capabilities }) {
  const [params, select] = useSearchParams();
  const session = params.get("session") || "";
  const list = useHistory<Session[]>(sessions);
  const detail = useHistory<History>(sessionPath(session), Boolean(session));
  const cache = useQueryClient();
  const [question, setQuestion] = useState("");
  const [notice, setNotice] = useState("");
  const attemptedTurn = useRef<TurnAttempt>(undefined);
  const [label, setLabel] = useState<string>();
  const [expectedLabel, setExpectedLabel] = useState("");
  const attemptedRename = useRef<{ session: string; expected: string; label: string; key: string }>(undefined);
  const selected = detail.data?.session;
  const turns = detail.data?.turns ?? [];

  function refresh(id: string) {
    void cache.invalidateQueries({ queryKey: [...sessionKey, sessions], exact: true });
    void cache.invalidateQueries({ queryKey: [...sessionKey, sessionPath(id)], exact: true });
  }

  const rename = useMutation({ mutationFn: async (next: string) => {
    const previous = attemptedRename.current;
    const command = previous?.session === session && previous.expected === expectedLabel && previous.label === next
      ? previous : { session, expected: expectedLabel, label: next, key: crypto.randomUUID() };
    attemptedRename.current = command;
    return mutate<Session>(sessionPath(command.session) + "/label", "PUT",
      { label: command.label, expectedLabel: command.expected }, command.key);
  }, onSuccess: (saved) => {
    setLabel(undefined);
    attemptedRename.current = undefined;
    setNotice("会话标题已更新。");
    refresh(saved.id);
  } });

  const archive = useMutation({ mutationFn: (id: string) => mutate<Session>(sessionPath(id) + "/archive", "POST"),
    onSuccess: (saved) => { setNotice("会话已归档。"); refresh(saved.id); } });

  const turn = useMutation({ mutationFn: async (text: string) => {
    let command = attemptedTurn.current;
    if (!command || command.question !== text || (command.session !== session && command.originalSelection !== session)) {
      const head = await read<{ sequence: number }>(api + "/releases/head");
      command = { session: session || crypto.randomUUID(), turn: crypto.randomUUID(), question: text,
        sequence: head.sequence, followUp: Boolean(session), originalSelection: session };
      attemptedTurn.current = command;
    }
    if (!session) {
      await mutate(sessionPath(command.session), "PUT", { label: Array.from(text).slice(0, 55).join("") });
      select({ session: command.session }, { replace: true });
    }
    const answer = await mutate<Turn>(sessionPath(command.session) + "/turns/" + command.turn, "PUT",
      { sequence: command.sequence, question: text, followUp: command.followUp });
    return { id: command.session, turn: answer };
  }, onSuccess: (saved) => {
    attemptedTurn.current = undefined;
    setQuestion("");
    setNotice("回合已保存。");
    refresh(saved.id);
  } });

  const busy = rename.isPending || archive.isPending || turn.isPending;
  function choose(value: string) {
    setLabel(undefined);
    setNotice("");
    setQuestion("");
    attemptedRename.current = undefined;
    attemptedTurn.current = undefined;
    rename.reset();
    archive.reset();
    turn.reset();
    select(value ? { session: value } : {});
  }

  function send(event: FormEvent) {
    event.preventDefault();
    const text = question.trim();
    if (text && Array.from(text).length <= 128 && !busy) {
      setNotice("");
      turn.mutate(text);
    }
  }

  const mayChange = Boolean(selected && capabilities.writable && !selected.archived && !detail.isFetching && !detail.error);
  const mayContinue = capabilities.continuation && (!session || Boolean(selected && !selected.archived && !detail.isFetching && !detail.error));
  return <>
    <section className="workspace-panel">
      <h2>对话历史</h2>
      <div className="workspace-filters">
        <Select aria-label="业务会话" placeholder="选择会话" value={session || undefined} disabled={busy || list.isPending}
          options={(list.data ?? []).map((item) => ({ value: item.id, label: item.label }))
            .concat(selected && selected.archived ? [{ value: selected.id, label: `${selected.label} · 已归档` }] : [])}
          onChange={choose} />
        {capabilities.continuation && <Button disabled={busy || !session} onClick={() => choose("")}>新建会话</Button>}
      </div>
      {list.isPending && <LoadingState />}
      {list.error && <ReadError error={list.error} retry={() => void list.refetch()} />}
      {!list.isPending && !list.error && list.data?.length === 0 && !session && <p>暂无活动会话。</p>}
      {notice && <p role="status">{notice}</p>}
    </section>
    {session && <section className="workspace-panel">
      {detail.isFetching && <LoadingState />}
      {detail.error && <ReadError error={detail.error} retry={() => void detail.refetch()} />}
      {selected && !detail.isFetching && !detail.error && <>
        <h2>{selected.label}</h2>
        {selected.archived && <p>已归档</p>}
        {mayChange && <Space wrap>
          <Button disabled={busy} onClick={() => {
            rename.reset();
            setExpectedLabel(selected.label);
            setLabel(selected.label);
          }}>修改标题</Button>
          <Popconfirm title="归档此会话？" description="归档后仍可通过会话原地址阅读。" okText="归档"
            cancelText="取消" onConfirm={() => archive.mutate(selected.id)}>
            <Button disabled={busy} loading={archive.isPending}>归档会话</Button>
          </Popconfirm>
        </Space>}
        {mayChange && label !== undefined && <form className="workspace-fieldset" onSubmit={(event) => {
          event.preventDefault();
          if (!busy && label.trim() !== expectedLabel && label.trim() && Array.from(label.trim()).length <= 120) rename.mutate(label.trim());
        }}>
          <label htmlFor="v2-session-label">会话标题</label>
          <Input id="v2-session-label" value={label} maxLength={240} disabled={busy} onChange={(event) => setLabel(event.target.value)} />
          <Space wrap><Button htmlType="submit" type="primary" loading={rename.isPending}
            disabled={busy || !label.trim() || label.trim() === expectedLabel || Array.from(label.trim()).length > 120}>保存标题</Button>
          <Button disabled={busy} onClick={() => setLabel(undefined)}>取消修改</Button></Space>
        </form>}
        {rename.error && <Alert type="error" title={rename.error.message} />}
        {archive.error && <Alert type="error" title={archive.error.message} />}
        {!turns.length && <p>此会话暂无问答。</p>}
        {turns.map((stored) => <article className="v2-reading-article" key={stored.id}>
          <h3>{stored.question}</h3>
          <SavedAnswer answer={stored.answer} />
        </article>)}
      </>}
    </section>}
    {mayContinue && <section className="workspace-panel">
      <h2>{session ? "继续对话" : "发起新对话"}</h2>
      <form className="workspace-fieldset" onSubmit={send}>
        <label htmlFor="v2-assistant-question">业务问题</label>
        <Input.TextArea id="v2-assistant-question" rows={3} maxLength={256} value={question}
          onChange={(event) => setQuestion(event.target.value)} disabled={busy} />
        {turn.error && <Alert type="error" title={turn.error.message} />}
        <Space wrap><Button type="primary" htmlType="submit" loading={turn.isPending}
          disabled={busy || !question.trim() || Array.from(question.trim()).length > 128}>{turn.error ? "重试提交" : "提交问题"}</Button></Space>
      </form>
    </section>}
  </>;
}

function citedKnowledge(id: string, version: number, sequence?: number) {
  return `/knowledge/${encodeURIComponent(id)}/${version}${sequence ? `?release=${sequence}` : ""}`;
}

function SavedAnswer({ answer }: { answer?: Answer | null }) {
  if (!answer) return <p>当前来源已不可用，此回合仅保留原问题。</p>;
  return <>
    {answer.findings?.map((finding, index) => typeof finding.text === "string" && <RichText key={index} text={finding.text} />)}
    {answer.knowledge?.length ? <ul className="v2-reading-list">{answer.knowledge.map((item) =>
      <li key={`${item.ref.id}@${item.ref.version}`}>
        <Link to={citedKnowledge(item.ref.id, item.ref.version, answer.release?.sequence)}>{item.title}</Link>
        {typeof item.summary === "string" && <RichText text={item.summary} />}
      </li>)}</ul> : null}
    {answer.evidence?.length ? <ul className="v2-reading-list">{answer.evidence.map(({ reference, title, excerpt }) =>
      <li key={`${reference.sequence}:${reference.knowledgeId}@${reference.version}`}>
        <Link to={citedKnowledge(reference.knowledgeId, reference.version, reference.sequence)}>{title}</Link>
        {typeof excerpt === "string" && <RichText text={excerpt} />}
      </li>)}</ul> : null}
    {answer.status === "INSUFFICIENT_EVIDENCE" || answer.status === "NO_MATCH" ? <p>本次没有命中可引用的知识。</p> : null}
  </>;
}
