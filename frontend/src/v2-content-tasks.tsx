import { useRef, useState } from "react";
import { Alert, Button, Checkbox, Form, Input, InputNumber, Select, Space, Tag } from "antd";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { ApiProblem, refLink } from "./api";
import { Breadcrumb, Feedback, Icon, Load, PageHeader, TableScroll } from "./components/presentation";
import type { Content, DraftTopic } from "./draft-fields";
import { TYPE } from "./explore";
import { useWorkspacePage, WorkspaceHeading, WorkspaceMeta } from "./v2-workspace-ui";

const root = "/governance/content-tasks";
const draftsPath = "/governance/drafts";
const catalogPath = "/governance/draft-catalog";
const taskCatalogPath = root + "/catalog";
const referenceWorkspace = "reference";
const maxExact = 4_294_967_295;
const maxBatch = 8;
const maxMaterial = 5000;
const queryKey = (path: string, workspace?: string) => ["v2-governance", workspace, path];
const kinds = { GAP: "补齐知识缺口", QUALITY: "质量整改" };
const pendingAcceptance = "PENDING_ACCEPTANCE";
const statuses: Record<string, string> = {
  OPEN: "待处理", RUNNING: "处理中", DONE: "已验收", CANCELLED: "已取消", FAILED: "处理失败", [pendingAcceptance]: "待验收",
};
const taskBadge: Record<string, string> = { RUNNING: "processing", DONE: "success", FAILED: "error", [pendingAcceptance]: "warning" };
const actions: Record<string, string> = {
  PRODUCTION_TASK_CREATE: "登记任务", PRODUCTION_TASK_EDIT: "修改任务", PRODUCTION_TASK_START: "开始处理",
  PRODUCTION_TASK_ATTACH: "关联工作草稿", PRODUCTION_TASK_COMPLETE: "登记验收",
  PRODUCTION_TASK_GENERATE: "生成待核草稿",
};
const taskMessages: Record<string, string> = {
  PRODUCTION_TASK_INVALID: "请检查任务及所填字段。",
  PRODUCTION_TASK_CLASSIFICATION: "草稿或知识分类与任务要求不符。",
  PRODUCTION_TASK_FORBIDDEN: "当前账号没有处理此任务的权限。",
  PRODUCTION_TASK_MISSING: "任务或该发行模块中的精确知识当前不可用。",
  PRODUCTION_TASK_CONFLICT: "任务、命令或草稿修订已变化，请核对现有记录。",
  PRODUCTION_TASK_MATERIAL_PERMISSION: "请确认本次提交的标题与材料获准发送给 DeepSeek。",
  PRODUCTION_TASK_MATERIAL_SIZE: "本次材料过长，请精简后重试。",
  PRODUCTION_TASK_MODEL_DISABLED: "当前环境未启用 DeepSeek 起草。",
  PRODUCTION_TASK_MODEL_CAPACITY: "模型正在处理另一份草稿，请稍后重试。",
  PRODUCTION_TASK_MODEL_UNAVAILABLE: "模型暂不可用，请重试原操作。",
  PRODUCTION_TASK_MODEL_OUTPUT: "模型没有返回完整草稿，请调整材料后重试。",
  PRODUCTION_TASK_SOURCE_MISSING: "本账号没有可采用的已保存缺口或证据不足回合。",
  PRODUCTION_TASK_SOURCE_CHANGED: "原回合或来源权限已改变，请重新核对。",
  PRODUCTION_TASK_SOURCE_UNAVAILABLE: "助手来源暂不可用，请重试。",
  PRODUCTION_TASK_UNAVAILABLE: "任务或权威服务暂时不可用，请重试原操作。",
};
const typeOptions = Object.entries(TYPE).map(([value, label]) => ({ value, label }));

