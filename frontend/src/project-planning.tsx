import { useRef } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Form, Input, Select, Space } from "antd";
import { Link, useSearchParams } from "react-router";
import { api, mutateApi, refLink, useRead } from "./api";
import { Feedback, Load, PageHeader } from "./components/presentation";
import type { Home, MapResult, ModuleOverview, Summary } from "./contracts";
import { TYPE } from "./explore";
import "./styles/workspaces.css";

const projectsPath = "/projects";
const decisions = [
  { value: "REQUIRED", label: "必选" }, { value: "RECOMMENDED", label: "推荐" },
  { value: "OPTIONAL", label: "可选" }, { value: "UNCONFIRMED", label: "待确认" },
] as const;
const decisionLabels = Object.fromEntries(decisions.map(({ value, label }) => [value, label]));
const designTypes = ["CAPABILITY", "SCENARIO", "FUNCTION", "UX_PATTERN", "RULE", "FLOW"];

type Decision = typeof decisions[number]["value"];
interface Choice { topic: string; module: string; decision: Decision }
interface Brief { goal: string; background?: string; industry?: string; mode?: string; terminal?: string; role?: string; systems: Choice[] }
interface ProjectRow { key: string; title: string; release: number; latestRevision: number }
interface Project extends ProjectRow {
  revision: number;
  context: Brief;
  systems: { choice: Choice; overview?: ModuleOverview }[];
}
interface ProjectExport extends Omit<Project, "systems"> {
  systems: { choice: Choice; overview?: {
    key: string; title: string; counts: Record<string, number>; references: Pick<Summary, "ref" | "type" | "title">[]; gaps: string[];
  } }[];
}
interface FormValues extends Omit<Brief, "systems"> {
  title?: string;
  selected?: string[];
  decisions?: Record<string, Decision>;
}
type Format = "JSON" | "MARKDOWN" | "PRD" | "CODEX";

function idempotencyKey(previous: { payload: string; key: string } | undefined, payload: object) {
  const body = JSON.stringify(payload);
  return previous?.payload === body ? previous : { payload: body, key: crypto.randomUUID() };
}

export default function ProjectPlanning() {
  const [params, setParams] = useSearchParams();
  const key = params.get("project");
  const revision = params.get("revision");
  const projects = useRead<ProjectRow[]>(projectsPath);
  const home = useRead<Home>("/home");
  const projectPath = projectsPath + "/" + key + (revision ? "?revision=" + encodeURIComponent(revision) : "");
  const project = useRead<Project>(projectPath, !!key);
  return <div className="workspace-stack">
    <PageHeader title="系统规划" description="保存业务目标和系统选择，从固定发行获取可核对的设计依据。"
      actions={key && <Button onClick={() => setParams({})}>新建建设项目</Button>} />
    <section className="workspace-panel">
      <h2>我的建设项目</h2>
      <Load state={projects}>{(items) => items.length ? <Select aria-label="我的建设项目" showSearch optionFilterProp="label"
        value={key || undefined} placeholder="打开已保存项目"
        options={items.map((item) => ({ value: item.key, label: item.title + " · 修订 " + item.latestRevision }))}
        onChange={(selected) => setParams({ project: selected })} /> : <Feedback message="当前还没有建设项目。" />}</Load>
    </section>
    {key ? <Load state={project}>{(current) =>
      <ProjectView key={current.key + current.revision} project={current}
        selectRevision={(next) => setParams(next === current.latestRevision ? { project: current.key } : { project: current.key, revision: String(next) })} />
    }</Load> : <Load state={home}>{(catalog) => catalog.release ?
      <ProjectEditor key={catalog.release.sequence} release={catalog.release.sequence}
        onSaved={(saved) => setParams({ project: saved.key })} /> :
      <Feedback message="当前空间没有可用于规划的知识发行。" />}</Load>}
  </div>;
}

