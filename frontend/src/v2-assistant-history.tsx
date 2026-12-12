import { useEffect, useId, useRef, useState } from "react";
import type { FormEvent } from "react";
import { Alert, Button, Drawer, Input, Popconfirm, Select, Space } from "antd";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useLocation, useSearchParams } from "react-router";

import { ApiProblem, readStreamEvents } from "./api";
import { RichText } from "./authored-content";
import { Breadcrumb, Feedback, Icon, LoadingState, PageHeader } from "./components/presentation";
import { forgetAssistantDraft, readAssistantDraft, type AssistantDraft } from "./v2-assistant-knowledge-handoff";
import { V2ModelAdministration } from "./v2-model-administration";
import { V2AssistantTaskHandoff } from "./v2-assistant-task-handoff";
import { referenceTaskQueryParameter, V2AssistantReferenceTasks } from "./v2-assistant-tasks";
import { useReading } from "./v2-reading-request";
import "./styles/workspaces.css";
import "./styles/v2-assistant-visual.css";

const web = "/api/v2/web";
const api = "/assistant/reference";
const sessions = api + "/sessions";
const personalMemoryPath = api + "/memory/personal";
const automaticSettingsPath = personalMemoryPath + "/settings";
const memoryCandidatesPath = personalMemoryPath + "/candidates";
const sessionKey = ["v2-assistant-history"] as const;
const sessionPath = (id: string) => `${sessions}/${encodeURIComponent(id)}`;
const commandHeader = "Idempotency-Key";
const signIn = "/oauth2/authorization/bizatlas-v2-web";
const questionMaxLength = 128;
const sessionConflictStatus = 409;
const sessionNotFoundStatus = 404;
const messages: Record<number, string> = {
  400: "请核对会话地址、标题或问题长度。",
  401: "请登录以查看你的 V2 会话。",
  403: "当前账号没有执行此操作的权限。",
  404: "此会话已不可读，请从当前会话列表打开。",
  409: "会话或来源状态已变化。请刷新后重试。",
  429: "当前请求较多，请稍后重试。",
  503: "会话服务暂时不可用，请重试原操作。",
};
const progressMessages: Record<string, string> = {
  STARTING: "正在开始生成。",
  SEARCHING: "正在检索可用知识。",
  BUSINESS_TOOLS: "正在核对业务工具所需的数据和规则。",
  SELECTING_EVIDENCE: "正在选取业务证据。",
  GRAPH_LOOKUP: "正在核对知识之间的关系。",
  VERIFYING_SOURCES: "正在复核来源和权限。",
};

interface Session { id: string; label: string; archived: boolean }
interface Capabilities { writable: boolean; continuation: boolean; modelAdministration?: boolean }
type WorkMode = "question" | "product-design" | "system-planning";
const workModes: { value: WorkMode; label: string }[] = [
  { value: "question", label: "业务知识问答" },
  { value: "product-design", label: "产品设计取证" },
  { value: "system-planning", label: "系统规划取证" },
];
type ModelPreference = "auto" | "deepseek" | "openai";
const modelLabels: Record<ModelPreference, string> = { auto: "智能选择", deepseek: "DeepSeek", openai: "OpenAI" };
const fallbackMessages: Record<string, string> = {
  LOCAL_INPUT: "此问题包含需要在本地处理的项目或计算输入。",
  LOCAL_MEMORY_CONTEXT: "本轮使用的会话上下文已在本地处理。",
  LOCAL_KNOWLEDGE_CONTEXT: "本轮已在本机核对所选知识的精确发行。",
  MODEL_NOT_AVAILABLE: "当前没有可用的生成模型。",
  MODEL_AUTHORIZATION_DENIED: "本次请求缺少模型调用授权。",
  MODEL_BUDGET_EXHAUSTED: "模型调用额度已用完。",
  MODEL_BUDGET_UNAVAILABLE: "当前无法确认模型调用额度。",
  MODEL_INVALID_OUTPUT: "模型返回的内容未通过校验。",
  MODEL_UNAVAILABLE: "模型暂时无法提供回答。",
  EVIDENCE_EXCERPT_INCOMPLETE: "当前摘录没有完整的可引段落。",
  EXAMPLE_SCOPE_MISMATCH: "引用中的算例与本题条件不同。",
};
const questionExamples = ["订单部分退款时怎么分摊优惠券？", "APS 改排后，MES 要回传哪些信息？",
  "OMS、WMS、TMS 如何衔接履约？"];
