import { useRef, useState } from "react";
import { Alert, Button, Checkbox, Form, Input, Select, Space } from "antd";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { mutateApi, refLink, useRead } from "./api";
import { Feedback, Load, PageHeader } from "./components/presentation";
import type { Home, MapResult, Ref } from "./contracts";
import type { Model } from "./assistant-workspace";
import { TYPE } from "./explore";

type Target = { type: string; topic: string; domain: string };
interface Task { id: number; title: string; kind: string; status: string; note?: string; draftId?: string; batch?: string; target?: Target;
  delivery?: { release: number; module: string; ref: Ref } }
interface BatchInput { topic: string; domain: string; note?: string; items: { title: string; type: string }[] }
const MAX_BATCH_SIZE = 8;
const typeOptions = Object.entries(TYPE).map(([value, label]) => ({ value, label }));
const tasksPath = "/manage/content-tasks";

export function ContentTaskWorkspace() {
  const [params, setParams] = useSearchParams();
  const batch = params.get("batch");
  const session = params.get("session");
  const turn = params.get("turn");
  const finding = params.get("finding");
  const taskTitle = params.get("title")?.slice(0, 240) ?? "";
  const taskNote = params.get("note")?.slice(0, 2000) ?? "";
  const taskKind = !session && params.get("kind") === "QUALITY" ? "QUALITY" : "GAP";
  const history = useRead<Task[]>(tasksPath);
  const home = useRead<Home>("/home");
  const model = useRead<Model>("/assistant/model");
  const client = useQueryClient();
  const [chosen, setChosen] = useState<number>();
  const create = useMutation({
    mutationFn: (values: { title: string; kind: string; note?: string }) => mutateApi<Task>(tasksPath, "POST", {
      ...values, ...(session && turn && finding != null ? { session, turn, finding: Number(finding) } : {}),
    }),
    onSuccess: (task) => {
      setChosen(task.id);
      void client.invalidateQueries({ queryKey: [tasksPath] });
    },
  });
  return <div className="workspace-stack">
    <PageHeader title="知识建设与质量任务" actions={<Link to="/manage">返回知识管理</Link>} />
    <section className="workspace-panel">
      <h2>登记任务</h2>
      {session && <p>本任务关联已保存的助手回答。生成草稿前会重新检查回答引用的访问权限。</p>}
      <Form key={taskTitle + taskNote + taskKind} layout="vertical"
        initialValues={{ kind: taskKind, title: taskTitle, note: taskNote }} onFinish={(values) => create.mutate(values)}>
        <Form.Item name="title" label="任务标题" rules={[{ required: true, whitespace: true }]}><Input maxLength={240} /></Form.Item>
        <Form.Item name="kind" label="任务类型" rules={[{ required: true }]}><Select disabled={!!session}
          options={[{ value: "GAP", label: "补齐知识缺口" }, { value: "QUALITY", label: "质量整改" }]} /></Form.Item>
        <Form.Item name="note" label="建设说明"><Input.TextArea rows={3} maxLength={2000} /></Form.Item>
        <Button htmlType="submit" type="primary" loading={create.isPending}>创建任务</Button>
      </Form>
      {create.error && <Alert type="error" showIcon title={create.error.message} />}
    </section>
    {!session && <Load state={home}>{(catalog) => <Load state={model}>{(configuration) =>
      batch ? <BatchProgress key={batch} batch={batch} model={configuration} onClose={() => setParams({})} /> :
        <BatchForm catalog={catalog} onCreated={(id) => setParams({ batch: id })} />
    }</Load>}</Load>}
    <section className="workspace-panel">
      <h2>我的任务</h2>
      <Load state={history}>{(items) => items.length ? <ul className="workspace-list">{items.map((task) => <li key={task.id}>
        <div><strong>{task.title}</strong><p>{task.kind === "QUALITY" ? "质量整改" : "待建设知识"} · {task.delivery ? "已登记探索发行交付" : task.draftId ? "已生成工作草稿" : "待处理"}</p>
          {task.note && <p>{task.note}</p>}</div>
        <Space wrap>
          {task.batch && params.get("batch") !== task.batch && <Link to={"/manage/tasks?batch=" + encodeURIComponent(task.batch)}>查看所属批次</Link>}
          {task.delivery && <Link to={refLink(task.delivery.ref, task.delivery.release)}>查看 R{task.delivery.release} 交付</Link>}
          {task.draftId ? <Link to={`/manage/${task.draftId}`}>打开工作草稿</Link> : !task.delivery &&
            <Button aria-pressed={chosen === task.id} onClick={() => setChosen(task.id)}>生成候选草稿</Button>}
        </Space>
      </li>)}</ul> : <Feedback message="当前还没有建设任务。" />}</Load>
      {chosen != null && <Load state={home}>{(catalog) => <Load state={model}>{(configuration) =>
        <GenerateTask key={chosen} id={chosen} target={history.data?.find((task) => task.id === chosen)?.target} catalog={catalog} model={configuration} onDone={() => {
          setChosen(undefined);
          void client.invalidateQueries({ queryKey: [tasksPath] });
          void client.invalidateQueries({ queryKey: ["/manage/drafts"] });
        }} />}</Load>}</Load>}
    </section>
  </div>;
}

