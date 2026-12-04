import { useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Input, Popconfirm, Select, Space, Tabs, Tag } from "antd";
import { Link, Route, Routes, useBeforeUnload, useNavigate, useParams, useSearchParams } from "react-router";
import { ApiProblem } from "./api";
import { Feedback, Load, LoadingState, PageHeader, TableScroll } from "./components/presentation";
import { AuthoredSections } from "./authored-content";
import { DraftFields, DraftPreview, ImageUpload, REVIEW_STATUS, type Content, type DraftBase, type DraftImage, type DraftTopic,
  type ReviewStatus } from "./draft-fields";
import { TYPE } from "./explore";
import { ImportWorkspace } from "./import-workspace";
import { V2ContentTasks } from "./v2-content-tasks";
import { hasDraftRevision, originalRevisionLink, ReadRevisionSeed, useV2DraftCatalog, type RevisionSeed } from "./v2-revision-source";

const web = "/api/v2/web";
const api = "/governance";
const readingEnabled = import.meta.env.VITE_BIZATLAS_V2_READING === "true";
const signIn = "/oauth2/authorization/bizatlas-v2-web";
const queryRoot = ["v2-governance"] as const;
const draftsPath = api + "/drafts";
const reviewsPath = api + "/reviews";
const blank: Content = { title: "", summary: "", scope: "", type: "CAPABILITY", topic: "", domain: "", fields: {} };
const HTTP = { noContent: 204, unauthorized: 401, conflict: 409, invalidContent: 422 } as const;
const EXPLORATION_RELEASED: ReviewStatus = "RELEASED";
const messages: Record<number, string> = {
  400: "请检查名称、分类和正文格式。",
  401: "会话已结束，请登录 V2。",
  403: "当前账号没有执行此操作的权限。",
  404: "该条目已不可用，请核对地址和当前权限。",
  409: "修订或审核状态已变化，请核对服务端记录后再操作。",
  413: "提交内容超出大小限制。",
  415: "请选择 PNG 图片或检查提交格式。",
  422: "请补齐摘要、适用范围和此知识类型要求的正文后重新送审。",
  429: "操作过于频繁，请稍后再试。",
  503: "V2 服务暂时不可用，请重试原操作。",
};

function rememberGovernanceEntry() {
  sessionStorage.setItem("bizatlas-v2-reading-return", window.location.pathname + window.location.search);
}

interface Session { headerName: string; csrfToken: string }
interface Draft { id: string; revision: number; base?: DraftBase; content: Content; images: DraftImage[] }
interface ReviewEntry { reviewId: number; revision: number; status: ReviewStatus; title: string }
interface ExactKnowledge { sequence: number; knowledgeId: string; version: number }
interface Review extends Omit<ReviewEntry, "title"> {
  draftId: string;
  content: Content;
  reason: string;
  mayApprove: boolean;
  mayReject: boolean;
  mayRelease: boolean;
  mayWithdraw: boolean;
  images: DraftImage[];
  base?: ExactKnowledge;
  published?: ExactKnowledge;
}
interface Receipt { reviewId: number; eventId?: string; sequence?: number }
interface FormalSource {
  claim: string;
  text: string;
  title: string | null;
  url: string;
  locator: string;
  stance: string;
}
interface FormalStatus {
  sequence: number | null;
  evidenceReady: boolean;
  approved: boolean;
  maySubmit?: boolean;
  mayApprove: boolean;
  mayRelease: boolean;
  evidence: FormalSource[];
  submitted?: FormalSelection;
  composition?: { relation: string; relationVersion: number; source: string; target: string; reason: string;
    conditions: string | null; bundle: string; bundleVersion: number; title: string;
    entries: { key: string; label: string; member: string | null; conditions: string | null; eligible: boolean }[];
    evidence: FormalSource[] };
}
type FormalSelection = { relation: string; bundle: string };
type ReviewAction = "APPROVE" | "REJECT" | "RELEASE" | "FORMAL_SUBMIT" | "FORMAL_APPROVE" | "FORMAL_RELEASE" | "WITHDRAW";

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(web + path, { credentials: "same-origin", cache: "no-store", ...init });
  } catch (failure) {
    if (init?.signal?.aborted) throw failure;
    throw new ApiProblem(503, "V2_UNAVAILABLE", messages[503]);
  }
  if (!response.ok) {
    const failure = await response.json().catch(() => ({}));
    throw new ApiProblem(response.status, failure.code || "V2_REQUEST_FAILED", messages[response.status] || messages[503]);
  }
  if (response.status === HTTP.noContent) return undefined as T;
  return response.json().catch(() => { throw new ApiProblem(503, "V2_BAD_RESPONSE", messages[503]); });
}