const answerPointLabels: Record<string, string> = {
  ACTION: "处理步骤",
  CONDITION: "适用条件",
  EXCEPTION: "异常处理",
  VERIFICATION: "核对事项",
};
const businessAnswerLabels = {
  CONCLUSION: "业务结论",
  APPLICABILITY: "适用条件",
  PROCEDURE: "处理步骤",
  EXCEPTION: "异常处理",
  RECOVERY: "恢复与复核",
  HANDOFF: "系统交接与回执",
  CALCULATION: "题设试算",
  DESIGN: "设计参考",
};
const businessAnswerStatuses = {
  VERIFIED_EVIDENCE: "以下内容已有可核对的依据。",
  PARTIAL_EVIDENCE: "已核对部分业务依据，仍有事项待确认。",
  INSUFFICIENT_EVIDENCE: "当前可用证据不足以回答这个问题。",
};
interface BusinessAnswerSection {
  dimension: keyof typeof businessAnswerLabels;
  kind: "FACT" | "DERIVATION" | "RECOMMENDATION" | "REFERENCE" | "UNKNOWN";
  text: string;
  pointIndexes?: number[];
  relationshipRefs?: string[];
  tool?: "formula" | "refundTrial" | "scenarioTrial";
}
interface BusinessAnswer {
  version: string;
  status: keyof typeof businessAnswerStatuses;
  sections: BusinessAnswerSection[];
}
interface Turn { id: string; question: string; answer?: Answer | null }
interface History { session: Session; turns: Turn[] }
interface SessionMemory { enabled: boolean; configured: boolean; generation: number }
const personalCategories = { BUSINESS: "业务", PREFERENCE: "偏好", FACT: "事实", DECISION: "决策", TASK: "任务" };
type MemoryCategory = keyof typeof personalCategories;
interface PersonalReference { id: string; revision: number }
interface ProjectReference { id: string; revision: number; release: number }
interface ProjectOption { key: string; revision: number; release: number; title: string }
const projectId = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const projectDecisions: Record<string, string> = { REQUIRED: "必选", RECOMMENDED: "建议", OPTIONAL: "可选" };
interface MemorySource { sessionId: string; turnId: string }
interface PersonalMemory extends PersonalReference {
  category: MemoryCategory; text: string; source?: MemorySource; validUntil?: string;
}
interface AutomaticSettings { available: boolean; enabled: boolean; revision: number }
interface MemoryCandidate {
  id: string; category: MemoryCategory; text: string; source: MemorySource; expiresAt: string; conflict?: PersonalReference;
}
interface CandidateReview {
  id: string; action: "ACCEPT" | "REJECT"; text?: string; validDays?: number; replace?: PersonalReference;
}
interface ExactCitation { knowledgeId: string; version: number; sequence: number }
const refundCalculated = "CALCULATED";
const refundAmountLabels = {
  COUPON_ALLOCATION: "优惠券分摊",
  REFUND_BASE: "试算退款基数",
  REFUND_DUE: "应退款金额",
  ACTUAL_REFUND: "实际退款金额",
  CREDITED: "已到账金额",
};
interface RefundTrial {
  status: typeof refundCalculated | "NEEDS_INPUT" | "NOT_AUTHORIZED" | "UNAVAILABLE";
  reference?: ExactCitation;
  amounts: {
    type: keyof typeof refundAmountLabels;
    state: typeof refundCalculated | "UNKNOWN";
    currency: string;
    amount?: string;
    line?: 1 | 2;
  }[];
  conditionsToConfirm: string[];
}
interface ScenarioTrial {
  kind: keyof typeof scenarioTrialCopy;
  reference: ExactCitation;
  lines: string[];
  conditionsToConfirm: string[];
}
interface ModelUsage { provider: string; model: string }
interface Answer {
  status: string;
  businessAnswer?: BusinessAnswer;
  model?: ModelUsage;
  attemptedModelUsage?: ModelUsage;
  fallbackReason?: string;
  missingEvidence?: { code: string; guidance: string };
  memoryUsage?: { sourceCount: number; estimatedTokens: number };
  personalMemoryReference?: PersonalReference;
  automaticMemoryRevision?: number;
  sequence?: number;
  release?: { sequence: number };
  findings?: { kind?: string; text: string }[];
  knowledge?: { ref: { id: string; version: number }; title: string; summary: string }[];
  evidence?: { reference: ExactCitation; title: string; excerpt: string }[];
  points?: { text: string; quote: string; reference: ExactCitation; kind?: string }[];
  businessTools?: {
    project?: { status: string; title?: string; goal?: string; revision?: number; systemCount?: number;
      background?: string; choices?: { topic: string; module: string; decision: string }[]; options?: ProjectOption[] };
    formula?: { status: string; exactValue?: string; receipt?: { label: string; reference: ExactCitation;
      calculation: { status: string; unit?: string; conditionsToConfirm: string[]; affectedFields: string[] } } };
    refundTrial?: RefundTrial;
    scenarioTrial?: ScenarioTrial;
  };
  graph?: { status: string; route?: {
    nodes: { ref: string; title: string }[];
    edges: { ref: string; source: string; target: string; type: string; reason?: string; conditions?: unknown }[];
  } };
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

async function mutate<T>(path: string, method: "PUT" | "POST" | "DELETE", body?: object, command?: string) {
  const csrf = await read<{ headerName: string; csrfToken: string }>("/session");
  const headers: Record<string, string> = { [csrf.headerName]: csrf.csrfToken };
  if (body) headers["Content-Type"] = "application/json";
  if (command) headers[commandHeader] = command;
  return read<T>(path, { method, headers, body: body && JSON.stringify(body) });
}

async function streamTurn(command: TurnAttempt, signal: AbortSignal, progress: (text: string) => void) {
  const csrf = await read<{ headerName: string; csrfToken: string }>("/session", { signal });
  const response = await fetch(web + turnPath(command) + "/stream", {
    credentials: "same-origin", cache: "no-store", method: "PUT", signal,
    headers: { Accept: "text/event-stream", "Content-Type": "application/json", [csrf.headerName]: csrf.csrfToken },
    body: JSON.stringify({ sequence: command.sequence, question: command.question, followUp: command.followUp,
      ...(command.modelPreference === "auto" ? {} : { modelPreference: command.modelPreference }),
      ...(command.workMode === "question" ? {} : { workMode: command.workMode }),
      ...(command.knowledgeReference ? { knowledgeReference: command.knowledgeReference } : {}),
      ...(command.personalMemory ? { personalMemory: command.personalMemory } : {}),
      ...(command.projectMemory ? { projectMemory: command.projectMemory } : {}) }),
  });
  if (!response.ok) throw new ApiProblem(response.status, "V2_ASSISTANT_TURN", messages[response.status] || messages[503]);
  let finished = false;
  await readStreamEvents(response, (event, data) => {
    if (event === "progress" && typeof data === "object" && data && "stage" in data && typeof data.stage === "string"
        && Object.hasOwn(progressMessages, data.stage)) progress(progressMessages[data.stage]);
    if (event === "answer" && typeof data === "object" && data && "id" in data && data.id === command.turn) finished = true;
    if (event === "error" && typeof data === "object" && data && "status" in data && typeof data.status === "number") {
      throw new ApiProblem(data.status, "V2_ASSISTANT_TURN", messages[data.status] || messages[503]);
    }
  });
  if (!finished) throw new ApiProblem(503, "V2_ASSISTANT_TURN_DISCONNECTED", "生成连接已中断。可用原请求重试，已保存的回答会直接恢复。");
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
  const { state } = useLocation();
  const [draft] = useState(() => readAssistantDraft(state?.assistantDraftKey));
  useEffect(() => forgetAssistantDraft(state?.assistantDraftKey), [state?.assistantDraftKey]);
  const capabilities = useHistory<Capabilities>(sessions + "/capabilities");
  return <div className="workspace-stack v2-assistant-workspace">
    <Breadcrumb current="AI 业务助手" />
    <div className="v2-assistant-heading"><PageHeader title="AI 业务助手"
      description="提问、回看业务解读，并查阅回答引用的精确知识版本。" /></div>
    {capabilities.isPending && <LoadingState message="正在核对会话权限…" />}
    {capabilities.error && <ReadError error={capabilities.error} retry={() => void capabilities.refetch()} />}
    {capabilities.data?.modelAdministration && <V2ModelAdministration />}
    {capabilities.data && !capabilities.error && <V2AssistantReferenceTasks />}
    {capabilities.data && !capabilities.error && <Conversations capabilities={capabilities.data} draft={draft} />}
  </div>;
}

type TurnAttempt = {
  session: string; turn: string; question: string; sequence: number; followUp: boolean; originalSelection: string;
  modelPreference: ModelPreference;
  workMode: WorkMode;
  knowledgeReference?: AssistantDraft["reference"];
  personalMemory?: PersonalReference;
  projectMemory?: Pick<ProjectReference, "id" | "revision">;
};
const turnPath = (command: TurnAttempt) => `${sessionPath(command.session)}/turns/${command.turn}`;

function SessionMemoryControls({ id, busy, onChange }: { id: string; busy: boolean; onChange: (message: string) => void }) {
  const path = sessionPath(id) + "/memory";
  const memory = useHistory<SessionMemory>(path);
  const cache = useQueryClient();
  const change = useMutation({ mutationFn: (input: { enabled: boolean; clear?: boolean; expectedGeneration: number }) =>
    mutate<SessionMemory>(path, "PUT", input),
  onSuccess: (updated, input) => {
    cache.setQueryData([...sessionKey, path], updated);
    onChange(input.clear ? "已清除可用于续问的上下文。" : updated.enabled ? "本会话记忆已启用。" : "本会话记忆已关闭。");
  },
  onError: (error) => {
    if (error instanceof ApiProblem && error.status === sessionConflictStatus) void memory.refetch();
  } });
  if (memory.isPending) return <p className="v2-assistant-muted" role="status">正在读取会话记忆设置…</p>;
  if (memory.error?.status === sessionNotFoundStatus) return null;
  if (memory.error) return <ReadError error={memory.error} retry={() => void memory.refetch()} />;
  const current = memory.data;
  const disabled = busy || change.isPending || memory.isFetching;
  return <section className="workspace-fieldset" aria-label="会话记忆设置">
    <Space wrap>
      <span className="v2-assistant-muted">
        {current.enabled ? "会话记忆已启用" : current.configured ? "会话记忆已关闭" : "基础续问可用，扩展会话记忆未启用"}
      </span>
      <Button disabled={disabled} loading={change.isPending} onClick={() => {
        change.mutate({ enabled: !current.enabled, expectedGeneration: current.generation });
      }}>{current.enabled ? "关闭会话记忆" : "启用会话记忆"}</Button>
      {!current.configured && <Button disabled={disabled} onClick={() => {
        change.mutate({ enabled: false, expectedGeneration: current.generation });
      }}>关闭基础续问</Button>}
      {current.enabled && <Popconfirm title="清除会话记忆？"
        description="清除前的对话将不再用于续问。原问题仍可在会话历史查看。"
        okText="清除" cancelText="取消" onConfirm={() => {
          change.mutate({ enabled: true, clear: true, expectedGeneration: current.generation });
        }}>
        <Button disabled={disabled}>清除会话记忆</Button>
      </Popconfirm>}
    </Space>
    {change.error && <Alert type="error" title={change.error.message} />}
  </section>;
}

type HandoffContext = Pick<AssistantDraft, "sequence" | "reference">;

function TemporaryQuestion({ initialQuestion, context, canSubmit, proofUpdatedAt, onBusyChange }: {
  initialQuestion: string;
  context?: HandoffContext;
  canSubmit: boolean;
  proofUpdatedAt?: number;
  onBusyChange: (busy: boolean) => void;
}) {
  const [question, setQuestion] = useState(initialQuestion);
  const temporary = useMutation({ mutationFn: async ({ text, source }: {
    text: string; source?: HandoffContext; proofUpdatedAt?: number;
  }) => {
    const sequence = source?.sequence ?? (await read<{ sequence: number }>(api + "/releases/head")).sequence;
    return mutate<Answer>(`${api}/releases/${sequence}/answers`, "POST", {
      question: text, ...(source?.reference ? { knowledgeReference: source.reference } : {}),
    });
  }, onSettled: () => onBusyChange(false) });
  const length = Array.from(question.trim()).length;
  const answer = temporary.data;
  const answerSequence = answer?.sequence ?? answer?.release?.sequence;
  // 临时回执没有服务端可刷新历史。选择上下文变化或重新验权时立即收起旧答复。
  const currentAnswer = canSubmit && temporary.variables?.source === context && temporary.variables?.proofUpdatedAt === proofUpdatedAt &&
    (!context || answerSequence === context.sequence) ? answer : undefined;
  return <div className="workspace-fieldset">
    <p className="v2-assistant-muted">临时问答不会保存到会话历史，也不会使用会话记忆。</p>
    <form className="workspace-fieldset" onSubmit={(event) => {
      event.preventDefault();
      if (canSubmit && !temporary.isPending && length > 0 && length <= questionMaxLength) {
        onBusyChange(true);
        temporary.mutate({ text: question.trim(), source: context, proofUpdatedAt });
      }
    }}>
      <label htmlFor="v2-assistant-temporary-question">临时问题</label>
      <Input.TextArea id="v2-assistant-temporary-question" rows={3} value={question} maxLength={questionMaxLength * 2}
        disabled={temporary.isPending} onChange={(event) => setQuestion(event.target.value)} />
      <Space><Button type="primary" htmlType="submit" loading={temporary.isPending}
        disabled={!canSubmit || temporary.isPending || length === 0 || length > questionMaxLength}>提交临时问题</Button></Space>
    </form>
    {temporary.error && <Alert type="error" title={temporary.error.message} />}
    {currentAnswer && <div className="v2-assistant-reply"><SavedAnswer answer={currentAnswer} /></div>}
  </div>;
}

function memoryDate(value: string) {
  return new Intl.DateTimeFormat("zh-CN", { dateStyle: "medium", timeZone: "UTC" }).format(new Date(`${value}Z`));
}

function AutomaticMemoryControls({ open, writable, close, changed, disabled }: {
  open: boolean; writable: boolean; close: () => void; changed: (id: string) => void; disabled: () => void;
}) {
  const cache = useQueryClient();
  const settings = useHistory<AutomaticSettings>(automaticSettingsPath, open);
  const candidates = useHistory<MemoryCandidate[]>(memoryCandidatesPath, open && settings.data?.enabled === true);
  const [draft, setDraft] = useState<MemoryCandidate>();
  const [validDays, setValidDays] = useState<number>();
  const toggle = useMutation({ mutationFn: (enabled: boolean) =>
    mutate<AutomaticSettings>(automaticSettingsPath, "PUT", { enabled, expectedRevision: settings.data?.revision }),
  onSuccess: (saved) => {
    cache.setQueryData([...sessionKey, automaticSettingsPath], saved);
    if (!saved.enabled) {
      setDraft(undefined);
      cache.removeQueries({ queryKey: [...sessionKey, memoryCandidatesPath], exact: true });
      disabled();
    }
  } });
  const review = useMutation({ mutationFn: ({ id, ...decision }: CandidateReview) =>
    mutate<{ reference?: PersonalReference }>(`${memoryCandidatesPath}/${id}`, "PUT", decision),
  onSuccess: (saved, { id }) => {
    setDraft(undefined);
    cache.setQueryData<MemoryCandidate[]>([...sessionKey, memoryCandidatesPath], (items) => items?.filter((item) => item.id !== id));
    void candidates.refetch();
    if (saved.reference) changed(saved.reference.id);
  } });
  if (!settings.data?.available) return settings.error?.status !== sessionNotFoundStatus && settings.error
    ? <ReadError error={settings.error} retry={() => void settings.refetch()} /> : null;
  const busy = toggle.isPending || review.isPending;
  const enabled = settings.data.enabled;
  return <section className="workspace-fieldset" aria-label="自动个人记忆">
    <h3>自动个人记忆</h3>
    <p className="v2-assistant-muted">
      {enabled ? "已开启。助手只在本地提取本人明确陈述并匹配已确认记忆。待审内容须由你确认。"
        : "已关闭。开启后可在新会话匹配已确认记忆，并审阅从常规对话提取的候选。"}
    </p>
    {writable && <Button disabled={busy} onClick={() => toggle.mutate(!enabled)}>
      {enabled ? "关闭自动记忆" : "开启自动记忆"}
    </Button>}
    {(toggle.error || review.error) && <Alert type="error" title={(toggle.error || review.error)?.message} />}
    {enabled && <>
      {candidates.isFetching && <LoadingState message="正在读取待确认记忆…" />}
      {candidates.error && <ReadError error={candidates.error} retry={() => void candidates.refetch()} />}
      {!candidates.isFetching && candidates.data?.length === 0 && <p className="v2-assistant-muted">没有待确认记忆。</p>}
      {candidates.data?.map((candidate) => <article className="v2-assistant-answer-part" key={candidate.id}>
        <strong>待确认 · {personalCategories[candidate.category]}</strong>
        <p>{candidate.text}</p>
        <p className="v2-assistant-muted"><Link to={`?session=${candidate.source.sessionId}`} onClick={close}>来源会话</Link>
          {" · "}{memoryDate(candidate.expiresAt)}前可确认</p>
        {candidate.conflict && <Alert type="warning" title={`与已确认记忆 v${candidate.conflict.revision} 冲突`} />}
        {writable && draft?.id !== candidate.id && <Space wrap>
          <Button disabled={busy} onClick={() => { review.reset(); setDraft(candidate); setValidDays(undefined); }}>审阅</Button>
          <Button disabled={busy} onClick={() => review.mutate({ id: candidate.id, action: "REJECT" })}>拒绝</Button>
        </Space>}
      </article>)}
      {draft && <form className="workspace-fieldset" onSubmit={(event) => {
        event.preventDefault();
        if (!busy && draft.text.trim()) review.mutate({ id: draft.id, action: "ACCEPT",
          text: draft.text.trim(), validDays, replace: draft.conflict ?? undefined });
      }}>
        <label htmlFor="v2-memory-candidate-text">确认内容</label>
        <Input.TextArea id="v2-memory-candidate-text" value={draft.text} rows={3} maxLength={1000}
          disabled={busy} onChange={(event) => setDraft({ ...draft, text: event.target.value })} />
        <label htmlFor="v2-memory-candidate-validity">记忆有效期</label>
        <Select<number> id="v2-memory-candidate-validity" value={validDays} allowClear placeholder="长期有效"
          disabled={busy} options={[30, 90, 365].map((value) => ({ value, label: `${value} 天` }))} onChange={setValidDays} />
        <Space wrap><Button htmlType="submit" type="primary" disabled={busy || !draft.text.trim()}>
          {draft.conflict ? "确认替代旧修订" : "确认候选"}
        </Button><Button disabled={busy} onClick={() => { setDraft(undefined); review.reset(); }}>取消审阅</Button></Space>
      </form>}
    </>}
  </section>;
}

function PersonalMemoryDrawer({ writable, canUse, choose, changed, automaticDisabled }: {
  writable: boolean; canUse: boolean; choose: (entry: PersonalMemory) => void; changed: (id: string) => void; automaticDisabled: () => void;
}) {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [draft, setDraft] = useState<PersonalMemory>();
  const path = `${personalMemoryPath}?q=${encodeURIComponent(query)}`;
  const entries = useHistory<PersonalMemory[]>(path, open);
  const cache = useQueryClient();
  function refresh(id: string) {
    const filter = { predicate: ({ queryKey }: { queryKey: readonly unknown[] }) =>
      queryKey[0] === sessionKey[0] && typeof queryKey[1] === "string" && queryKey[1].startsWith(personalMemoryPath + "?") };
    cache.setQueriesData<PersonalMemory[]>(filter, (items) => items?.filter((item) => item.id !== id));
    void cache.invalidateQueries(filter);
    changed(id);
  }

  const save = useMutation({ mutationFn: (entry: PersonalMemory) =>
    mutate<PersonalMemory>(`${personalMemoryPath}/${entry.id}`, "PUT",
      { category: entry.category, text: entry.text.trim(), expectedRevision: entry.revision }),
  onSuccess: (saved) => { setDraft(undefined); refresh(saved.id); } });
  const forget = useMutation({ mutationFn: (entry: PersonalMemory) =>
    mutate<void>(`${personalMemoryPath}/${entry.id}?expectedRevision=${entry.revision}`, "DELETE"),
  onSuccess: (_, entry) => { if (draft?.id === entry.id) setDraft(undefined); refresh(entry.id); } });
  const busy = save.isPending || forget.isPending;

  return <>
    <Button onClick={() => setOpen(true)}>个人记忆</Button>
    <Drawer title="个人记忆" open={open} onClose={() => { setOpen(false); setDraft(undefined); }}>
      <div className="workspace-fieldset">
        <AutomaticMemoryControls open={open} writable={writable} changed={refresh}
          close={() => setOpen(false)} disabled={automaticDisabled} />
        <label htmlFor="v2-personal-memory-query">搜索已确认记忆</label>
        <Input id="v2-personal-memory-query" value={query} maxLength={128} onChange={(event) => setQuery(event.target.value)} />
        {writable && <Space><Button disabled={busy} onClick={() => {
          save.reset();
          setDraft({ id: crypto.randomUUID(), category: "BUSINESS", revision: 0, text: "" });
        }}>新增记忆</Button></Space>}
        {draft && <form className="workspace-fieldset" onSubmit={(event) => {
          event.preventDefault();
          if (!busy && draft.text.trim()) save.mutate(draft);
        }}>
          <label htmlFor="v2-personal-memory-category">分类</label>
          <Select<MemoryCategory> id="v2-personal-memory-category" aria-label="记忆分类" value={draft.category}
            disabled={busy} options={Object.entries(personalCategories).map(([value, label]) => ({ value, label }))}
            onChange={(category) => setDraft({ ...draft, category })} />
          <label htmlFor="v2-personal-memory-text">记忆内容</label>
          <Input.TextArea id="v2-personal-memory-text" value={draft.text} maxLength={1000} rows={3}
            disabled={busy} onChange={(event) => setDraft({ ...draft, text: event.target.value })} />
          <Space wrap><Button htmlType="submit" type="primary" disabled={busy || !draft.text.trim()}>确认保存</Button>
            <Button disabled={busy} onClick={() => { setDraft(undefined); save.reset(); }}>取消编辑</Button></Space>
        </form>}
        {(save.error || forget.error) && <Alert type="error" title={(save.error || forget.error)?.message} />}
        {entries.isFetching && <LoadingState message="正在读取个人记忆…" />}
        {entries.error && <ReadError error={entries.error} retry={() => void entries.refetch()} />}
        {!entries.isFetching && !entries.error && entries.data?.length === 0 && <p className="v2-assistant-muted">没有匹配的个人记忆。</p>}
        {!entries.isFetching && !entries.error && entries.data?.map((entry) => <article className="v2-assistant-answer-part" key={entry.id}>
          <strong>{personalCategories[entry.category]} · v{entry.revision}</strong>
          <p>{entry.text}</p>
          {(entry.source || entry.validUntil) && <p className="v2-assistant-muted">
            {entry.source && <Link to={`?session=${entry.source.sessionId}`} onClick={() => setOpen(false)}>来源会话</Link>}
            {entry.validUntil && ` 有效至 ${memoryDate(entry.validUntil)}`}
          </p>}
          <Space wrap>
            {canUse && <Button disabled={busy} onClick={() => { choose(entry); setOpen(false); }}>用于下一问</Button>}
            {writable && <Button disabled={busy} onClick={() => { save.reset(); setDraft(entry); }}>修改</Button>}
            {writable && <Popconfirm title="删除这条个人记忆？" okText="删除" cancelText="取消" onConfirm={() => forget.mutate(entry)}>
              <Button disabled={busy}>删除记忆</Button>
            </Popconfirm>}
          </Space>
        </article>)}
      </div>
    </Drawer>
  </>;
}

function planningReference(params: URLSearchParams): ProjectReference | undefined {
  const id = params.get("projectReference") ?? "";
  const release = Number(params.get("projectRelease"));
  const revision = Number(params.get("projectRevision"));
  if (!projectId.test(id) || !Number.isInteger(revision) || revision < 1 || revision > 0x7fffffff
      || !Number.isInteger(release) || release < 1 || release > 0xffffffff) return;
  return { id, revision, release };
}

function Conversations({ capabilities, draft }: { capabilities: Capabilities; draft?: AssistantDraft }) {
  const [params, select] = useSearchParams();
  const session = params.get("session") || "";
  const referenceTask = params.get(referenceTaskQueryParameter);
  const project = planningReference(params);
  const list = useHistory<Session[]>(sessions);
  const detail = useHistory<History>(sessionPath(session), Boolean(session));
  const cache = useQueryClient();
  const [isTemporary, setTemporary] = useState(false);
  const [temporaryBusy, setTemporaryBusy] = useState(false);
  const [personalMemory, setPersonalMemory] = useState<PersonalMemory>();
  const browserSession = useHistory<{ assistantAvailable?: boolean }>("/session", !session && capabilities.continuation);
  const [question, setQuestion] = useState(draft?.question ?? "");
  const [context, setContext] = useState<HandoffContext | undefined>(
    draft && { sequence: draft.sequence, reference: draft.reference });
  const attached = context?.reference;
  const attachedRead = useReading<{ title: string; purpose: string; reference: ExactCitation }>(context && attached
    ? `/releases/${context.sequence}/knowledge/${encodeURIComponent(attached.knowledgeId)}/${attached.version}?purpose=EXPLORATION&representation=RESOLVED`
    : "", Boolean(attached && capabilities.continuation));
  const disclosure = attachedRead.data;
  const verifiedReference = attached && !attachedRead.isFetching && !attachedRead.error &&
    disclosure?.purpose === "EXPLORATION" && disclosure.reference.sequence === context?.sequence &&
    disclosure.reference.knowledgeId === attached.knowledgeId && disclosure.reference.version === attached.version;
  const canSubmit = !attached || Boolean(verifiedReference);
  const [workMode, setWorkMode] = useState<WorkMode>(project ? "system-planning" : "question");
  const [requestedModel, setRequestedModel] = useState<ModelPreference>("auto");
  const modelCatalog = useHistory<{ choices: ModelPreference[] }>(api + "/models", capabilities.continuation);
  const modelOptions = (modelCatalog.data?.choices ?? ["auto"]).filter((option) => Object.hasOwn(modelLabels, option));
  const modelPreference = modelOptions.includes(requestedModel) ? requestedModel : "auto";
  const [notice, setNotice] = useState("");
  const [progress, setProgress] = useState("");
  const attemptedTurn = useRef<TurnAttempt>(undefined);
  const activeStream = useRef<AbortController>(undefined);
  const [label, setLabel] = useState<string>();
  const [expectedLabel, setExpectedLabel] = useState("");
  const attemptedRename = useRef<{ session: string; expected: string; label: string; key: string }>(undefined);
  const selected = detail.data?.session;
  const turns = detail.data?.turns ?? [];
  useEffect(() => () => activeStream.current?.abort(), []);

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
    setProgress("");
    let command = attemptedTurn.current;
    if (!command || command.question !== text || (command.session !== session && command.originalSelection !== session)) {
      const sequence = project?.release ?? context?.sequence ?? (await read<{ sequence: number }>(api + "/releases/head")).sequence;
      command = { session: session || crypto.randomUUID(), turn: crypto.randomUUID(), question: text,
        sequence, followUp: Boolean(session), originalSelection: session, modelPreference, workMode,
        knowledgeReference: attached,
        personalMemory: personalMemory ? { id: personalMemory.id, revision: personalMemory.revision } : undefined,
        projectMemory: project ? { id: project.id, revision: project.revision } : undefined };
      attemptedTurn.current = command;
    }
    if (!session) {
      await mutate(sessionPath(command.session), "PUT", { label: Array.from(text).slice(0, 55).join("") });
      const next = new URLSearchParams({ session: command.session });
      if (referenceTask) next.set(referenceTaskQueryParameter, referenceTask);
      if (project) {
        next.set("projectReference", project.id);
        next.set("projectRevision", String(project.revision));
        next.set("projectRelease", String(project.release));
      }
      select(next, { replace: true });
    }
    const controller = new AbortController();
    activeStream.current = controller;
    try {
      await streamTurn(command, controller.signal, setProgress);
      return { id: command.session, stopped: controller.signal.aborted };
    } catch (failure) {
      if (controller.signal.aborted) return { id: command.session, stopped: true };
      if (failure instanceof ApiProblem) throw failure;
      throw new ApiProblem(503, "V2_ASSISTANT_TURN_DISCONNECTED", messages[503]);
    } finally {
      activeStream.current = undefined;
      setProgress("");
    }
  }, onSuccess: (saved) => {
    refresh(saved.id);
    if (saved.stopped) return;
    attemptedTurn.current = undefined;
    setQuestion("");
    setContext((current) => current && { sequence: current.sequence });
    setPersonalMemory(undefined);
    setNotice("回合已保存。");
  } });

  const stop = useMutation({ mutationFn: (command: TurnAttempt) =>
    mutate<{ stopped: boolean }>(turnPath(command) + "/cancel", "POST"),
  onSuccess: (receipt, command) => {
    if (receipt.stopped) {
      activeStream.current?.abort();
      attemptedTurn.current = undefined;
      setNotice("已停止生成。可修改问题后重新提交。");
    } else {
      setNotice("回合已完成，可在会话中查看。");
    }
    refresh(command.session);
  } });

  const busy = rename.isPending || archive.isPending || turn.isPending || stop.isPending || temporaryBusy;
  function choose(value: string) {
    setLabel(undefined);
    setNotice("");
    setQuestion("");
    setTemporary(false);
    setContext(undefined);
    setPersonalMemory(undefined);
    attemptedRename.current = undefined;
    attemptedTurn.current = undefined;
    rename.reset();
    archive.reset();
    turn.reset();
    stop.reset();
    const next = new URLSearchParams();
    if (value) next.set("session", value);
    if (referenceTask) next.set(referenceTaskQueryParameter, referenceTask);
    select(next);
  }

  function selectProject(option: ProjectOption) {
    attemptedTurn.current = undefined;
    const next = new URLSearchParams(params);
    next.set("projectReference", option.key);
    next.set("projectRevision", String(option.revision));
    next.set("projectRelease", String(option.release));
    setWorkMode("system-planning");
    select(next, { replace: true });
  }

  function send(event: FormEvent) {
    event.preventDefault();
    const text = question.trim();
    if (canSubmit && text && Array.from(text).length <= questionMaxLength && !busy) {
      setNotice("");
      stop.reset();
      turn.mutate(text);
    }
  }

  const mayChange = Boolean(selected && capabilities.writable && !selected.archived && !detail.isFetching && !detail.error);
  const mayContinue = capabilities.continuation && (!session || Boolean(selected && !selected.archived && !detail.isFetching && !detail.error));
  const questionLength = Array.from(question.trim()).length;
  const sidebar = <aside key="history" className="workspace-panel v2-assistant-sidebar" aria-label="对话历史">
      <h2><Icon name="list" size={18} /> 对话历史</h2>
      <div className="v2-assistant-switcher">
        <Select aria-label="业务会话" showSearch optionFilterProp="label" placeholder="查找或选择会话"
          value={session || undefined} disabled={busy || list.isPending}
          options={(list.data ?? []).map((item) => ({ value: item.id, label: item.label }))
            .concat(selected && selected.archived ? [{ value: selected.id, label: `${selected.label} · 已归档` }] : [])}
          onChange={choose} />
        {capabilities.continuation && <Button disabled={busy || !session} onClick={() => choose("")}>新建会话</Button>}
        <PersonalMemoryDrawer writable={capabilities.writable} canUse={mayContinue && !isTemporary && !busy}
          automaticDisabled={() => {
            if (session) {
              cache.setQueryData<History>([...sessionKey, sessionPath(session)], (history) => history && ({
                ...history, turns: history.turns.map((turn) => turn.answer?.automaticMemoryRevision
                  ? { ...turn, answer: null } : turn),
              }));
              refresh(session);
            }
          }}
          choose={(entry) => { setPersonalMemory(entry); attemptedTurn.current = undefined; turn.reset(); }}
          changed={(id) => {
            if (personalMemory?.id === id && !turn.isPending) { setPersonalMemory(undefined); attemptedTurn.current = undefined; }
            if (session) {
              cache.setQueryData<History>([...sessionKey, sessionPath(session)], (history) => history && ({
                ...history, turns: history.turns.map((turn) => turn.answer?.personalMemoryReference?.id === id
                  ? { ...turn, answer: null } : turn),
              }));
              refresh(session);
            }
          }} />
      </div>
      {list.isPending && <LoadingState message="正在加载会话列表…" />}
      {list.error && <ReadError error={list.error} retry={() => void list.refetch()} />}
      {!list.isPending && !list.error && list.data?.length === 0 && <p className="v2-assistant-muted">暂无活动会话。</p>}
    </aside>;
  const conversation = <div key="conversation" className="v2-assistant-conversation">
      {notice && <p className="v2-assistant-notice" role="status">{notice}</p>}
      {session && <section className="workspace-panel v2-assistant-transcript" aria-label="当前会话">
        {detail.isFetching && <LoadingState message="正在读取当前会话…" />}
        {detail.error && <ReadError error={detail.error} retry={() => void detail.refetch()} />}
        {selected && !detail.isFetching && !detail.error && <>
          <header className="v2-assistant-session-header">
            <div><h2>{selected.label}</h2><p className="v2-assistant-muted">
              {selected.archived && "已归档 · "}{turns.length} 个问答回合
            </p></div>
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
          </header>
          {mayChange && <SessionMemoryControls key={selected.id} id={selected.id} busy={busy} onChange={(message) => { setNotice(message); refresh(selected.id); }} />}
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
          {!turns.length && <p className="v2-assistant-muted">此会话暂无问答。</p>}
          {turns.map((stored) => <article className="v2-assistant-turn" key={stored.id}>
            <div className="v2-assistant-question"><Icon name="user" size={18} /><h3>{stored.question}</h3></div>
            <div className="v2-assistant-reply">
              <SavedAnswer answer={stored.answer} onSelectProject={mayContinue && !busy ? selectProject : undefined} />
              <V2AssistantTaskHandoff session={selected.id} turn={stored.id} answer={stored.answer} />
            </div>
          </article>)}
        </>}
      </section>}
      {!session && !mayContinue && <Feedback message="选择会话以阅读已保存的问答。" />}
      {(mayContinue || turn.isPending) && <section className="workspace-panel v2-assistant-composer">
        <h2>{session ? "继续对话" : isTemporary ? "临时问答" : "发起新对话"}</h2>
        {!session && browserSession.data?.assistantAvailable && <Space wrap>
          <Button aria-pressed={isTemporary} disabled={busy} onClick={() => setTemporary((value) => !value)}>
            {isTemporary ? "返回可保存会话" : "临时问答"}
          </Button>
        </Space>}
        {attached && <section className="workspace-fieldset" aria-label="本轮知识来源">
          {attachedRead.isFetching ? <p className="v2-assistant-muted" role="status">正在核对引用和当前阅读权限…</p>
            : verifiedReference && disclosure ? <Space wrap>
              <Link to={citedKnowledge(attached.knowledgeId, attached.version, disclosure.reference.sequence)}>{disclosure.title}</Link>
              <span className="v2-assistant-muted">R{disclosure.reference.sequence} · v{attached.version} · 本地取证</span>
            </Space> : <Alert type="warning" title="当前无法核对选中的知识。可重试，或移除引用后继续。" />}
          <Space wrap>
            {attachedRead.error && <Button disabled={busy || attachedRead.isFetching} onClick={() => void attachedRead.refetch()}>重新核对引用</Button>}
            <Button disabled={busy} onClick={() => {
              attemptedTurn.current = undefined;
              setContext((current) => current && { sequence: current.sequence });
              turn.reset();
            }}>移除知识引用</Button>
          </Space>
        </section>}
        {isTemporary ? <TemporaryQuestion initialQuestion={question} context={context} canSubmit={canSubmit}
          proofUpdatedAt={attached ? attachedRead.dataUpdatedAt : undefined} onBusyChange={setTemporaryBusy} />
          : <form className="workspace-fieldset" onSubmit={send}>
          <Space wrap>
            <label htmlFor="v2-assistant-work-mode">任务</label>
            <Select<WorkMode> id="v2-assistant-work-mode" aria-label="任务" value={workMode} options={workModes}
              disabled={busy} onChange={(value) => { attemptedTurn.current = undefined; setWorkMode(value); turn.reset(); }} />
            {!attached && <><label htmlFor="v2-assistant-model">模型</label>
            <Select<ModelPreference> id="v2-assistant-model" aria-label="模型" value={modelPreference}
              loading={modelCatalog.isFetching} disabled={busy || modelOptions.length < 2}
              options={modelOptions.map((option) => ({ value: option, label: modelLabels[option] }))}
              onChange={(value) => { attemptedTurn.current = undefined; setRequestedModel(value); turn.reset(); }} />
            {!modelCatalog.isFetching && modelOptions.length < 2 && <span className="v2-assistant-muted">
              {modelCatalog.isError ? "模型列表暂时不可用" : "当前使用知识检索与业务工具"}
            </span>}</>}
          </Space>
          {project && <Space wrap>
            <span className="v2-assistant-muted">项目依据 · R{project.release} · 修订 {project.revision}</span>
            <Button disabled={busy} onClick={() => {
              attemptedTurn.current = undefined;
              const next = new URLSearchParams(params);
              for (const key of ["projectReference", "projectRevision", "projectRelease"]) next.delete(key);
              select(next, { replace: true });
            }}>移除项目引用</Button>
          </Space>}
          {personalMemory && <Space wrap>
            <span className="v2-assistant-muted">下一问使用个人记忆 · {personalCategories[personalMemory.category]} · v{personalMemory.revision}</span>
            <Button disabled={busy} onClick={() => { attemptedTurn.current = undefined; setPersonalMemory(undefined); }}>移除记忆引用</Button>
          </Space>}
          <div className="v2-assistant-form-heading">
            <label htmlFor="v2-assistant-question">业务问题</label>
            <span id="v2-assistant-question-length" className={questionLength > questionMaxLength ? "v2-assistant-over-limit" : "v2-assistant-muted"}>
              {questionLength} / {questionMaxLength} 字
            </span>
          </div>
          <Input.TextArea id="v2-assistant-question" aria-describedby="v2-assistant-question-length" rows={3}
            status={questionLength > questionMaxLength ? "error" : undefined} maxLength={questionMaxLength * 2} value={question}
            onChange={(event) => setQuestion(event.target.value)} disabled={busy} />
          {!session && !questionLength && !attached && <Space wrap aria-label="常用问题">
            {questionExamples.map((example) => <Button key={example} disabled={busy} onClick={() => setQuestion(example)}>
              {example}
            </Button>)}
          </Space>}
          {progress && <p className="v2-assistant-notice" role="status">{progress}</p>}
          {turn.error && !stop.data?.stopped && <Alert type="error" title={turn.error.message} />}
          {stop.error && <Alert type="error" title={stop.error.message} />}
          <Space wrap><Button type="primary" htmlType="submit" loading={turn.isPending}
            disabled={busy || !canSubmit || !questionLength || questionLength > questionMaxLength}>{turn.error && !stop.data?.stopped ? "重试提交" : "提交问题"}</Button>
            {turn.isPending && progress && <Button loading={stop.isPending} onClick={() => {
              if (attemptedTurn.current) stop.mutate(attemptedTurn.current);
            }}>停止生成</Button>}</Space>
        </form>}
      </section>}
    </div>;
  return <div className={`v2-assistant-layout${draft ? " v2-assistant-layout-draft" : ""}`}>
    {draft ? [conversation, sidebar] : [sidebar, conversation]}
  </div>;
}