function ProjectEditor({ release, project, onSaved }: { release: number; project?: Project; onSaved: (saved: Project) => void }) {
  const map = useRead<MapResult>("/maps/atlas?release=" + release);
  const client = useQueryClient();
  const [form] = Form.useForm<FormValues>();
  const selected = Form.useWatch("selected", form) ?? [];
  const request = useRef<{ payload: string; key: string } | undefined>(undefined);
  const save = useMutation({
    mutationFn: ({ title, selected, decisions, ...context }: FormValues) => {
      const brief = { ...context, systems: (selected || []).map((key) => ({
        module: key, topic: key.split(".")[1], decision: decisions?.[key] || "UNCONFIRMED",
      })) };
      const body = project ? brief : { title, release, context: brief };
      request.current = idempotencyKey(request.current, body);
      return project ? mutateApi<Project>(projectsPath + "/" + project.key + "/choices", "POST", body,
        { "If-Match": String(project.revision), "Idempotency-Key": request.current.key }) :
        mutateApi<Project>(projectsPath, "POST", body, { "Idempotency-Key": request.current.key });
    },
    onSuccess: (saved) => {
      client.setQueryData([projectsPath + "/" + saved.key], saved);
      void client.invalidateQueries({ queryKey: [projectsPath] });
      onSaved(saved);
    },
  });
  const initial = project && {
    ...project.context, selected: project.context.systems.map(({ module }) => module),
    decisions: Object.fromEntries(project.context.systems.map(({ module, decision }) => [module, decision])),
  };
  return <section className="workspace-panel">
    <h2>{project ? "更新项目方案" : "创建建设项目"}</h2>
    <p>探索发行 {release}。选型结果用于研究和产品设计参考。</p>
    <Load state={map}>{(catalog) => {
      const systems = catalog.moduleGroups.flatMap(({ title, modules }) => modules.filter(({ count }) => count > 0)
        .map(({ key, title: name }) => ({ value: key, label: name + " · " + title })));
      const unavailable = selected.filter((module) => !systems.some(({ value }) => module === value));
      return <Form form={form} layout="vertical" initialValues={initial} onFinish={(values) => save.mutate(values)}>
        {!project && <Form.Item name="title" label="项目名称" rules={[{ required: true, whitespace: true }]}><Input maxLength={240} /></Form.Item>}
        <Form.Item name="goal" label="建设目标" rules={[{ required: true, whitespace: true }]}><Input.TextArea maxLength={1600} rows={3} /></Form.Item>
        <Form.Item name="background" label="业务背景"><Input.TextArea maxLength={1600} rows={2} /></Form.Item>
        <div className="workspace-columns">
          <Form.Item name="industry" label="行业"><Input maxLength={100} /></Form.Item>
          <Form.Item name="mode" label="业务模式"><Input maxLength={100} /></Form.Item>
          <Form.Item name="terminal" label="应用终端"><Input maxLength={100} /></Form.Item>
          <Form.Item name="role" label="主要角色"><Input maxLength={100} /></Form.Item>
        </div>
        <Form.Item name="selected" label="业务系统" help="可输入系统或专题名称，最多选择 12 项。">
          <Select mode="multiple" maxCount={12} showSearch optionFilterProp="label"
            options={[...systems, ...unavailable.map((value) => ({ value, label: "不可用 · " + value }))]} />
        </Form.Item>
        {unavailable.length > 0 && <Alert type="warning" title="部分已选系统当前不可读，请移除后再保存。" />}
        {selected.map((module) => <Form.Item key={module} name={["decisions", module]} initialValue="UNCONFIRMED"
          label={"选型决定 · " + (systems.find(({ value }) => value === module)?.label || module)}>
          <Select options={decisions.map((item) => ({ ...item }))} />
        </Form.Item>)}
        <Space wrap>
          <Button htmlType="submit" type="primary" disabled={unavailable.length > 0}
            loading={save.isPending}>{project ? "保存新修订" : "创建项目"}</Button>
          {save.isError && <span role="alert">{save.error.message}</span>}
        </Space>
      </Form>;
    }}</Load>
  </section>;
}