function useRead<T>(path: string, enabled = true) {
  return useQuery<T, ApiProblem>({
    queryKey: [...queryRoot, path], queryFn: ({ signal }) => request(path, { signal }), retry: false, gcTime: 0, enabled,
  });
}

async function write<T>(path: string, method: "PUT" | "POST", payload?: object | FormData, key?: string) {
  const session = await request<Session>("/session");
  const headers: Record<string, string> = { [session.headerName]: session.csrfToken };
  if (payload && !(payload instanceof FormData)) headers["Content-Type"] = "application/json";
  if (key) headers["Idempotency-Key"] = key;
  return request<T>(path, { method, headers, body: payload instanceof FormData ? payload : payload && JSON.stringify(payload) });
}

function useCommandKey() {
  const previous = useRef<{ fingerprint: string; key: string }>(null);
  return (fingerprint: string) => {
    if (previous.current?.fingerprint !== fingerprint) previous.current = { fingerprint, key: crypto.randomUUID() };
    return previous.current.key;
  };
}

function Problem({ failure }: { failure: Error | null }) {
  if (!failure) return null;
  return <Alert type="error" showIcon title={failure.message}
    action={failure instanceof ApiProblem && failure.status === HTTP.unauthorized
      ? <Button href={signIn} onClick={rememberGovernanceEntry}>重新登录</Button> : undefined} />;
}

function ReviewList({ items, label, empty }: { items: ReviewEntry[]; label: string; empty: string }) {
  return items.length ? <TableScroll label={label}>
    <table className="workspace-table">
      <thead><tr><th scope="col">知识</th><th scope="col">草稿修订</th><th scope="col">状态</th></tr></thead>
      <tbody>{items.map((item) => <tr key={item.reviewId}><td><Link to={`/manage/review/${item.reviewId}`}>{item.title}</Link></td>
        <td>{item.revision}</td><td>{REVIEW_STATUS[item.status]}</td></tr>)}</tbody>
    </table>
  </TableScroll> : <Feedback message={empty} />;
}

function Index() {
  const drafts = useRead<{ items: Draft[] }>(draftsPath);
  const reviews = useRead<ReviewEntry[]>(reviewsPath);
  return <>
    <PageHeader title="V2 知识管理" description="管理工作草稿、审核和探索发行。"
      actions={drafts.isSuccess && <Space wrap><Link to="/workbench">知识生产工作台</Link><Link to="/manage/imports">批量导入知识</Link>
        <Link className="primary-button" to="/manage/new">新建草稿</Link></Space>} />
    <section className="workspace-panel">
      <h2>我的工作草稿</h2>
      <Load state={drafts}>{({ items }) => items.length ? <TableScroll label="工作草稿">
        <table className="workspace-table">
          <thead><tr><th scope="col">标题</th><th scope="col">知识类型</th><th scope="col">已保存修订</th></tr></thead>
          <tbody>{items.map((item) => <tr key={item.id}><td><Link to={`/manage/${item.id}`}>{item.content.title}</Link></td>
            <td>{TYPE[item.content.type]}</td><td>{item.revision}</td></tr>)}</tbody>
        </table>
      </TableScroll> : <Feedback message="暂无工作草稿。" />}</Load>
    </section>
    <section className="workspace-panel">
      <h2>待审核和待发行</h2>
      <Load state={reviews}>{(items) => <ReviewList items={items} label="待审核和待发行"
        empty="当前没有待审核或待发行的知识。" />}</Load>
    </section>
  </>;
}

