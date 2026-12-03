import { useRef } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Form, Select, Space } from "antd";
import { Link, useSearchParams } from "react-router";
import { api, mutateApi, refLink, useRead } from "./api";
import { Feedback, Load, PageHeader } from "./components/presentation";
import type { Home, MapResult, ModuleOverview } from "./contracts";
import { TYPE } from "./explore";
import { PlanningContextFields, PlanningSystemFields, planningBrief as toBrief,
  planningDecisionLabels as decisionLabels, planningIdempotencyKey as idempotencyKey,
  type PlanningBrief as Brief, type PlanningChoice as Choice, type PlanningFormValues as FormValues } from "./project-planning-fields";
import { downloadProjectPlan, type PlanningExport, type PlanningExportFormat } from "./project-plan-export";
import { Recommendations, type Advice } from "./planning-recommendations";
import "./styles/workspaces.css";

const projectsPath = "/projects";
const designTypes = ["CAPABILITY", "SCENARIO", "FUNCTION", "UX_PATTERN", "RULE", "FLOW"];

interface ProjectRow { key: string; title: string; release: number; latestRevision: number }
interface Project extends ProjectRow {
  revision: number;
  context: Brief;
  systems: { choice: Choice; overview?: ModuleOverview }[];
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
    mutationFn: (values: FormValues) => {
      const brief = toBrief(values);
      const body = project ? brief : { title: values.title, release, context: brief };
      request.current = idempotencyKey(request.current, body);
      return project ? mutateApi<Project>(projectsPath + "/" + project.key + "/choices", "POST", body,
        { "If-Match": String(project.revision), "Idempotency-Key": request.current.key }) :
        mutateApi<Project>(projectsPath, "POST", body, { "Idempotency-Key": request.current.key });
    },
    onSuccess: async (saved) => {
      const latestProject = [projectsPath + "/" + saved.key];
      // 保存期间发出的旧查询可能晚到，先取消它，再写入已确认的修订。
      await client.cancelQueries({ queryKey: latestProject, exact: true });
      client.setQueryData(latestProject, saved);
      void client.invalidateQueries({ queryKey: [projectsPath] });
      onSaved(saved);
    },
  });
  const recommend = useMutation({
    mutationFn: (values: FormValues) =>
      mutateApi<Advice>(projectsPath + "/recommendations", "POST", { release, context: toBrief(values) }),
  });
  const accept = (choice: Choice) => {
    const chosen = form.getFieldValue("selected") ?? [];
    if (chosen.length >= 12 || chosen.includes(choice.module)) return;
    form.setFieldValue("selected", [...chosen, choice.module]);
    form.setFieldValue(["decisions", choice.module], choice.decision);
  };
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
      return <Form form={form} layout="vertical" initialValues={initial} onFinish={(values) => save.mutate(values)}
        onValuesChange={(changed) => {
          if (Object.keys(changed).some((key) => ["goal", "background", "industry", "mode", "terminal", "role"].includes(key))) recommend.reset();
        }}>
        <PlanningContextFields creating={!project} />
        <Button loading={recommend.isPending} onClick={() => {
          void form.validateFields(["goal"]).then(() => recommend.mutate(form.getFieldsValue()), () => undefined);
        }}>分析目标并推荐系统</Button>
        {recommend.error && <Alert type="error" title={recommend.error.message} />}
        {recommend.data && <Recommendations advice={recommend.data} selected={selected}
          labels={Object.fromEntries(systems.map(({ value, label }) => [value, label]))} accept={accept} />}
        <PlanningSystemFields selected={selected} systems={systems} unavailable={unavailable} help="可输入系统或专题名称，最多选择 12 项。" />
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
    mutationFn: async (format: PlanningExportFormat) => {
      const path = projectsPath + "/" + project.key + "/export?revision=" + project.revision;
      downloadProjectPlan(await api<PlanningExport>(path), format);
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