type Kind = keyof typeof kinds;
interface SourcePointer { session: string; turn: string; finding: number }
interface SourcePreview { kind: "GAP" | "NO_MATCH" | "INSUFFICIENT_EVIDENCE"; format: string; sequence: number; text: string }
interface Input { title: string; kind: Kind; note?: string; source?: SourcePointer }
interface Target { type: string; topic: string; domain: string }
interface BatchInput { topic: string; domain: string; note?: string; items: { title: string; type: string }[] }
interface TaskCatalog { workspace: string; allDomains: boolean; topics: DraftTopic[] }
interface Task {
  id: number; title: string; kind: Kind; status: string; revision: number; note?: string; batch?: string;
  target?: Target; draftId?: string; draftRevision?: number; deliveryRecorded: boolean;
}
interface Detail {
  task: Task;
  delivery?: { release: number; module: string; ref: { id: string; version: number } };
  history: { id: number; action: string; revision: number; status: string; occurredAt: string }[];
  generation?: { provider: string; model: string; digest: string; claimKind: string; evidenceLevel: string; draftId: string };
  localDraftEnabled: boolean;
  assistantSource?: SourcePointer;
}
interface Draft { id: string; revision: number; content: Content }
interface Acceptance { release: number; module: string; card: string; version: number }
type GenerationInput = Target & { material: string; materialAllowed: boolean; externalMaterialAllowed: boolean };
type Method = "POST" | "PUT";
interface Transport {
  workspace?: string;
  request: <T>(path: string, init?: RequestInit) => Promise<T>;
  write: <T>(path: string, method: Method, payload: object, key: string) => Promise<T>;
}

function currentStatus(task: Task) {
  return task.status === "DONE" && !task.deliveryRecorded ? pendingAcceptance : task.status;
}

function TaskBadge({ task }: { task: Task }) {
  const status = currentStatus(task);
  return <Tag color={taskBadge[status]}>{statuses[status] ?? "状态待确认"}</Tag>;
}

function sourcePath(source?: SourcePointer) {
  const route = root + "/assistant-source";
  return source ? route + "?" + new URLSearchParams({
    session: source.session, turn: source.turn, finding: String(source.finding),
  }) : route;
}

function SourceDescription({ source }: { source: SourcePreview }) {
  return <div className="context-band"><strong>R{source.sequence} · {source.kind === "GAP" ? "已记录的知识缺口" : "回合待查证问题"}</strong>
    <p>{source.text}</p></div>;
}

function useRead<T>(transport: Transport, path: string, enabled = true) {
  return useQuery<T, ApiProblem>({
    queryKey: queryKey(path, transport.workspace), queryFn: ({ signal }) => transport.request(path, { signal }),
    enabled, retry: false, gcTime: 0, refetchOnWindowFocus: false,
  });
}

function useTaskCommand(transport: Transport) {
  const last = useRef<{ signature: string; key: string }>(null);
  return <T,>(path: string, method: Method, payload: object) => {
    const signature = method + path + JSON.stringify(payload);
    if (last.current?.signature !== signature) last.current = { signature, key: crypto.randomUUID() };
    return transport.write<T>(path, method, payload, last.current.key);
  };
}

function Failure({ error, retry }: { error: Error | null; retry?: () => void }) {
  if (!error) return null;
  const message = error instanceof ApiProblem ? taskMessages[error.code] || error.message : error.message;
  return <Alert type="error" showIcon title={message}
    action={retry && <Button onClick={retry}>重新读取任务</Button>} />;
}

export function V2ContentTasks(transport: Transport) {
  const [params] = useSearchParams();
  const workspace = params.get("workspace") || referenceWorkspace;
  const scoped = (path: string) => path === root || path.startsWith(root + "/") || path === draftsPath
    ? path + (path.includes("?") ? "&" : "?") + new URLSearchParams({ workspace }) : path;
  return <WorkspaceTasks key={workspace} workspace={workspace}
    request={(path, init) => transport.request(scoped(path), init)}
    write={(path, method, payload, key) => transport.write(scoped(path), method, payload, key)} />;
}

