import { useEffect, useRef, useState } from "react";
import { Alert, Button, Checkbox, Form, Input, Select, Space } from "antd";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { ApiProblem, mutateApi, refLink, streamApi, useRead } from "./api";
import { Feedback, Load, PageHeader, TableScroll } from "./components/presentation";
import type { Home, Ref, Release, Session } from "./contracts";
import { RichText } from "./authored-content";
import { TYPE } from "./explore";
import "./styles/workspaces.css";

export interface Model {
  availability: "CONFIGURED" | "DISABLED" | "INVALID_CONFIGURATION" | "EXTERNAL_DISABLED";
  provider: "OFF" | "DEEPSEEK" | "OPENAI_COMPATIBLE"; model: string; external: boolean;
}
interface Reference { reference: string; ref: Ref; title: string; summary: string; type: string; evidenceStatus: string }
interface Match { topic: string; key: string; label: string; researchPack?: string; references: string[] }
interface Finding { kind: "COMBINATION" | "SUGGESTION" | "TO_VERIFY" | "GAP"; text: string; references: string[] }
interface Answer {
  status: "GENERATED" | "RETRIEVAL_ONLY" | "NO_MATCH"; reason?: string; release: Release;
  model?: string; knowledge: Reference[]; findings: Finding[];
  usage?: { inputTokens: number; outputTokens: number }; snapshot: number; modules?: Match[];
}
type Task = "LEARN" | "OPERATE" | "DESIGN" | "PLAN" | "DIAGNOSE" | "DEVELOP";
interface Conversation { id: string; label: string; archived: boolean }
interface Turn { id: string; question: string; answer?: Answer; elapsedMillis: number }
interface History { session: Conversation; turns: Turn[] }
interface PartialAnswer { release: Release; knowledge: Reference[]; findings: Finding[] }
const sessionsPath = "/assistant/sessions";
interface Question { task: Task; topic?: string[]; keywords?: string; question: string }
const tasks: { value: Task; label: string }[] = [
  { value: "LEARN", label: "业务学习" }, { value: "OPERATE", label: "运营实践" },
  { value: "DESIGN", label: "产品设计" }, { value: "PLAN", label: "系统规划" },
  { value: "DIAGNOSE", label: "业务诊断" }, { value: "DEVELOP", label: "研发辅助" },
];
const structuredTypes = new Set(["CAPABILITY", "FUNCTION", "UX_PATTERN", "FLOW", "METRIC", "RULE"]);
const groups: { kind: Finding["kind"]; label: string }[] = [
  { kind: "COMBINATION", label: "知识组合结果" }, { kind: "SUGGESTION", label: "AI 补充建议" },
  { kind: "TO_VERIFY", label: "待领域核验的业务规则" }, { kind: "GAP", label: "当前知识缺口" },
];
const reasons: Record<string, string> = {
  DISABLED: "服务端尚未配置模型。当前可以查询可读知识。",
  INVALID_CONFIGURATION: "服务端模型配置无效，请核对提供方、密钥和模型名称。",
  EXTERNAL_DISABLED: "当前部署的外部模型调用未获授权。",
  EXTERNAL_CONTEXT_RESTRICTED: "本次命中的知识缺少可外发的来源依据。你可以在此继续查阅精确知识。",
  CONSENT_REQUIRED: "尚未确认向配置的外部模型发送本次问题与允许披露的摘要。",
  NO_EVIDENCE: "当前发行与专题没有命中的可用知识。可换更具体的关键词或调整专题。",
  MODEL_UNAVAILABLE: "当前模型连接失败，已保留本次知识检索结果。",
  MODEL_BUSY: "模型正在处理其他任务，可稍后重试。",
  MODEL_TIMEOUT: "模型响应超时，已保留本次知识检索结果。",
  MODEL_NOT_FOUND: "接口可连接，未发现所配置的模型。",
  INVALID_MODEL_RESPONSE: "模型输出未通过结构或引用校验，当前展示可核对的知识。",
};