function citedKnowledge(id: string, version: number, sequence?: number) {
  return `/knowledge/${encodeURIComponent(id)}/${version}${sequence ? `?release=${sequence}` : ""}`;
}

const relationLabels: Record<string, string> = {
  REQUIRES: "依赖", PRODUCES: "产生", PRECEDES: "先于", RELATED: "关联", INHERITS: "继承", GOVERNS: "约束",
};

function GraphAnswer({ graph, sequence, id }: { graph: NonNullable<Answer["graph"]>; sequence: number; id: string }) {
  if (!graph.route) {
    const hint = graph.status === "NEEDS_ENDPOINTS" ? "可补充两个条目的精确引用后继续查关系。"
      : graph.status === "NO_PATH" ? "当前发行中未找到这两个条目之间可核对的关系。"
        : "图谱关系目前无法复核。";
    return <section className="v2-assistant-answer-part" aria-label="知识关系">
      <h4><Icon name="branch" size={16} /> 知识关系</h4><p>{hint}</p>
    </section>;
  }
  const titles = new Map(graph.route.nodes.map(({ ref, title }) => [ref, title]));
  function link(ref: string) {
    const [id, version] = ref.split("@");
    return <Link to={citedKnowledge(id, Number(version), sequence)}>{titles.get(ref) ?? ref}</Link>;
  }
  return <section id={id} className="v2-assistant-answer-part" aria-label="已核对的知识关系">
    <h4><Icon name="branch" size={16} /> 知识关系</h4>
    <ol className="v2-assistant-answer-list v2-assistant-relations">{graph.route.edges.map((edge) => <li key={edge.ref}>
      <p className="v2-assistant-relation">{link(edge.source)}
        <strong>{relationLabels[edge.type] ?? edge.type}</strong>{link(edge.target)}</p>
      {edge.reason && <RichText text={edge.reason} />}
      {edge.conditions != null && <details><summary>适用条件</summary><p>{JSON.stringify(edge.conditions)}</p></details>}
      <small className="v2-assistant-muted">{edge.ref}</small>
    </li>)}</ol>
  </section>;
}