function Editor({ initial, topics, seed }: { initial?: Draft; topics: DraftTopic[]; seed?: RevisionSeed }) {
  const navigate = useNavigate();
  const client = useQueryClient();
  const [id] = useState(() => initial?.id || crypto.randomUUID());
  const [saved, setSaved] = useState(initial);
  const [content, setContent] = useState(initial?.content ?? seed?.content ?? blank);
  const [dirty, setDirty] = useState(false);
  const base = saved?.base ?? seed?.base;
  const baseLabel = base && `起草基准 R${base.release} · ${base.id}@${base.version}`;
  const path = draftsPath + "/" + id;
  const history = useRead<ReviewEntry[]>(path + "/reviews", Boolean(saved));
  const key = useCommandKey();
  const save = useMutation({
    mutationFn: () => write<Draft>(path, "PUT", { revision: saved?.revision ?? 0, base, content }),
    onSuccess: (draft) => {
      setSaved(draft);
      setContent(draft.content);
      setDirty(false);
      client.setQueryData([...queryRoot, path], draft);
      void client.invalidateQueries({ queryKey: [...queryRoot, draftsPath] });
      if (!initial) navigate(`/manage/${draft.id}`, { replace: true });
    },
  });
  const submit = useMutation({
    mutationFn: (draft: Draft) => {
      const payload = { revision: draft.revision, images: draft.images.map((image) => image.id) };
      return write<Receipt>(path + "/reviews", "POST", payload, key(JSON.stringify(payload)));
    },
    onSuccess: ({ reviewId }) => navigate(`/manage/review/${reviewId}`, { state: { draft: id } }),
  });
  const [replaces, setReplaces] = useState<string>();
  const upload = useMutation({
    mutationFn: ({ asset, data, revision, replaced }: { asset: string; data: FormData; revision: number; replaced?: string }) => {
      data.set("revision", String(revision));
      if (replaced) data.set("replaces", replaced);
      return write<DraftImage>(`${path}/images/${asset}`, "PUT", data);
    },
    onSuccess: (image, { replaced }) => {
      const update = (draft: Draft | undefined) => draft && ({
        ...draft, images: [...draft.images.filter(({ id }) => id !== replaced && id !== image.id), image],
      });
      setSaved(update);
      client.setQueryData<Draft>([...queryRoot, path], update);
    },
  });
  useBeforeUnload((event) => { if (dirty) event.preventDefault(); });
  const pending = save.isPending || submit.isPending || upload.isPending;
  const [tab, setTab] = useState("edit");
  return <>
    <PageHeader title={saved ? "编辑知识草稿" : base ? "起草知识修订" : "起草知识"} eyebrow="V2 知识管理"
      actions={<Space wrap>
        <Button onClick={() => { if (!dirty || window.confirm("本次修改尚未保存，返回草稿列表？")) navigate("/manage"); }}>
          返回列表
        </Button>
        <Button type="primary" loading={save.isPending} disabled={pending || !content.title.trim() || !content.topic || !content.domain}
          onClick={() => save.mutate()}>保存草稿</Button>
      </Space>} />
    {(saved || base) && <div className="context-band">{saved && <strong>已保存修订 {saved.revision}</strong>}
      {base && (readingEnabled ? <Link to={originalRevisionLink(base)} target="_blank" rel="noopener">{baseLabel}</Link> :
        <span>{baseLabel}</span>)}</div>}
    <Problem failure={save.error} />
    {save.error instanceof ApiProblem && save.error.status === HTTP.conflict && saved &&
      <Link target="_blank" to={`/manage/${id}`}>在新标签页核对已保存版本</Link>}
    <section className="workspace-panel">
      <Tabs activeKey={tab} onChange={setTab} items={[
        { key: "edit", label: "编辑内容", children: <DraftFields content={content} topics={topics} disabled={pending}
          fixedType={Boolean(saved || base)} change={(update) => {
            setContent((current) => ({ ...current, ...update }));
            setDirty(true);
          }} /> },
        { key: "preview", label: "阅读预览", children: <>
          <DraftPreview content={content} images={saved?.images ?? []} imageApi={web} imagePath={path + "/images"} />
          <Problem failure={submit.error} />
          {dirty && <p>保存当前修改后可送审。</p>}
          <Button type="primary" loading={submit.isPending} disabled={dirty || !saved || pending}
            onClick={() => saved && submit.mutate(saved)}>提交审核</Button>
        </> },
        { key: "images", label: "图片资源", children: saved ? <>
          {saved.images.length > 0 && <div className="workspace-columns"><label>替换草稿中的图片
            <Select aria-label="替换草稿中的图片" placeholder="新增图片" value={replaces} allowClear disabled={pending}
              virtual={false}
              options={saved.images.map((image) => ({ value: image.id, label: `${image.caption} · ${image.alt}` }))}
              onChange={setReplaces} />
          </label></div>}
          <ImageUpload disabled={pending} send={(asset, data) => upload.mutateAsync({ asset, data,
            revision: saved.revision, replaced: replaces })} onSaved={() => setReplaces(undefined)} />
          <AuthoredSections imageApi={web} imagePath={path + "/images"} content={{ images: saved.images }} />
        </> : <Feedback message="保存草稿后可以上传并关联 PNG。" /> },
      ]} />
    </section>
    {saved && <section className="workspace-panel">
      <h2>审核与发行记录</h2>
      <Load state={history}>{(items) => <ReviewList items={items} label="审核与发行记录"
        empty="尚无审核记录。" />}</Load>
    </section>}
  </>;
}