function WorkspaceTasks(transport: Transport) {
  const workspace = transport.workspace || referenceWorkspace;
  const [params, setLocation] = useSearchParams();
  const setParams = (next: Record<string, string>) => setLocation(
    params.has("workspace") ? { ...next, workspace } : next);
  const catalog = useRead<TaskCatalog>(transport, taskCatalogPath);
  const domainRestricted = catalog.data?.allDomains === false;
  const task = params.get("task");
  const batch = params.get("batch");
  const createMode = params.get("create");
  const isBatchForm = createMode === "batch" || domainRestricted;
  const session = params.get("session");
  const turn = params.get("turn");
  const finding = params.get("finding");
  const linked = !isBatchForm && [session, turn, finding].some((value) => value !== null);
  const seeded = ["kind", "title", "note"].some((key) => params.has(key));
  const showRegistration = !task && !batch && (createMode === "single" || createMode === "batch" ||
    linked || seeded || (domainRestricted && params.get("view") !== "tasks"));
  const pointer = linked && session && turn && finding !== null && /^(?:0|[1-9][0-9]?)$/.test(finding)
    ? { session, turn, finding: Number(finding) } : undefined;
  const list = useRead<Task[]>(transport, root);
  const selected = useRead<Detail>(transport, root + "/" + encodeURIComponent(task || ""), !!task);
  const grouped = useRead<Task[]>(transport, root + "/batches/" + encodeURIComponent(batch || ""), !!batch);
  const source = useRead<SourcePreview>(transport, sourcePath(pointer), !!pointer);
  const api = useTaskCommand(transport);
  const client = useQueryClient();
  const initial: Input = { kind: !linked && params.get("kind") === "QUALITY" ? "QUALITY" : "GAP",
    title: params.get("title")?.slice(0, 240) || (linked ? "跟进已保存的助手回合" : ""), note: params.get("note")?.slice(0, 2000) || "" };
  const create = useMutation({
    mutationFn: (input: Input) => api<Detail>(root, "POST", pointer ? { ...input, kind: "GAP", source: pointer } : input),
    onSuccess: (detail) => {
      client.setQueryData(queryKey(root + "/" + detail.task.id, workspace), detail);
      void client.invalidateQueries({ queryKey: queryKey(root, workspace) });
      setParams({ task: String(detail.task.id) });
    },
  });

  function show(id: number) {
    setParams(batch ? { batch, task: String(id) } : { task: String(id) });
  }

  return <div className="workspace-stack v2-workspace">
    <Breadcrumb current="知识生产工作台" />
    <PageHeader title="知识生产工作台" description={workspace === referenceWorkspace ? "登记、处理和验收本人负责的知识建设任务。" : `当前空间 ${workspace}`}
      actions={list.isSuccess && catalog.isSuccess && !showRegistration && <Button type="primary"
        onClick={() => setParams({ create: domainRestricted ? "batch" : "single" })}>登记任务</Button>} />
    <nav className="workspace-actions" aria-label="知识生产入口">
      <Link className="button" to={"/manage?" + new URLSearchParams({ workspace })}>知识管理</Link>
      {workspace === referenceWorkspace && <Link className="button" to="/manage/imports">批量导入知识</Link>}
      <Link className="button" to="/account">授权空间</Link>
    </nav>
    {list.isError ? <Failure error={list.error} retry={() => void list.refetch()} /> : list.isPending ? <Load state={list}>{() => null}</Load> :
      <>
        {catalog.error && !showRegistration && <Failure error={catalog.error} retry={() => void catalog.refetch()} />}
        {showRegistration && <section className="workspace-panel">
          <WorkspaceHeading title={isBatchForm ? "批量登记建设任务" : "登记建设任务"} icon="list"
            actions={<Space wrap>
              {catalog.isSuccess && !domainRestricted && !linked && <>
                <Button type={isBatchForm ? "default" : "primary"} aria-pressed={!isBatchForm}
                  onClick={() => setParams({ create: "single" })}>单项登记</Button>
                <Button type={isBatchForm ? "primary" : "default"} aria-pressed={isBatchForm}
                  onClick={() => setParams({ create: "batch" })}>批量登记</Button>
              </>}
              <Button type="text" onClick={() => setParams({ view: "tasks" })}>返回我的任务</Button>
            </Space>} />
          {linked && <section className="preview-section">
            <h2>核对已保存助手来源</h2>
            {pointer ? <>
              {source.isPending && <p role="status">正在重新核对原回合…</p>}
              {source.data && !source.error && <SourceDescription source={source.data} />}
              <Failure error={source.error} retry={() => void source.refetch()} />
            </> : <Feedback error message="原会话的任务入口无效，请从已保存的回答进入。" />}
          </section>}
          <Load state={catalog}>{(classification) => isBatchForm ?
            <BatchForm {...transport} topics={classification.topics} onCreated={(id) => setParams({ batch: id })} /> :
            <Form name="create-content-task" key={initial.title + initial.note + initial.kind} layout="vertical" initialValues={initial}
              onFinish={(values: Input) => create.mutate(values)}>
              <div className="workspace-columns">
                <Form.Item name="title" label="任务标题" rules={[{ required: true, whitespace: true }]}><Input maxLength={240} /></Form.Item>
                <Form.Item name="kind" label="任务类型" rules={[{ required: true }]}><Select disabled={linked}
                  options={Object.entries(kinds).map(([value, label]) => ({ value, label }))} /></Form.Item>
              </div>
              <Form.Item name="note" label="建设说明"><Input.TextArea rows={3} maxLength={2000} /></Form.Item>
              <Button type="primary" htmlType="submit" loading={create.isPending}
                disabled={linked && (!source.data || source.isFetching || !!source.error)}>创建任务</Button>
            </Form>}</Load>
          <Failure error={create.error} />
        </section>}
        {batch && <section className="workspace-panel">
          <WorkspaceHeading title="批次任务" icon="box"
            actions={<Button onClick={() => setParams({ view: "tasks" })}>返回我的任务</Button>} />
          <Load state={grouped}>{(items) => <TaskRows items={items} show={show} active={task} />}</Load>
        </section>}
        {task && <section className="workspace-panel">
          <WorkspaceHeading title="任务详情和验收" icon="book"
            actions={<Button onClick={() => setParams(batch ? { batch } : { view: "tasks" })}>{batch ? "收起任务详情" : "返回我的任务"}</Button>} />
          <Load state={selected}>{(detail) => <TaskPane key={detail.task.id + "@" + detail.task.revision}
            {...transport} detail={detail} referenceDrafts={workspace === referenceWorkspace && catalog.data?.allDomains === true}
            refresh={() => void selected.refetch()} />}</Load>
        </section>}
        <section className="workspace-panel" hidden={Boolean(task || batch)}>
          <WorkspaceHeading title="我的任务" icon="list" />
          <TaskRows items={list.data} show={show} openBatch={(key) => setParams({ batch: key })} />
        </section>
      </>}
  </div>;
}