type DraftInput = Target & { material?: string; allowExternal?: boolean };

function GenerateTask({ id, target, catalog, model, onDone }: { id: number; target?: Target; catalog: Home; model: Model; onDone: () => void }) {
  const [form] = Form.useForm<DraftInput>();
  const consent = Form.useWatch("allowExternal", form);
  const ready = model.availability === "CONFIGURED";
  const topic = Form.useWatch("topic", form);
  const generate = useMutation({
    mutationFn: (data: DraftInput) =>
      mutateApi<Task>(`${tasksPath}/${id}/generate`, "POST", data),
    onSuccess: onDone,
  });
  return <div className="preview-section">
    <h3>选择草稿结构</h3>
    <p>可粘贴已获授权的业务资料。模型结果会存为待编辑草稿，由审核流程决定是否发行。</p>
    <Form form={form} layout="vertical" initialValues={target} onFinish={(values) => generate.mutate(values)}>
      <div className="workspace-columns">
        <Form.Item name="type" label="知识类型" rules={[{ required: true }]}><Select aria-label="知识类型" showSearch optionFilterProp="label" disabled={!!target}
          options={typeOptions} /></Form.Item>
        <Form.Item name="topic" label="专题" rules={[{ required: true }]}><Select aria-label="专题" showSearch optionFilterProp="label" disabled={!!target}
          options={catalog.topics.map(({ key, title }) => ({ value: key, label: title }))}
          onChange={() => form.setFieldValue("domain", undefined)} /></Form.Item>
        <Form.Item name="domain" label="所属领域" rules={[{ required: true }]}><Select aria-label="所属领域" showSearch optionFilterProp="label" disabled={!topic || !!target}
          options={catalog.domains.filter(({ topicKeys }) => topicKeys.includes(topic))
            .map(({ code, title }) => ({ value: code, label: title }))} /></Form.Item>
      </div>
      <Form.Item name="material" label="已获授权的业务资料"><Input.TextArea maxLength={5000} rows={4} /></Form.Item>
      {ready && model.external && <Form.Item name="allowExternal" valuePropName="checked">
        <Checkbox>本次允许向外部模型发送任务标题、说明和已授权材料</Checkbox>
      </Form.Item>}
      <Space wrap><Button htmlType="submit" type="primary" disabled={!ready || (model.external && !consent)}
        loading={generate.isPending}>生成工作草稿</Button>
        {generate.isPending && <span role="status">模型正在起草</span>}</Space>
    </Form>
    {!ready && <Alert type="info" title="生成草稿需要在服务端启用模型。当前仍可登记建设任务。" />}
    {generate.error && <Alert type="error" showIcon title={generate.error.message} />}
  </div>;
}