function ExistingEditor({ topics, id }: { topics: DraftTopic[]; id: string }) {
  const draft = useRead<Draft>(draftsPath + "/" + encodeURIComponent(id));
  return <Load state={draft}>{(initial) => <Editor key={initial.id} topics={topics} initial={initial} />}</Load>;
}

function DraftPage() {
  const { id = "new" } = useParams();
  const [params] = useSearchParams();
  const topics = useV2DraftCatalog();
  if (id !== "new" && !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(id)) {
    return <Feedback message="此工作入口尚未迁移到 V2。"><Link to="/manage">返回知识管理</Link></Feedback>;
  }
  return <Load state={topics}>{(data) => {
    if (id !== "new") return <ExistingEditor topics={data} id={id} />;
    if (!hasDraftRevision(params)) return <Editor topics={data} />;
    if (!readingEnabled) {
      return <Feedback error message="当前环境未开启 V2 知识读取，无法回查起草基准。" />;
    }
    return <ReadRevisionSeed params={params} topics={data}>{(seed) =>
      <Editor key={`${seed.base.id}@${seed.base.version}:${seed.base.release}`} topics={data} seed={seed} />}
    </ReadRevisionSeed>;
  }}</Load>;
}

const reviewActions = {
  APPROVE: { path: "decision", label: "批准" }, REJECT: { path: "decision", label: "退回" },
  RELEASE: { path: "release", label: "探索发行" }, WITHDRAW: { path: "withdraw", label: "撤回" },
  FORMAL_SUBMIT: { path: "formal-composition", label: "提交联合复核" },
  FORMAL_APPROVE: { path: "formal-review", label: "正式复核通过" },
  FORMAL_RELEASE: { path: "formal-release", label: "正式发行" },
} as const;
const evidenceStance: Record<string, string> = { SUPPORTS: "支持", CONTEXT: "背景", CONTRADICTS: "反证" };

function FormalSources({ evidence }: { evidence: FormalSource[] }) {
  return evidence.length > 0 && <ul>{evidence.map((source, index) =>
    <li key={`${source.claim}:${index}`}>{source.text} · <a href={source.url} target="_blank" rel="noreferrer">
      {source.title || "来源"}</a> · {source.locator} · {evidenceStance[source.stance] ?? "待核对"}</li>)}</ul>;
}