export default function AssistantWorkspace() {
  const home = useRead<Home>("/home");
  const status = useRead<Model>("/assistant/model");
  return <div className="workspace-stack">
    <PageHeader title="AI 业务助手" description="用 BizAtlas 的可读发行分析业务问题，并沿精确知识引用继续研究。" />
    <Load state={home}>{(catalog) => <Load state={status}>{(model) =>
      <AssistantForm catalog={catalog} model={model} />}</Load>}</Load>
  </div>;
}

function AssistantForm({ catalog, model }: { catalog: Home; model: Model }) {
  const [consent, setConsent] = useState(false);
  const [form] = Form.useForm<Question>();
  const probe = useMutation({
    mutationFn: () => mutateApi<{ reachable: boolean; reason?: string }>("/assistant/model/check", "POST", { allowExternal: consent }),
  });
  const [params, setParams] = useSearchParams();
  const session = params.get("session") || "";
  const sessions = useRead<Conversation[]>(sessionsPath);
  const identity = useRead<Session>("/session");
  const currentPath = sessionsPath + "/" + session;
  const history = useRead<History>(currentPath, !!session);
  const queryClient = useQueryClient();
  const running = useRef<{ id: string; controller: AbortController } | null>(null);
  const [busy, setBusy] = useState(false);
  const [status, setStatus] = useState("");
  const [failure, setFailure] = useState("");
  const [partial, setPartial] = useState<PartialAnswer>();
  const [shown, setShown] = useState<string>();
  const [freestanding, setFreestanding] = useState<Turn>();
  useEffect(() => () => running.current?.controller.abort(), []);

  const archive = useMutation({
    mutationFn: () => mutateApi<Conversation>(currentPath + "/archive", "POST", {}),
    onSuccess: (saved) => {
      queryClient.setQueryData<History>([currentPath], (previous) => previous && { ...previous, session: saved });
      void queryClient.invalidateQueries({ queryKey: [sessionsPath] });
    },
  });

  function choose(id: string) {
    setParams(id ? { session: id } : {});
    setShown(undefined);
    setPartial(undefined);
    setFreestanding(undefined);
    setStatus("");
    setFailure("");
  }

  async function analyze(values: Question) {
    if (running.current) return;
    const controller = new AbortController();
    const id = crypto.randomUUID();
    running.current = { controller, id };
    setBusy(true);
    setStatus("正在检索可读知识");
    setFailure("");
    setPartial(undefined);
    setFreestanding(undefined);
    const endpoint = "/assistant/streams/" + id;
    let activeSession = session;
    try {
      if (!activeSession) {
        // 先建立会话，再把完成的回答写入同一会话。
        const label = Array.from(values.question.trim()).slice(0, 55).join("");
        const created = await mutateApi<Conversation>(sessionsPath, "POST", { label });
        activeSession = created.id;
        const path = sessionsPath + "/" + activeSession;
        queryClient.setQueryData<History>([path], { session: created, turns: [] });
        setParams({ session: activeSession });
        void queryClient.invalidateQueries({ queryKey: [sessionsPath] });
      }
      const quoted = new URLSearchParams({ release: String(catalog.release!.sequence),
        session: activeSession });
      const keywords = values.keywords?.trim();
      if (keywords) quoted.set("q", keywords);
      values.topic?.forEach((topic) => quoted.append("topic", topic));
      let done = false;
      await streamApi(endpoint + "?" + quoted, {
        task: values.task, question: values.question, allowExternal: consent,
      }, controller.signal, (event, payload) => {
        if (controller.signal.aborted) return;
        if (event === "context") {
          setPartial({ ...(payload as Omit<PartialAnswer, "findings">), findings: [] });
          setStatus("知识已检索，正在生成回答");
        } else if (event === "finding") {
          setPartial((previous) => previous && { ...previous, findings: [...previous.findings, payload as Finding] });
        } else if (event === "answer") {
          done = true;
          const turn = payload as Turn;
          setFreestanding(turn);
          setShown(turn.id);
          setPartial(undefined);
          setStatus("");
          void queryClient.invalidateQueries({ queryKey: [sessionsPath + "/" + activeSession] });
        } else if (event === "error") {
          const problem = payload as { code: string; message: string };
          throw new ApiProblem(409, problem.code, problem.message);
        }
      });
      if (!done && !controller.signal.aborted) throw new Error("生成连接已中断，请重试。");
    } catch (error) {
      setPartial(undefined);
      if (!controller.signal.aborted) {
        setStatus("");
        setFailure(error instanceof Error ? error.message : "生成失败，请重试。");
      }
    } finally {
      if (running.current?.id === id) {
        running.current = null;
        setBusy(false);
        setConsent(false);
      }
    }
  }

  function stop() {
    const stream = running.current;
    if (!stream) return;
    stream.controller.abort();
    void mutateApi("/assistant/streams/" + stream.id + "/stop", "POST", {}).catch(() => {});
    setPartial(undefined);
    setStatus("已停止生成");
  }

  const turns = history.data?.turns ?? [];
  const selected = turns.find(({ id }) => id === shown) ?? (shown === freestanding?.id ? freestanding : turns.at(-1));
  if (!catalog.release) return <Feedback message="当前知识空间暂无可读发行。" />;

  return <>
    <section className="workspace-panel">
      <details open={model.availability !== "CONFIGURED" || undefined}>
        <summary>模型配置与连接</summary>
        <p>{model.availability === "CONFIGURED"
          ? `${model.provider === "DEEPSEEK" ? "DeepSeek" : model.external ? "外部模型" : "本地模型"} · ${model.model}`
          : reasons[model.availability]}</p>
        {model.external && model.availability === "CONFIGURED" && <p>经确认后，发送本次问题与允许披露的公开产品候选摘要。</p>}
        {model.availability !== "CONFIGURED" && <p>DeepSeek 需要在服务端注入 <code>DEEPSEEK_API_KEY</code>，设置
          <code>BIZATLAS_AI_ALLOW_EXTERNAL=true</code> 后重启应用。</p>}
        <Space wrap>
          <Button disabled={model.availability !== "CONFIGURED" || (model.external && !consent)}
            loading={probe.isPending} onClick={() => probe.mutate()}>检查模型连接</Button>
          {probe.data && <span role="status">{probe.data.reachable ? "模型连接正常" : reasons[probe.data.reason || "MODEL_UNAVAILABLE"]}</span>}
          {probe.error && <span role="alert">{probe.error.message}</span>}
        </Space>
      </details>
      {model.external && model.availability === "CONFIGURED" && <Checkbox checked={consent}
        onChange={(event) => setConsent(event.target.checked)}>本次允许向配置的外部模型发送上述信息</Checkbox>}
    </section>
    <section className="workspace-panel">
      <h2>对话历史</h2>
      <Space wrap className="assistant-history-controls">
        <Select aria-label="业务会话" placeholder="选择会话" value={session || undefined} disabled={busy}
          options={(sessions.data || []).map(({ id, label, archived }) => ({ value: id, label: archived ? label + " · 已归档" : label }))}
          onChange={choose} />
        <Button disabled={busy || !session} onClick={() => choose("")}>新建会话</Button>
        {history.data && !history.data.session.archived && <Button disabled={busy} loading={archive.isPending}
          onClick={() => archive.mutate()}>归档此会话</Button>}
      </Space>
      {sessions.error && <Alert type="error" title={sessions.error.message} />}
      {history.error && <Alert type="error" title={history.error.message} />}
      {archive.error && <Alert type="error" title={archive.error.message} />}
      {turns.length > 0 && <ul className="workspace-list assistant-history-list">
        {turns.map((turn) => <li key={turn.id}><Button type="link" disabled={busy} aria-pressed={selected?.id === turn.id}
          onClick={() => setShown(turn.id)}>{turn.question}</Button></li>)}
      </ul>}
    </section>
    <section className="workspace-panel">
      <h2>提交业务问题</h2>
      <Form form={form} layout="vertical" initialValues={{ task: "LEARN" }} onFinish={(values) => void analyze(values)}>
        <div className="workspace-columns">
          <Form.Item label="分析任务" name="task" rules={[{ required: true }]}><Select options={tasks} /></Form.Item>
          <Form.Item label="知识专题" name="topic"><Select mode="multiple" maxCount={4} placeholder="全部可读专题" allowClear showSearch optionFilterProp="label"
            options={catalog.topics.map((topic) => ({ value: topic.key, label: topic.title }))} /></Form.Item>
        </div>
        <Form.Item label="业务关键词" name="keywords">
          <Input maxLength={200} placeholder="可选。留空时直接用下方业务问题找知识" />
        </Form.Item>
        <Form.Item label="业务问题" name="question" rules={[{ required: true, whitespace: true }]}>
          <Input.TextArea maxLength={1600} showCount rows={4} placeholder="描述你想了解的业务、角色和需要解决的问题" />
        </Form.Item>
        <Space wrap>
          <Button type="primary" htmlType="submit" loading={busy} disabled={history.data?.session.archived || !!history.error}>
            {model.availability === "CONFIGURED" ? "分析业务问题" : "检索业务知识"}
          </Button>
          {busy && <Button onClick={stop}>停止生成</Button>}
          <span>探索发行 #{catalog.release.sequence}</span>
        </Space>
      </Form>
      {status && <p role="status">{status}</p>}
      {failure && <Alert showIcon type="error" title={failure} />}
    </section>
    {partial && <section className="workspace-panel" aria-label="正在生成的回答">
      <h2>已生成的分析</h2>
      <FindingGroups findings={partial.findings} knowledge={partial.knowledge} release={partial.release.sequence} />
    </section>}
    {!busy && selected?.answer && <AnswerView key={selected.id} answer={selected.answer} elapsed={selected.elapsedMillis} />}
    {!busy && selected && !selected.answer && <Feedback message="此回答的知识或来源权限已变化。" />}
    {!busy && selected?.answer && session && identity.data?.permissions.includes("WORKSPACE_ADMIN") &&
      <GapActions answer={selected.answer} session={session} turn={selected.id} />}
  </>;
}