function BatchForm({ catalog, onCreated }: { catalog: Home; onCreated: (id: string) => void }) {
  const [form] = Form.useForm<BatchInput>();
  const topic = Form.useWatch("topic", form);
  const domain = Form.useWatch("domain", form);
  const client = useQueryClient();
  const request = useRef<{ id: string; payload: string } | undefined>(undefined);
  const create = useMutation({
    mutationFn: (values: BatchInput) => {
      const payload = JSON.stringify(values);
      if (request.current?.payload !== payload) request.current = { id: crypto.randomUUID(), payload };
      return mutateApi<Task[]>(tasksPath + "/batches", "POST", { ...values, kind: "GAP" }, { "Idempotency-Key": request.current.id });
    },
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: [tasksPath] });
      if (request.current) onCreated(request.current.id);
    },
  });
  const selectGap = (suggestions: BatchInput["items"], gapDomain?: string) => {
    if (!domain && gapDomain) form.setFieldValue("domain", gapDomain);
    const items = [...(form.getFieldValue("items") ?? [])];
    for (const suggestion of suggestions) {
      if (items.some((item) => item?.title === suggestion.title)) continue;
      const blank = items.findIndex((item) => !item?.title);
      if (blank >= 0) items[blank] = suggestion;
      else if (items.length < MAX_BATCH_SIZE) items.push(suggestion);
    }
    form.setFieldValue("items", items);
  };
  return <section className="workspace-panel">
    <h2>按发行缺口批量建设</h2>
    <Form form={form} layout="vertical" initialValues={{ items: [{}, {}] }} onFinish={(values) => create.mutate(values)}>
      <div className="workspace-columns">
        <Form.Item name="topic" label="批次专题" rules={[{ required: true }]}>
          <Select options={catalog.topics.map(({ key, title }) => ({ value: key, label: title }))} showSearch optionFilterProp="label"
            onChange={() => form.setFieldValue("domain", undefined)} />
        </Form.Item>
        <Form.Item name="domain" label="批次所属领域" rules={[{ required: true }]}>
          <Select options={catalog.domains.filter(({ topicKeys }) => topicKeys.includes(topic))
            .map(({ code, title }) => ({ value: code, label: title }))} disabled={!topic} />
        </Form.Item>
      </div>
      {topic && catalog.release && <GapInventory key={topic} topic={topic} domain={domain}
        release={catalog.release.sequence} select={selectGap} />}
      <Form.Item name="note" label="本批研究范围与共用说明"><Input.TextArea maxLength={2000} rows={3} /></Form.Item>
      <Form.List name="items">{(fields, { add, remove }) => <>
        {fields.map(({ key, name }) => <div className="workspace-columns" key={key}>
          <Form.Item name={[name, "title"]} label={"知识标题 " + (name + 1)} rules={[{ required: true, whitespace: true }]}>
            <Input maxLength={240} />
          </Form.Item>
          <Form.Item name={[name, "type"]} label={"知识类型 " + (name + 1)} rules={[{ required: true }]}>
            <Select options={typeOptions} showSearch optionFilterProp="label" />
          </Form.Item>
          {fields.length > 2 && <Button onClick={() => remove(name)}>移除此项</Button>}
        </div>)}
        <Space wrap>
          <Button onClick={() => add({})} disabled={fields.length >= MAX_BATCH_SIZE}>增加知识条目</Button>
          <Button type="primary" htmlType="submit" loading={create.isPending}>登记批次</Button>
        </Space>
      </>}</Form.List>
    </Form>
    {create.error && <Alert type="error" showIcon title={create.error.message} />}
  </section>;
}

function GapInventory({ topic, domain, release, select }: {
  topic: string; domain?: string; release: number; select: (suggestions: BatchInput["items"], domain?: string) => void;
}) {
  const [cursor, setCursor] = useState<string>();
  const query = new URLSearchParams({ release: String(release), limit: "50" });
  if (cursor) query.set("cursor", cursor);
  const map = useRead<MapResult>("/maps/" + encodeURIComponent(topic) + "?" + query);
  return <details className="preview-section">
    <summary>发行 {release} 的目录缺口</summary>
    <Load state={map}>{({ nodes, nextCursor, moduleGroups }) => {
      const planned = nodes.filter((node) => node.nodeKind === "PLANNED" && (!domain || node.domain === domain));
      const modules = moduleGroups.flatMap(({ modules }) => modules).filter((module) => module.count > 0
        && (!domain || module.domain === domain));
      return <>
        {planned.length ? <ul className="workspace-list">{planned.map((node) => <li key={node.key}>
          <div><strong>{node.label}</strong>{node.definition && <p>{node.definition}</p>}</div>
          <Button onClick={() => select([{ title: node.label, type: "CAPABILITY" }], node.domain)}>加入拟建条目</Button>
        </li>)}</ul> : <Feedback message="本页没有匹配的待建节点。" />}
        <Space wrap>
          {cursor && <Button onClick={() => setCursor(undefined)}>回到首页</Button>}
          {nextCursor && <Button onClick={() => setCursor(nextCursor)}>查看下一页</Button>}
        </Space>
        <details><summary>模块类型覆盖</summary>
          <ul>{modules.map((module) => {
            const missing = ["SCENARIO", "FUNCTION", "RULE", "FLOW", "UX_PATTERN", "METRIC", "CASE", "CHECK"]
              .filter((type) => !module.counts?.[type]);
            return missing.length > 0 && <li key={module.key}>
              <p>{module.title} · 无直接引用 {missing.map((type) => TYPE[type]).join("、")}</p>
              <Button onClick={() => select(missing.map((type) => ({ title: module.title + " · " + TYPE[type], type })), module.domain)}>
                加入{module.title}缺项
              </Button>
            </li>;
          })}</ul>
          <p>直接引用缺项可结合跨系统复用和实际适用范围复核。</p>
        </details>
      </>;
    }}</Load>
  </details>;
}