function displayModel({ provider, model }: ModelUsage) {
  const providerLabel = provider === "openai" ? "OpenAI" : provider === "deepseek" ? "DeepSeek" : provider;
  return `${providerLabel} · ${model}`;
}

function businessAnswerOf(answer: Answer) {
  const business = answer.businessAnswer;
  if (business?.version !== "reference-business-answer-v5" || !Object.hasOwn(businessAnswerStatuses, business.status)
      || !Array.isArray(business.sections) || !business.sections.length) return;
  if (business.sections.every(({ dimension, text }) => Object.hasOwn(businessAnswerLabels, dimension) && typeof text === "string")) {
    return business;
  }
}

function BusinessAnswerSummary({ business, answer, graphId, toolsId }: {
  business: BusinessAnswer; answer: Answer; graphId: string; toolsId: string;
}) {
  const points = answer.points ?? [];
  const edgeRefs = new Set(answer.graph?.route?.edges.map((edge) => edge.ref));
  return <section className="v2-assistant-answer-part" aria-label="业务回答">
    <p className="v2-assistant-muted">{answer.missingEvidence?.guidance || businessAnswerStatuses[business.status]}</p>
    <ul className="v2-assistant-answer-list">{business.sections.map(({ dimension, kind, text, pointIndexes, relationshipRefs, tool }, index) => {
      const sources = (pointIndexes ?? []).flatMap((pointIndex) => points[pointIndex] ? [points[pointIndex]] : []);
      return <li key={`${dimension}-${index}`}>
        <strong>{businessAnswerLabels[dimension]}</strong>
        {kind === "UNKNOWN" && <span className="v2-assistant-citation v2-assistant-muted">待确认</span>}
        {kind === "RECOMMENDATION" && <span className="v2-assistant-citation v2-assistant-muted">建议</span>}
        {kind === "REFERENCE" && <span className="v2-assistant-citation v2-assistant-muted">案例参考</span>}
        {kind === "FACT" && sources.length > 0
          ? sources.map((point) => <RichText key={`${point.reference.knowledgeId}@${point.reference.version}:${point.quote}`} text={point.text} />)
          : <RichText text={text} />}
        {sources.length > 0 && <details className="v2-assistant-answer-sources"><summary>核对原文</summary>
          {sources.map(({ reference, quote }) => <blockquote key={`${reference.knowledgeId}@${reference.version}:${quote}`} className="v2-assistant-quote">
            <Link to={citedKnowledge(reference.knowledgeId, reference.version, reference.sequence)}>
              {quote} <span className="v2-assistant-citation">R{reference.sequence} · v{reference.version}</span>
            </Link>
          </blockquote>)}
        </details>}
        {relationshipRefs?.some((ref) => edgeRefs.has(ref)) && <a href={`#${graphId}`}>查看关系依据</a>}
        {tool && answer.businessTools?.[tool] && <a href={`#${toolsId}`}>查看工具回执</a>}
      </li>;
    })}</ul>
  </section>;
}