function TaskRows({ items, show, openBatch, active }: {
  items: Task[]; show: (id: number) => void; openBatch?: (key: string) => void; active?: string | null;
}) {
  const [query, setQuery] = useState("");
  const [status, setStatus] = useState<string>();
  const filtered = items.filter((item) => (!status || currentStatus(item) === status)
    && item.title.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()));
  const { visible, pager, resetPage } = useWorkspacePage(filtered);
  if (!items.length) return <Feedback message="当前还没有知识建设任务。" />;
  return <>
    <div className="workspace-filterbar">
      <Input aria-label="搜索建设任务" placeholder="按任务标题查找" allowClear prefix={<Icon name="search" size={16} />}
        value={query} onChange={(event) => { setQuery(event.target.value); resetPage(); }} />
      <Select aria-label="建设任务状态" placeholder="全部状态" allowClear value={status}
        options={[...new Set(items.map(currentStatus))].map((value) => ({ label: statuses[value] ?? "状态待确认", value }))}
        onChange={(value) => { setStatus(value); resetPage(); }} />
      <span className="workspace-filter-count" role="status">匹配 {filtered.length} 项</span>
    </div>
    {visible.length ? <TableScroll label="建设任务">
    <table className="workspace-table workspace-task-table">
      <thead><tr><th scope="col">任务</th><th scope="col" className="workspace-column-meta">状态</th>
        <th scope="col" className="workspace-column-actions">操作</th></tr></thead>
      <tbody>{visible.map((task) => <tr key={task.id}>
        <td><strong>{task.title}</strong><p>{kinds[task.kind]}</p></td>
        <td><TaskBadge task={task} />{task.draftId && <p>已关联草稿</p>}</td>
        <td><Space wrap><Button type="link" aria-pressed={active === String(task.id)} onClick={() => show(task.id)}>查看任务</Button>
          {task.batch && openBatch && <Button type="link" onClick={() => openBatch(task.batch!)}>查看所属批次</Button>}</Space></td>
      </tr>)}</tbody>
    </table>
    </TableScroll> : <Feedback message="没有符合当前条件的建设任务。" />}
    {pager}
  </>;
}