function BatchProgress({ batch, model, onClose }: { batch: string; model: Model; onClose: () => void }) {
  const path = tasksPath + "/batches/" + encodeURIComponent(batch);
  const history = useRead<Task[]>(path);
  const client = useQueryClient();
  const [material, setMaterial] = useState("");
  const [consent, setConsent] = useState(false);
  const [activity, setActivity] = useState<Record<number, string>>({});
  const generate = useMutation({
    mutationFn: async (tasks: Task[]) => {
      setActivity({});
      for (const task of tasks) {
        if (task.draftId || task.delivery || !task.target) continue;
        setActivity((current) => ({ ...current, [task.id]: "正在起草" }));
        try {
          const saved = await mutateApi<Task>(`${tasksPath}/${task.id}/generate`, "POST",
            { ...task.target, material, allowExternal: consent });
          client.setQueryData<Task[]>([path], (current) => current?.map((item) => item.id === saved.id ? saved : item));
          setActivity((current) => ({ ...current, [task.id]: "" }));
        } catch (error) {
          const message = error instanceof Error ? error.message : "起草失败，请重试";
          setActivity((current) => ({ ...current, [task.id]: message }));
        }
      }
    },
    onSettled: () => {
      void client.invalidateQueries({ queryKey: [path] });
      void client.invalidateQueries({ queryKey: [tasksPath] });
      void client.invalidateQueries({ queryKey: ["/manage/drafts"] });
    },
  });
  const ready = model.availability === "CONFIGURED";
  return <section className="workspace-panel" aria-label="批次进度">
    <h2>候选草稿批次</h2>
    <Button onClick={onClose} disabled={generate.isPending}>返回登记</Button>
    <Load state={history}>{(tasks) => <>
      <p role="status">已生成 {tasks.filter((task) => task.draftId).length} / {tasks.length}
        {tasks.some((task) => task.delivery) && ` · 已登记探索发行交付 ${tasks.filter((task) => task.delivery).length} 项`}</p>
      <ul className="workspace-list">{tasks.map((task) => <li key={task.id}>
        <div><strong>{task.title}</strong>
          <p>{task.target && TYPE[task.target.type]} · {task.delivery ? "已登记探索发行交付" : task.draftId ? "待人工编辑" : activity[task.id] || "待生成"}</p></div>
        {task.delivery && <Link to={refLink(task.delivery.ref, task.delivery.release)}>查看 R{task.delivery.release} 交付</Link>}
        {task.draftId && <Link to={`/manage/${task.draftId}`}>打开工作草稿</Link>}
      </li>)}</ul>
      {tasks.some((task) => !task.draftId && !task.delivery) && <Space orientation="vertical">
        <label htmlFor="batch-material">本次获准外发的共用研究资料</label>
        <Input.TextArea id="batch-material" rows={3} maxLength={5000} value={material} disabled={generate.isPending}
          onChange={(event) => setMaterial(event.target.value)} />
        {ready && model.external && <Checkbox checked={consent} disabled={generate.isPending}
          onChange={(event) => setConsent(event.target.checked)}>本次允许向外部模型发送待生成条目的标题、说明和上述资料</Checkbox>}
        <Button type="primary" loading={generate.isPending} disabled={!ready || model.external && !consent}
          onClick={() => generate.mutate(tasks)}>生成剩余草稿</Button>
        {!ready && <Feedback message="模型尚不可用。批次已保存，可稍后生成。" />}
      </Space>}
    </>}</Load>
  </section>;
}