function SavedAnswer({ answer, onSelectProject }: { answer?: Answer | null; onSelectProject?: (option: ProjectOption) => void }) {
  const answerId = useId();
  if (!answer) return <p className="v2-assistant-muted">当前来源已不可用，此回合仅保留原问题。</p>;
  const graphId = `${answerId}-graph`;
  const toolsId = `${answerId}-tools`;
  const sequence = answer.sequence ?? answer.release?.sequence;
  const findings = answer.findings?.filter((finding) => typeof finding.text === "string") ?? [];
  const candidateTrial = answer.businessTools?.scenarioTrial;
  const scenarioTrial = candidateTrial && Object.hasOwn(scenarioTrialCopy, candidateTrial.kind) ? candidateTrial : undefined;
  const business = businessAnswerOf(answer);
  const retrievalHint = scenarioTrial ? "已按题设完成试算，其他业务结论仍待核实。"
    : answer.points?.length ? "部分原句可供查阅，其余结论仍待核实。" : "已找到可查阅资料，尚未核实是否能直接回答这个问题。";
  return <>
    <div className="v2-assistant-answer-heading">
      <strong><Icon name="atlas" size={18} /> 助手回答</strong>
      {sequence != null && <span className="v2-assistant-badge">发行 R{sequence}</span>}
      {answer.memoryUsage && <span className="v2-assistant-badge">
        本地会话上下文窗口 · {answer.memoryUsage.sourceCount} 条来源 · 约 {answer.memoryUsage.estimatedTokens} Token
      </span>}
      {answer.personalMemoryReference && <span className="v2-assistant-badge">
        {answer.automaticMemoryRevision ? "自动匹配个人记忆" : "个人记忆"} · v{answer.personalMemoryReference.revision}
      </span>}
      {answer.model && <span className="v2-assistant-badge">采用模型 · {displayModel(answer.model)}</span>}
      {business && !answer.model && <span className="v2-assistant-badge">本机取证</span>}
      {answer.attemptedModelUsage && !answer.model && <span className="v2-assistant-badge">
        已尝试模型 · {displayModel(answer.attemptedModelUsage)}
      </span>}
    </div>
    {!business && (answer.status === "INSUFFICIENT_EVIDENCE" || answer.status === "NO_MATCH") ?
      <p className="v2-assistant-muted">{answer.missingEvidence?.guidance || "当前可用证据不足以回答这个问题。"}</p> : null}
    {!business && answer.status === "RETRIEVAL_ONLY" && <p className="v2-assistant-muted">
      {answer.fallbackReason && fallbackMessages[answer.fallbackReason]}
      {retrievalHint}
    </p>}
    {business && <BusinessAnswerSummary business={business} answer={answer} graphId={graphId} toolsId={toolsId} />}
    {!business && answer.points?.length ? <section className="v2-assistant-answer-part" aria-label="助手解读">
      <h4>助手解读</h4>
      <ul className="v2-assistant-answer-list">{answer.points.map(({ reference, text, quote, kind }) =>
        <li key={`${reference.sequence}:${reference.knowledgeId}@${reference.version}:${quote}`}>
          {kind && answerPointLabels[kind] && <strong>{answerPointLabels[kind]}</strong>}
          {text !== quote && <RichText text={text} />}
          <blockquote className="v2-assistant-quote"><Link to={citedKnowledge(reference.knowledgeId, reference.version, reference.sequence)}>
            {quote} <span className="v2-assistant-citation">R{reference.sequence} · v{reference.version}</span>
          </Link></blockquote>
        </li>)}</ul>
    </section> : null}
    {answer.graph && answer.sequence && <GraphAnswer id={graphId} graph={answer.graph} sequence={answer.sequence} />}
    {answer.businessTools && <BusinessToolAnswer id={toolsId} tools={{ ...answer.businessTools, scenarioTrial }} onSelectProject={onSelectProject} />}
    {findings.length > 0 && <section className="v2-assistant-answer-part" aria-label="分析发现">
      <h4>分析发现</h4>{findings.map((finding, index) => <RichText key={index} text={finding.text} />)}
    </section>}
    {Boolean(answer.knowledge?.length || answer.evidence?.length) && <section className="v2-assistant-answer-part" aria-label="引用证据">
      <h4><Icon name="book" size={16} /> 引用证据</h4>
      <ul className="v2-assistant-answer-list">
        {answer.knowledge?.map((item) => <li key={`${item.ref.id}@${item.ref.version}`}>
          <Link to={citedKnowledge(item.ref.id, item.ref.version, answer.release?.sequence)}>{item.title}</Link>
          <span className="v2-assistant-citation">{answer.release && `R${answer.release.sequence} · `}v{item.ref.version}</span>
          {typeof item.summary === "string" && <RichText text={item.summary} />}
        </li>)}
        {answer.evidence?.map(({ reference, title, excerpt }) => <li key={`${reference.sequence}:${reference.knowledgeId}@${reference.version}`}>
          <Link to={citedKnowledge(reference.knowledgeId, reference.version, reference.sequence)}>{title}</Link>
          <span className="v2-assistant-citation">R{reference.sequence} · v{reference.version}</span>
          {typeof excerpt === "string" && <RichText text={excerpt} />}
        </li>)}
      </ul>
    </section>}
  </>;
}