function ReviewDetail({ review, reload }: { review: Review; reload: () => Promise<unknown> }) {
  const [reason, setReason] = useState("");
  const [selectionInput, setSelectionInput] = useState<FormalSelection>({ relation: "", bundle: "" });
  const [selection, setSelection] = useState<FormalSelection>();
  const key = useCommandKey();
  const client = useQueryClient();
  const path = reviewsPath + "/" + review.reviewId;
  const showFormal = review.status === EXPLORATION_RELEASED;
  const formal = useRead<FormalStatus>(path + "/formal-review" + (selection ? "?" + new URLSearchParams(selection) : ""), showFormal);
  const formalStatus = formal.isError ? undefined : formal.data;
  const action = useMutation({
    mutationFn: (choice: ReviewAction) => {
      const operation = reviewActions[choice];
      const payload = { reason: reason.trim(), ...(operation.path === "decision" ? { action: choice } : {}),
        ...(choice.startsWith("FORMAL_") ? selection : {}) };
      return write<Receipt>(`${path}/${operation.path}`, "POST", payload, key(JSON.stringify([choice, payload])));
    },
    onSuccess: async (_receipt, choice) => {
      setReason("");
      await reload();
      await client.invalidateQueries({ queryKey: [...queryRoot, reviewsPath] });
      if (choice === "FORMAL_RELEASE") setSelection(undefined);
      if (choice.startsWith("FORMAL_")) await client.invalidateQueries({ queryKey: [...queryRoot, path + "/formal-review"] });
      if (choice === "FORMAL_SUBMIT" || choice === "FORMAL_APPROVE") await formal.refetch();
    },
  });
  const actions: ReviewAction[] = [];
  if (review.mayApprove) actions.push("APPROVE");
  if (review.mayRelease) actions.push("RELEASE");
  if (review.mayReject) actions.push("REJECT");
  if (review.mayWithdraw) actions.push("WITHDRAW");
  if (formalStatus?.maySubmit) actions.unshift("FORMAL_SUBMIT");
  if (formalStatus?.mayApprove) actions.unshift("FORMAL_APPROVE");
  if (formalStatus?.mayRelease) actions.unshift("FORMAL_RELEASE");
  const disabled = !reason.trim() || action.isPending;
  const published = review.published;
  const formalError = action.error instanceof ApiProblem && action.error.status === HTTP.invalidContent
    && action.variables?.startsWith("FORMAL_");
  return <>
    <PageHeader title="审核与发行" eyebrow={`草稿修订 ${review.revision}`}
      actions={<Link to="/manage">返回知识管理</Link>} />
    <div className="context-band">
      <Tag>{REVIEW_STATUS[review.status]}</Tag>
      {review.reason && <span>{review.reason}</span>}
      {review.published && <span>R{review.published.sequence} · {review.published.knowledgeId}@{review.published.version}</span>}
    </div>
    <section className="workspace-panel">
      <DraftPreview content={review.content} images={review.images} imageApi={web} imagePath={path + "/images"} />
      {review.base && <p>起草基准 R{review.base.sequence} · {review.base.knowledgeId}@{review.base.version}</p>}
    </section>
    {showFormal && <section className="workspace-panel" aria-label="正式复核">
      <h2>正式复核</h2>
      {!formalStatus?.sequence && <details open={selection ? true : undefined}>
        <summary>关系与集合联合复核</summary>
        <form className="workspace-filters" onSubmit={(event) => {
          event.preventDefault();
          setSelection({ relation: selectionInput.relation.trim(), bundle: selectionInput.bundle.trim() });
        }}>
          <Input aria-label="精确关系引用" placeholder="关系标识@版本" required maxLength={202} value={selectionInput.relation}
            onChange={(event) => setSelectionInput({ ...selectionInput, relation: event.target.value })} />
          <Input aria-label="精确集合引用" placeholder="集合标识@版本" required maxLength={202} value={selectionInput.bundle}
            onChange={(event) => setSelectionInput({ ...selectionInput, bundle: event.target.value })} />
          <Button htmlType="submit" disabled={action.isPending || !selectionInput.relation.trim() || !selectionInput.bundle.trim()}>读取联合候选</Button>
          {selection && <Button disabled={action.isPending} onClick={() => setSelection(undefined)}>返回正式复核</Button>}
        </form>
      </details>}
      {formalStatus?.submitted && !selection && !formalStatus.sequence && <Button onClick={() => {
        setSelection(formalStatus.submitted);
        if (formalStatus.submitted) setSelectionInput(formalStatus.submitted);
      }}>打开已提交组合</Button>}
      {formal.isLoading && <LoadingState />}
      {formal.error && <Alert type="error" showIcon title="无法读取当前正式复核资格。"
        action={<Button onClick={() => formal.refetch()}>重试</Button>} />}
      {formalStatus && <>
        {formalStatus.sequence && published ? formalStatus.evidenceReady ? <Link
          to={`/knowledge/${published.knowledgeId}/${published.version}?release=${formalStatus.sequence}&purpose=FORMAL_REVIEW`}>
          查阅正式发行 R{formalStatus.sequence}</Link> : <p>正式发行 R{formalStatus.sequence} 的证据当前不可用。</p>
          : <p>{formalStatus.approved ? "独立复核已通过，待有权发布者确认。"
            : formalStatus.maySubmit ? "已核对精确候选，可以提交独立复核。"
            : formalStatus.evidenceReady ? "待独立审核者核对来源、适用范围及反例。" : "当前候选缺少符合条件的成员或证据。"}</p>}
        {formalStatus.composition && <div className="workspace-lines">
          <h3>{formalStatus.composition.title} · {formalStatus.composition.bundle}@{formalStatus.composition.bundleVersion}</h3>
          <p>{formalStatus.composition.relation}@{formalStatus.composition.relationVersion} · {formalStatus.composition.source} → {formalStatus.composition.target}</p>
          <p>{formalStatus.composition.reason}</p>
          {formalStatus.composition.conditions && <p>{formalStatus.composition.conditions}</p>}
          <ul>{formalStatus.composition.entries.map((entry) => <li key={entry.key}>{entry.label}
            {entry.member && ` · ${entry.member}`}{entry.conditions && ` · ${entry.conditions}`}{!entry.eligible && " · 成员不可用"}</li>)}</ul>
          <FormalSources evidence={formalStatus.composition.evidence} />
        </div>}
        <FormalSources evidence={formalStatus.evidence} />
      </>}
    </section>}
    {formalError ? <Alert type="error" showIcon title="当前证据、复核或发行资格已变化，请重新核对。"
      action={<Button onClick={() => formal.refetch()}>重新核对</Button>} />
      : <Problem failure={action.error} />}
    {action.error instanceof ApiProblem && action.error.status === HTTP.conflict &&
      <Button onClick={() => reload()}>重新核对审核状态</Button>}
    {action.data?.eventId && <Alert type="success" title={`权威服务已提交 R${action.data.sequence} 治理事件`}
      description={`事件回执 ${action.data.eventId}。搜索和图谱按各自投影进度更新。`} />}
    {actions.length > 0 && <section className="workspace-panel workspace-fieldset">
      <label>操作原因<Input.TextArea aria-label="操作原因" value={reason} rows={2} minLength={1} maxLength={1000}
        disabled={action.isPending} onChange={(event) => setReason(event.target.value)} /></label>
      <Space wrap>{actions.map((choice) => choice === "WITHDRAW" || choice === "RELEASE" || choice === "FORMAL_RELEASE" ?
        <Popconfirm key={choice} title={choice === "WITHDRAW" ? "确认撤回该精确版本的发行和引用？"
          : choice === "FORMAL_RELEASE" ? selection ? "确认联合发行卡片、关系与集合？" : "确认将此精确版本纳入正式发行？"
            : "确认将该审核快照纳入探索发行？"}
          okText={choice === "WITHDRAW" ? "确认撤回" : "确认发行"} cancelText="取消"
          onConfirm={() => action.mutateAsync(choice).catch(() => undefined)} disabled={disabled}>
          <Button type={choice === "WITHDRAW" ? "default" : "primary"} danger={choice === "WITHDRAW"}
            disabled={disabled}>{reviewActions[choice].label}</Button>
        </Popconfirm> :
        <Button key={choice} type={choice === "REJECT" ? "default" : "primary"} disabled={disabled}
          loading={action.isPending && action.variables === choice} onClick={() => action.mutate(choice)}>
          {reviewActions[choice].label}
        </Button>)}</Space>
    </section>}
  </>;
}