function BatchForm({ onCreated, topics, ...transport }: Transport & { topics: DraftTopic[]; onCreated: (id: string) => void }) {
  const [form] = Form.useForm<BatchInput>();
  const topic = Form.useWatch("topic", form);
  const client = useQueryClient();
  const command = useTaskCommand(transport);
  const mutation = useMutation({
    mutationFn: (values: BatchInput) => command<Task[]>(root + "/batches", "POST", { ...values, kind: "GAP" }),
    onSuccess: (items) => {
      if (items[0]?.batch) onCreated(items[0].batch);
      void client.invalidateQueries({ queryKey: queryKey(root, transport.workspace) });
    },
  });
  if (!topics.length) return <Feedback message="当前空间尚无可用于登记任务的领域。" />;
  return <Form name="create-content-task-batch" form={form} layout="vertical" initialValues={{ items: [{}, {}] }}
    onFinish={(values: BatchInput) => mutation.mutate(values)}>
    <div className="workspace-columns">
      <Form.Item name="topic" label="批次专题" rules={[{ required: true }]}>
        <Select options={topics.map(({ key, title }) => ({ value: key, label: title }))}
          onChange={() => form.setFieldValue("domain", undefined)} showSearch optionFilterProp="label" />
      </Form.Item>
      <Form.Item name="domain" label="批次领域" rules={[{ required: true }]}>
        <Select disabled={!topic} options={topics.find(({ key }) => key === topic)?.domains.map(({ code, title }) => ({
          value: code, label: title,
        }))} showSearch optionFilterProp="label" />
      </Form.Item>
    </div>
    <Form.Item name="note" label="批次共用说明"><Input.TextArea rows={2} maxLength={2000} /></Form.Item>
    <Form.List name="items">{(fields, { add, remove }) => <>
      {fields.map(({ key, name }) => <div className="workspace-columns" key={key}>
        <Form.Item name={[name, "title"]} label={`任务标题 ${name + 1}`} rules={[{ required: true, whitespace: true }]}>
          <Input maxLength={240} />
        </Form.Item>
        <Form.Item name={[name, "type"]} label={`知识类型 ${name + 1}`} rules={[{ required: true }]}>
          <Select options={typeOptions} showSearch optionFilterProp="label" />
        </Form.Item>
        {fields.length > 2 && <Button onClick={() => remove(name)}>移除该任务</Button>}
      </div>)}
      <Space wrap><Button onClick={() => add({})} disabled={fields.length >= maxBatch}>添加任务</Button>
        <Button type="primary" htmlType="submit" loading={mutation.isPending}>登记批次</Button></Space>
    </>}</Form.List>
    <Failure error={mutation.error} />
  </Form>;
}