const calculationMessages: Record<string, string> = {
  MISSING_INPUT: "需要补充数值参数。",
  INCONSISTENT_INPUT: "输入值与公式规则不一致。",
  ZERO_DENOMINATOR: "分母为零，无法计算。",
  OUT_OF_RANGE: "输入超出公式适用范围。",
};

function ProjectOptions({ options, select }: { options: ProjectOption[]; select?: (option: ProjectOption) => void }) {
  const labels = options.map((option) => option.title);
  return <><p>选择与本次续作对应的项目。</p><ul className="v2-assistant-answer-list">
    {options.map((option) => {
      const duplicate = labels.indexOf(option.title) !== labels.lastIndexOf(option.title);
      const label = `${option.title} · 修订 ${option.revision}${duplicate ? ` · ${option.key.slice(0, 8)}` : ""}`;
      return <li key={option.key}>{select ? <Button onClick={() => select(option)}>{label}</Button> : <span>{label}</span>}</li>;
    })}
  </ul></>;
}

function BusinessToolAnswer({ id, tools: { project, formula, refundTrial, scenarioTrial }, onSelectProject }: {
  id: string; tools: NonNullable<Answer["businessTools"]>; onSelectProject?: (option: ProjectOption) => void;
}) {
  const calculation = formula?.receipt?.calculation;
  const citation = formula?.receipt?.reference;
  if (!project && !formula && !refundTrial && !scenarioTrial) return null;
  return <section id={id} className="v2-assistant-answer-part" aria-label="业务工具结果">
    <h4><Icon name="chart" size={16} /> 业务工具结果</h4>
    <div className="v2-assistant-tool-results">
      {project && <section className="v2-assistant-tool" aria-label="系统规划">
        <h5>系统规划</h5>
        {project.status === "VERIFIED"
          ? <><p><strong>{project.title}</strong> · 修订 {project.revision} · {project.systemCount} 项系统选型</p>
            {project.goal && <RichText text={project.goal} />}
            {project.background && <RichText text={project.background} />}
            {project.choices?.length ? <ul className="v2-assistant-answer-list">{project.choices.map(({ topic, module, decision }) =>
              <li key={`${topic}/${module}`}>{module} · {projectDecisions[decision] ?? decision}</li>)}</ul> : null}</>
          : project.options && project.options.length > 0
            ? <ProjectOptions options={project.options} select={onSelectProject} />
            : <p>{project.status === "NEEDS_INPUT" ? "请提供一个项目标识和对应修订号。" : "当前无法读取该规划修订。"}</p>}
      </section>}
      {formula && <section className="v2-assistant-tool" aria-label="业务计算">
        <h5>业务计算</h5>
        {calculation && citation ? <>
          <Link to={citedKnowledge(citation.knowledgeId, citation.version, citation.sequence)}>{formula.receipt?.label}</Link>
          {calculation.status === "CALCULATED" ? <p><strong>{[formula.exactValue, calculation.unit].filter(Boolean).join(" ")}</strong></p>
            : <p>{calculationMessages[calculation.status] ?? "当前无法复算。"}</p>}
          {!!calculation.affectedFields.length && <p>涉及字段 · {calculation.affectedFields.join("、")}</p>}
          {!!calculation.conditionsToConfirm.length && <ul>{calculation.conditionsToConfirm.map((condition, index) =>
            <li key={index}>{condition}</li>)}</ul>}
        </> : <p>{formula.status === "NEEDS_INPUT" ? "请提供精确知识引用、带引号的公式名及数值参数。" : "当前无法读取该公式。"}</p>}
      </section>}
      {refundTrial && <RefundTrialAnswer trial={refundTrial} />}
      {scenarioTrial && <ScenarioTrialAnswer trial={scenarioTrial} />}
    </div>
  </section>;
}