function ReviewPage() {
  const { reviewId = "" } = useParams();
  const review = useRead<Review>(reviewsPath + "/" + encodeURIComponent(reviewId));
  return <Load state={review}>{(record) => <ReviewDetail key={record.reviewId}
    review={record} reload={review.refetch} />}</Load>;
}

export default function V2Governance() {
  const session = useRead<Session>("/session");
  const logout = useMutation({ mutationFn: () => write<void>("/logout", "POST"),
    onSuccess: () => window.location.replace("/manage") });
  return <main className="content-frame workspace-stack">
    {session.isPending ? <LoadingState message="正在连接 V2 网关…" /> : session.isError ?
      <><PageHeader title="V2 知识管理" />
        <Feedback error={session.error.status !== HTTP.unauthorized} message={session.error.message}>
          {session.error.status === HTTP.unauthorized ? <Button type="primary" href={signIn} onClick={rememberGovernanceEntry}>登录 V2</Button> :
            <Button onClick={() => session.refetch()}>重新连接</Button>}
        </Feedback></> :
      <>
        <nav aria-label="V2 会话"><Button onClick={() => logout.mutate()} loading={logout.isPending}>退出 V2 会话</Button></nav>
        <Problem failure={logout.error} />
        <Routes>
          <Route path="/manage" element={<Index />} />
          <Route path="/manage/imports" element={<ImportWorkspace v2 />} />
          <Route path="/manage/tasks" element={<V2ContentTasks request={request} write={write} />} />
          <Route path="/workbench" element={<V2ContentTasks request={request} write={write} />} />
          <Route path="/manage/:id" element={<DraftPage />} />
          <Route path="/manage/review/:reviewId" element={<ReviewPage />} />
          <Route path="*" element={<Feedback error message="此 V2 知识管理入口不存在。"><Link to="/manage">返回知识管理</Link></Feedback>} />
        </Routes>
      </>}
  </main>;
}