function TaskPane({ detail, refresh, referenceDrafts, ...transport }: Transport & {
  detail: Detail;
  refresh: () => void;
  referenceDrafts: boolean;
}) {
  const { task } = detail;
  const path = root + "/" + task.id;
  const client = useQueryClient();
  const command = useTaskCommand(transport);
  const editable = task.status === "OPEN" || task.status === "RUNNING";
  const team = transport.workspace !== referenceWorkspace;
  const workspaceQuery = team ? "?" + new URLSearchParams({ workspace: transport.workspace ?? referenceWorkspace }) : "";
  const awaitingAcceptance = editable || task.status === "DONE" && !task.deliveryRecorded;
  const assistant = useRead<SourcePreview>(transport, sourcePath(detail.assistantSource), Boolean(detail.assistantSource));
  const drafts = useRead<{ items: Draft[] }>(transport, draftsPath, editable);
  const readyDrafts = drafts.data?.items.filter(({ content }) => !task.target ||
    task.target.type === content.type && task.target.topic === content.topic && task.target.domain === content.domain) || [];
  const mutation = useMutation({
    mutationFn: (input: { suffix: string; method?: Method; data?: object }) => command<Detail>(path + input.suffix, input.method || "POST",
      { ...input.data, revision: task.revision }),
    onSuccess: (saved) => {
      client.setQueryData(queryKey(path, transport.workspace), saved);
      void client.invalidateQueries({ queryKey: queryKey(root, transport.workspace) });
      if (task.batch) void client.invalidateQueries({ queryKey: queryKey(root + "/batches/" + task.batch, transport.workspace) });
    },
  });
  return <div className="workspace-stack">
    <div className="workspace-context-card">
      <h3>{task.title}</h3>
      <dl className="workspace-metadata">
        <WorkspaceMeta label="处理状态"><TaskBadge task={task} /></WorkspaceMeta>
        <WorkspaceMeta label="任务类型">{kinds[task.kind]}</WorkspaceMeta>
        <WorkspaceMeta label="当前修订">{task.revision}</WorkspaceMeta>
        {task.target && <WorkspaceMeta label="目标知识类型">{TYPE[task.target.type] ?? "其他知识"}</WorkspaceMeta>}
      </dl>
      {task.target && <p>目标专题和领域 · {task.target.topic} · {task.target.domain}</p>}
    </div>
    {detail.assistantSource && <section className="preview-section">
      <h3>助手来源</h3>
      {assistant.isPending && <p role="status">正在重新核对原回合…</p>}
      {assistant.data && !assistant.error && <SourceDescription source={assistant.data} />}
      <Failure error={assistant.error} retry={() => void assistant.refetch()} />
    </section>}
    {task.status === "OPEN" && <Space><Button type="primary" disabled={mutation.isPending}
      onClick={() => mutation.mutate({ suffix: "/start" })}>开始处理</Button></Space>}
    {editable ? <>
      <Form name="edit-content-task" layout="vertical" initialValues={{ title: task.title, note: task.note }}
        onFinish={(values: { title: string; note?: string }) => mutation.mutate({ suffix: "", method: "PUT", data: values })}>
        <Form.Item name="title" label="修改任务标题" rules={[{ required: true, whitespace: true }]}><Input maxLength={240} /></Form.Item>
        <Form.Item name="note" label="修改建设说明"><Input.TextArea rows={3} maxLength={2000} /></Form.Item>
        <Button htmlType="submit" disabled={mutation.isPending}>保存修改</Button>
      </Form>
      {(referenceDrafts || drafts.isSuccess) && <section className="preview-section">
        <h3>工作草稿</h3>
        <Space wrap><Link to={"/manage/new" + workspaceQuery} target="_blank" rel="noopener">新建工作草稿</Link>
          <Button disabled={drafts.isFetching} onClick={() => void drafts.refetch()}>刷新草稿</Button></Space>
        <Failure error={drafts.error} />
        {!drafts.isPending && !readyDrafts.length && <Feedback message="没有符合任务条件的本人工作草稿。" />}
        {!!readyDrafts.length && <Form name="attach-content-task-draft" layout="vertical" onFinish={({ draftId }: { draftId: string }) => {
          const selected = readyDrafts.find(({ id }) => id === draftId);
          if (selected) mutation.mutate({ suffix: "/draft", data: { draftId, draftRevision: selected.revision } });
        }}>
          <Form.Item name="draftId" label="选择工作草稿" rules={[{ required: true }]}><Select showSearch optionFilterProp="label"
            options={readyDrafts.map(({ id, revision, content }) => ({ value: id, label: `${content.title} · 修订 ${revision}` }))} /></Form.Item>
          <Button htmlType="submit" disabled={mutation.isPending}>关联草稿修订</Button>
        </Form>}
      </section>}
      {referenceDrafts && detail.localDraftEnabled && !task.draftId && <GenerationForm {...transport} target={task.target}
        pending={mutation.isPending && mutation.variables?.suffix === "/generate"}
        includesAssistant={Boolean(detail.assistantSource)}
        disabled={mutation.isPending || Boolean(detail.assistantSource && (!assistant.data || assistant.isFetching || assistant.error))}
        generate={(data) => mutation.mutate({ suffix: "/generate", data })} />}
    </> : task.note && <p className="workspace-longtext">{task.note}</p>}
    {awaitingAcceptance && <section className="preview-section">
        <h3>探索发行验收</h3>
        <p>{team ? "从本团队的审核与发行记录核对发行序号、模块及知识版本。"
          : "从已授权的业务地图和知识详情核对发行、模块及知识版本。"}</p>
        <Form name="complete-content-task" layout="vertical" onFinish={(data: Acceptance) => mutation.mutate({ suffix: "/complete", data })}>
          <div className="workspace-columns">
            <Form.Item name="release" label="探索发行序号" rules={[{ required: true }]}><InputNumber min={1} max={maxExact} precision={0} /></Form.Item>
            <Form.Item name="module" label="模块标识" rules={[{ required: true }]}><Input maxLength={191} /></Form.Item>
            <Form.Item name="card" label="知识标识" rules={[{ required: true }]}><Input maxLength={191} /></Form.Item>
            <Form.Item name="version" label="知识版本" rules={[{ required: true }]}><InputNumber min={1} max={maxExact} precision={0} /></Form.Item>
          </div>
          <Button type="primary" htmlType="submit" disabled={mutation.isPending}>核验并登记交付</Button>
        </Form>
      </section>}
    {task.draftId && <Link to={`/manage/${task.draftId}${workspaceQuery}`}>
      打开已关联工作草稿{task.draftRevision && ` · 关联修订 ${task.draftRevision}`}</Link>}
    {detail.generation && <div className="context-band"><Tag>{detail.generation.evidenceLevel} 待核</Tag>
      <span>{detail.generation.provider} · {detail.generation.model}</span>
      {detail.generation.draftId !== task.draftId &&
        <Link to={`/manage/${detail.generation.draftId}`}>查看生成稿</Link>}
    </div>}
    {detail.delivery ? team ? <p>
      团队交付 R{detail.delivery.release} · {detail.delivery.ref.id}@{detail.delivery.ref.version} · {detail.delivery.module}
    </p> : <Link to={refLink(detail.delivery.ref, detail.delivery.release)}>
      查看 R{detail.delivery.release} 交付 · {detail.delivery.ref.id}@{detail.delivery.ref.version}
    </Link> : task.deliveryRecorded && <Feedback message="交付记录已保存，精确知识当前不可用。" />}
    <Failure error={mutation.error} retry={refresh} />
    <section>
      <h3>操作历史</h3>
      {detail.history.length ? <TableScroll label="任务操作历史"><table className="workspace-table">
        <thead><tr><th scope="col">操作</th><th scope="col">修订</th><th scope="col">状态</th><th scope="col">时间</th></tr></thead>
        <tbody>{detail.history.map((entry) => <tr key={entry.id}><td>{actions[entry.action]}</td><td>{entry.revision}</td>
          <td>{statuses[entry.status]}</td><td><time dateTime={entry.occurredAt}>{new Date(entry.occurredAt).toLocaleString("zh-CN")}</time></td></tr>)}</tbody>
      </table></TableScroll> : <Feedback message="当前任务没有可读取的操作历史。" />}
    </section>
  </div>;
}

