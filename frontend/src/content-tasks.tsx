import { useState } from "react";
import { Alert, Button, Checkbox, Form, Input, Select, Space } from "antd";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { mutateApi, useRead } from "./api";
import { Feedback, Load, PageHeader } from "./components/presentation";
import type { Home } from "./contracts";
import type { Model } from "./assistant-workspace";
import { TYPE } from "./explore";

interface Task { id: number; title: string; kind: string; status: string; note?: string; draftId?: string }
const tasksPath = "/manage/content-tasks";

export function ContentTaskWorkspace() {
  const [params] = useSearchParams();
  const session = params.get("session");
  const turn = params.get("turn");
  const finding = params.get("finding");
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
      <Form layout="vertical" initialValues={{ kind: "GAP" }} onFinish={(values) => create.mutate(values)}>
        <Form.Item name="title" label="任务标题" rules={[{ required: true, whitespace: true }]}><Input maxLength={240} /></Form.Item>
        <Form.Item name="kind" label="任务类型" rules={[{ required: true }]}><Select disabled={!!session}
          options={[{ value: "GAP", label: "补齐知识缺口" }, { value: "QUALITY", label: "质量整改" }]} /></Form.Item>
        <Form.Item name="note" label="建设说明"><Input.TextArea rows={3} maxLength={2000} /></Form.Item>
        <Button htmlType="submit" type="primary" loading={create.isPending}>创建任务</Button>
      </Form>
      {create.error && <Alert type="error" showIcon title={create.error.message} />}
    </section>
    <section className="workspace-panel">
      <h2>我的任务</h2>
      <Load state={history}>{(items) => items.length ? <ul className="workspace-list">{items.map((task) => <li key={task.id}>
        <div><strong>{task.title}</strong><p>{task.kind === "QUALITY" ? "质量整改" : "待建设知识"} · {task.draftId ? "已生成工作草稿" : "待处理"}</p>
          {task.note && <p>{task.note}</p>}</div>
        {task.draftId ? <Link to={`/manage/${task.draftId}`}>打开工作草稿</Link> :
          <Button aria-pressed={chosen === task.id} onClick={() => setChosen(task.id)}>生成候选草稿</Button>}
      </li>)}</ul> : <Feedback message="当前还没有建设任务。" />}</Load>
      {chosen != null && <Load state={home}>{(catalog) => <Load state={model}>{(configuration) =>
        <GenerateTask key={chosen} id={chosen} catalog={catalog} model={configuration} onDone={() => {
          setChosen(undefined);
          void client.invalidateQueries({ queryKey: [tasksPath] });
          void client.invalidateQueries({ queryKey: ["/manage/drafts"] });
        }} />}</Load>}</Load>}
    </section>
  </div>;
}

type DraftInput = { type: string; topic: string; domain: string; material?: string; allowExternal?: boolean };

function GenerateTask({ id, catalog, model, onDone }: { id: number; catalog: Home; model: Model; onDone: () => void }) {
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
    <Form form={form} layout="vertical" onFinish={(values) => generate.mutate(values)}>
      <div className="workspace-columns">
        <Form.Item name="type" label="知识类型" rules={[{ required: true }]}><Select aria-label="知识类型" showSearch optionFilterProp="label"
          options={Object.entries(TYPE).map(([value, label]) => ({ value, label }))} /></Form.Item>
        <Form.Item name="topic" label="专题" rules={[{ required: true }]}><Select aria-label="专题" showSearch optionFilterProp="label"
          options={catalog.topics.map(({ key, title }) => ({ value: key, label: title }))}
          onChange={() => form.setFieldValue("domain", undefined)} /></Form.Item>
        <Form.Item name="domain" label="所属领域" rules={[{ required: true }]}><Select aria-label="所属领域" showSearch optionFilterProp="label" disabled={!topic}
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