const refundTrialStatusMessages: Record<Exclude<RefundTrial["status"], typeof refundCalculated>, string> = {
  NEEDS_INPUT: "请补充原成交行、订单券及要退的行。",
  NOT_AUTHORIZED: "当前账号无法使用这项试算。",
  UNAVAILABLE: "当前无法取得试算所需的规则。",
};

function RefundTrialAnswer({ trial }: { trial: RefundTrial }) {
  const citation = trial.reference;
  return <section className="v2-assistant-tool" aria-label="优惠券分摊与退款试算">
    <h5>优惠券分摊与退款试算</h5>
    {trial.status === refundCalculated ? <ul>
      {trial.amounts.map(({ type, state, currency, amount, line }) => {
        if (!Object.hasOwn(refundAmountLabels, type)) return null;
        return <li key={`${type}:${line ?? ""}`}>
          {line == null ? null : `第 ${line} 行 · `}{refundAmountLabels[type]} · <strong>
            {state === refundCalculated && amount != null ? `${amount} ${currency === "CNY" ? "元" : currency}` : "待确认"}
          </strong>
        </li>;
      })}
    </ul> : trial.conditionsToConfirm.length === 0 && <p>{refundTrialStatusMessages[trial.status]}</p>}
    {trial.conditionsToConfirm.length > 0 && <ul>
      {trial.conditionsToConfirm.map((condition) => <li key={condition}>{condition}</li>)}
    </ul>}
    {citation && <Link to={citedKnowledge(citation.knowledgeId, citation.version, citation.sequence)}>
      分摊规则 · R{citation.sequence} · v{citation.version}
    </Link>}
  </section>;
}