function GapActions({ answer, session, turn }: { answer: Answer; session: string; turn: string }) {
  const indexes = answer.status === "NO_MATCH" ? [0] :
    answer.findings.flatMap((finding, index) => finding.kind === "GAP" ? [index] : []);
  return indexes.length > 0 && <section className="workspace-panel">
    <h2>推进知识建设</h2>
    <ul className="workspace-list">{indexes.map((index) => <li key={index}>
      <p>{answer.findings[index]?.text || "当前发行没有命中的可用知识。"}</p>
      <Link to={"/manage/tasks?" + new URLSearchParams({ session, turn, finding: String(index) })}>创建建设任务</Link>
    </li>)}</ul>
  </section>;
}

function AnswerView({ answer, elapsed }: { answer: Answer; elapsed: number }) {
  const [copied, setCopied] = useState(false);
  const byReference = new Map(answer.knowledge.map((item) => [item.reference, item]));
  const download = useMutation({
    mutationFn: async (mode: "download" | "copy") => {
      await mutateApi("/assistant/exports?" + new URLSearchParams({ release: String(answer.release.sequence), workspace: answer.release.workspace }), "POST", {
        snapshot: answer.snapshot, refs: answer.knowledge.map((item) => item.ref),
      });
      const lines = ["# BizAtlas 业务分析 · 探索候选", "", `探索发行 #${answer.release.sequence}`, "", "## 知识库已有内容", "",
        ...answer.knowledge.map((item) => `- ${item.title}（${item.ref.id}@${item.ref.version}）\n  ${item.summary}`)];
      for (const group of groups) {
        const items = answer.findings.filter((item) => item.kind === group.kind);
        if (items.length) lines.push("", "## " + group.label, "", ...items.map((item) => "- " + item.text + " " +
          item.references.map((key) => {
            const ref = byReference.get(key)?.ref;
            return ref ? `[${ref.id}@${ref.version}](${location.origin}${refLink(ref, answer.release.sequence)})` : "";
          }).join(" ")));
      }
      if (mode === "copy") {
        await navigator.clipboard.writeText(lines.join("\n"));
        setCopied(true);
        return;
      }
      const href = URL.createObjectURL(new Blob([lines.join("\n")], { type: "text/markdown;charset=utf-8" }));
      const link = document.createElement("a");
      link.href = href;
      link.download = `BizAtlas-业务分析-发行${answer.release.sequence}.md`;
      link.click();
      window.setTimeout(() => URL.revokeObjectURL(href), 5000);
    },
  });
  return <section className="workspace-panel">
    <PageHeader title={answer.status === "GENERATED" ? "业务分析结果" : "知识检索结果"}
      description={`探索发行 #${answer.release.sequence} · 当前内容用于研究和设计参考`}
      actions={answer.knowledge.length > 0 && <Space wrap>
        <Button disabled={download.isPending} onClick={() => download.mutate("copy")}>{copied ? "已复制" : "复制回答"}</Button>
        <Button disabled={download.isPending} onClick={() => download.mutate("download")}>下载 Markdown</Button>
      </Space>} />
    {answer.reason && <Alert showIcon type="info" title={reasons[answer.reason] || answer.reason} />}
    {download.error && <Alert showIcon type="error" title={download.error.message} />}
    <p>用时 {(elapsed / 1000).toFixed(1)} 秒{answer.model && ` · ${answer.model}`}{answer.usage && answer.usage.inputTokens >= 0 && answer.usage.outputTokens >= 0 &&
      ` · 输入 ${answer.usage.inputTokens} Tokens · 输出 ${answer.usage.outputTokens} Tokens`}</p>
    {answer.knowledge.length > 0 && <>
      <h2>知识库已有内容</h2>
      <ul className="workspace-list">{answer.knowledge.map((item) => <li key={item.reference}><div>
        <Link to={refLink(item.ref, answer.release.sequence)}>{item.title}</Link>
        <p>{TYPE[item.type]} · v{item.ref.version} · 有效证据待核验</p><p>{item.summary}</p>
      </div></li>)}</ul>
    </>}
    {!!answer.modules?.length && <section>
      <h2>匹配的系统与研究包</h2>
      <ul className="workspace-list">{answer.modules.map((module) => <li key={module.key}>
        <Link to={`/map/${module.topic}?module=${module.key}&release=${answer.release.sequence}`}>{module.label}</Link>
        <span>{module.references.map((ref) => "[" + ref + "]").join(" ")}{module.researchPack && ` · ${module.researchPack}`}</span>
      </li>)}</ul>
    </section>}
    {answer.knowledge.some(({ type }) => structuredTypes.has(type)) && <details className="preview-section">
      <summary>能力、功能、流程与页面参考</summary>
      <TableScroll label="回答引用的结构化资料"><table className="workspace-table">
        <thead><tr><th scope="col">资料</th><th scope="col">用途</th><th scope="col">版本</th></tr></thead>
        <tbody>{answer.knowledge.filter(({ type }) => structuredTypes.has(type)).map((entry) => (
          <tr key={entry.reference}>
            <th scope="row"><Link to={refLink(entry.ref, answer.release.sequence)}>{entry.title}</Link></th>
            <td>{TYPE[entry.type]} · {entry.summary}</td><td>v{entry.ref.version}</td>
          </tr>
        ))}</tbody>
      </table></TableScroll>
    </details>}
    <FindingGroups findings={answer.findings} knowledge={answer.knowledge} release={answer.release.sequence} />
  </section>;
}

function FindingGroups({ findings, knowledge, release }: { findings: Finding[]; knowledge: Reference[]; release: number }) {
  const byReference = new Map(knowledge.map((item) => [item.reference, item]));
  return <>{groups.map(({ kind, label }) => {
      const items = findings.filter((row) => row.kind === kind);
      return items.length > 0 && <section key={kind}>
        <h2>{label}</h2>
        <ul>{items.map((item, index) => <li className="workspace-lines" key={index}>
          <RichText text={item.text} />
          {item.references.map((key) => {
            const evidence = byReference.get(key);
            return evidence && <Link key={key} to={refLink(evidence.ref, release)}> [{key}]</Link>;
          })}
        </li>)}</ul>
      </section>;
    })}</>;
}