function ProjectView({ project, selectRevision }: { project: Project; selectRevision: (revision: number) => void }) {
  const exportPlan = useMutation({
    mutationFn: async (format: Format) => {
      const path = projectsPath + "/" + project.key + "/export?revision=" + project.revision;
      const saved = await api<ProjectExport>(path);
      const json = format === "JSON";
      const content = json ? JSON.stringify({ ...saved, use: "RESEARCH" }, null, 2) : markdown(saved, format);
      const url = URL.createObjectURL(new Blob([content], { type: json ? "application/json" : "text/markdown;charset=utf-8" }));
      const link = document.createElement("a");
      link.href = url;
      link.download = "BizAtlas-" + saved.key + "-r" + saved.revision + "-" + format.toLowerCase() + (json ? ".json" : ".md");
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    },
  });
  const revisions = Array.from({ length: Math.min(project.latestRevision, 50) }, (_, offset) => project.latestRevision - offset);
  if (!revisions.includes(project.revision)) revisions.push(project.revision);
  return <>
    <section className="workspace-panel">
      <h2>{project.title}</h2>
      <p>{project.context.goal}</p>
      <Space wrap>
        <Select aria-label="方案修订" value={project.revision} onChange={selectRevision}
          options={revisions.map((revision) => ({ value: revision, label: "修订 " + revision }))} />
        {(["JSON", "MARKDOWN", "PRD", "CODEX"] as const).map((format) =>
          <Button key={format} onClick={() => exportPlan.mutate(format)} disabled={exportPlan.isPending}>
            {format === "CODEX" ? "下载 Codex 提示词" : "下载 " + (format === "MARKDOWN" ? "Markdown" : format)}
          </Button>)}
      </Space>
      {exportPlan.error && <Alert type="error" title={exportPlan.error.message} />}
    </section>
    <section className="workspace-panel">
      <h2>系统与设计依据</h2>
      {project.systems.length === 0 && <Feedback message="从当前发行选择系统后可在此查看设计依据。" />}
      {project.systems.map(({ choice, overview }) => <details className="preview-section" key={choice.module}>
        <summary>{overview?.title || "所选系统当前不可用"} · {decisionLabels[choice.decision]}</summary>
        {overview && <>
          <p>{overview.description}</p>
          <Link to={"/map/" + choice.topic + "?module=" + choice.module + "&release=" + project.release}>打开系统总览与知识包</Link>
          {designTypes.map((type) => {
            const items = overview.knowledge.filter((knowledge) => knowledge.type === type);
            return <details key={type}><summary>{TYPE[type]} · {items.length}</summary>
              {items.length ? <ul>{items.map((item) =>
                <li key={item.ref.id}><Link to={refLink(item.ref, project.release)}>{item.title}</Link></li>)}</ul> :
                <Feedback message="此系统暂无该类可读知识。" />}
            </details>;
          })}
          <details><summary>运营菜单 · {overview.menus.length}</summary>
            <ul>{overview.menus.flatMap((menu) => menu.entries.map((item) =>
              <li key={menu.role + item.path.join("/")}>
                <Link to={refLink(item.ref, project.release)}>{menu.role} · {item.path.join(" / ")}</Link>
              </li>))}</ul>
          </details>
          <details><summary>依赖及已登记缺口</summary>
            <ul>{overview.dependencies.map((edge) => <li key={edge.source.id + edge.target.id + edge.reason}>
              {edge.sourceTitle} → {edge.targetTitle} · {edge.reason}
              {edge.conditions && Object.keys(edge.conditions).length > 0 && "（适用条件待确认）"}
            </li>)}
              {overview.gaps.map((gap) => <li key={gap}>{gap}</li>)}</ul>
          </details>
        </>}
      </details>)}
    </section>
    {project.revision === project.latestRevision && <ProjectEditor release={project.release} project={project} onSaved={() => selectRevision(project.latestRevision)} />}
  </>;
}

function markdown(project: ProjectExport, format: Exclude<Format, "JSON">) {
  const intro = format === "CODEX"
    ? "请依据下列目标和固定发行中的系统总览开展方案设计。先读取授权知识包并注明精确引用。列出功能、菜单、页面、上下游、异常和验收。把待确认事项留给业务负责人。"
    : format === "PRD" ? "研究版产品需求。功能、交互、规则、依赖和验收沿所选系统的精确知识继续核对。" : "研究方案";
  return [
    "# " + project.title, "", intro, "", "## 建设目标", "", project.context.goal,
    "", "## 业务背景", "", project.context.background || "待补充", "",
    "## 项目语境", "",
    ...([["行业", project.context.industry], ["业务模式", project.context.mode], ["应用终端", project.context.terminal],
      ["主要角色", project.context.role]] as const).map(([label, value]) => "- " + label + " · " + (value || "待确认")),
    "", "## 系统选型", "", "探索发行 " + project.release + " · 修订 " + project.revision, "",
    ...project.systems.flatMap(({ choice, overview }) => {
      if (!overview) return ["- 所选系统当前不可用"];
      const path = "/map/" + choice.topic + "?module=" + choice.module + "&release=" + project.release;
      return [
        "### " + overview.title + " · " + decisionLabels[choice.decision], "", "[系统总览与研究包](" + path + ")", "",
        ...overview.references.map((item) => "- " + (TYPE[item.type] || item.type) + " · [" + item.title + "](" +
          refLink(item.ref, project.release) + ") · " + item.ref.id + "@" + item.ref.version),
        ...overview.gaps.map((gap) => "- 已登记缺口 · " + gap), "",
      ];
    }),
  ].join("\n") + "\n";
}