function GenerationForm({ target, pending, disabled, generate, includesAssistant, ...transport }: Transport & {
  target?: Target;
  pending: boolean;
  disabled: boolean;
  includesAssistant: boolean;
  generate: (data: GenerationInput) => void;
}) {
  const [form] = Form.useForm<GenerationInput>();
  const topic = Form.useWatch("topic", form);
  const catalog = useRead<DraftTopic[]>(transport, catalogPath, !target);
  const options = catalog.data || [];
  return <details className="preview-section">
    <summary>从获许可材料生成候选草稿</summary>
    <p>本次任务标题和手填材料会发送至 DeepSeek。{includesAssistant && "关联回合留在 BizAtlas 内供核对。"}生成稿标为 E0 待核。</p>
    {!target && <Failure error={catalog.error} />}
    <Form name="generate-content-task-draft" form={form} layout="vertical" initialValues={target}
      onFinish={(values: GenerationInput) => generate({ ...values, ...target, externalMaterialAllowed: values.materialAllowed })}>
      {!target && <div className="workspace-columns">
        <Form.Item name="type" label="起草知识类型" rules={[{ required: true }]}>
          <Select options={typeOptions} showSearch optionFilterProp="label" disabled={disabled} />
        </Form.Item>
        <Form.Item name="topic" label="起草专题" rules={[{ required: true }]}>
          <Select options={options.map(({ key, title }) => ({ value: key, label: title }))}
            onChange={() => form.setFieldValue("domain", undefined)} disabled={disabled} showSearch optionFilterProp="label" />
        </Form.Item>
        <Form.Item name="domain" label="起草领域" rules={[{ required: true }]}>
          <Select disabled={!topic || disabled} options={options.find(({ key }) => key === topic)?.domains.map(({ code, title }) => ({
            value: code, label: title,
          }))} showSearch optionFilterProp="label" />
        </Form.Item>
      </div>}
      <Form.Item name="material" label="本次获许可的材料" rules={[{ required: true, whitespace: true }]}><Input.TextArea rows={4}
        maxLength={maxMaterial} disabled={disabled} /></Form.Item>
      <Form.Item name="materialAllowed" valuePropName="checked" rules={[{
        validator: (_, allowed) => allowed ? Promise.resolve() : Promise.reject(new Error("请确认材料和任务标题已获外部处理许可。")),
      }]}>
        <Checkbox disabled={disabled}>我确认任务标题与本次手填材料获准提交给 DeepSeek</Checkbox>
      </Form.Item>
      <Space wrap><Button type="primary" htmlType="submit" loading={pending} disabled={disabled}>生成待核草稿</Button>
        {pending && <span role="status">DeepSeek 正在起草</span>}
      </Space>
    </Form>
  </details>;
}