const scenarioTrialCopy = {
  CAMPAIGN_ESTIMATE: { title: "活动增量试算", scope: "该结果仅按题设推算。实际业绩须另行核对。" },
  RECHECK_LIMIT: { title: "复检放行上限", scope: "此处仅给出题设条件下的放行上限。实际放行须经批准。" },
  INVOICE_REMAINING: { title: "发票可匹配数量试算", scope: "可匹配数量按题设推算。实际凭证和差异审批仍待核实。" },
};

function ScenarioTrialAnswer({ trial }: { trial: ScenarioTrial }) {
  const { title, scope } = scenarioTrialCopy[trial.kind];
  const { knowledgeId, version, sequence } = trial.reference;
  return <section className="v2-assistant-tool" aria-label={title}>
    <h5>{title}</h5>
    <p>{scope}</p>
    <ul>{trial.lines.map((line) => <li key={line}>{line}</li>)}</ul>
    {trial.conditionsToConfirm.length > 0 && <>
      <p><strong>待确认条件</strong></p>
      <ul>{trial.conditionsToConfirm.map((condition) => <li key={condition}>{condition}</li>)}</ul>
    </>}
    <Link to={citedKnowledge(knowledgeId, version, sequence)}>试算依据 · R{sequence} · v{version}</Link>
  </section>;
}
