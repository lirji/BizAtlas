import { useRef, useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Form, Input, Select, Space, Tag } from "antd";
import { Link, useSearchParams } from "react-router";
import { ApiProblem } from "./api";
import { Breadcrumb, Feedback, Icon, PageHeader, TableScroll } from "./components/presentation";
import { PlanningContextFields, PlanningSystemFields, planningBrief,
  planningIdempotencyKey, type PlanningBrief, type PlanningChoice, type PlanningFormValues } from "./project-planning-fields";
import { industryDirectoryPath, type IndustryDirectory } from "./v2-industry-solutions";
import { ReadResult, useReading } from "./v2-reading-request";
import { PlanningEvidence } from "./v2-planning-evidence";
import { Recommendations, type Advice } from "./planning-recommendations";
import "./styles/workspaces.css";
import "./styles/v2-plan-account.css";

const projectsPath = "/projects";
const assistantHistoryEnabled = import.meta.env.VITE_BIZATLAS_V2_ASSISTANT_HISTORY === "true";
const stableForm = { refetchOnWindowFocus: false, refetchOnReconnect: false } as const;
const planningRead = { area: "planning", ...stableForm } as const;
const recommendationInputs = new Set(["goal", "background", "industry", "mode", "terminal", "role", "selected"]);
const readErrors: Record<number, string> = {
  400: "请核对工作空间、项目链接或修订号。",
  401: "请登录以访问 V2 系统规划。",
  403: "当前账号没有此工作空间的项目访问权限。",
  404: "项目或修订在当前工作空间不可用。",
  503: "规划服务暂时不可用，请稍后重试。",
};
const writeErrors: Record<number, string> = {
  400: "请核对项目目标、所选系统和发行。",
  401: "登录已失效，请重新登录后保存。",
  403: "当前账号没有此工作空间的规划写入权限。",
  404: "项目或知识发行在当前工作空间不可用。",
  409: "修订已更新或所选系统当前不可用。请核对项目的最新修订和知识发行后再保存。",
  503: "规划服务暂时不可用。可以保留表单并重试。",
};

type ProjectRow = { key: string; title: string; release: number; latestRevision: number };
type Project = ProjectRow & { revision: number; context: PlanningBrief };
type PlanningCatalog = { workspace: string; release: number; topics: Record<string, string>;
  modules: { topic: string; key: string; title: string }[] };
type Saved = (project: Project, workspace: string) => void;
type Update = (changes: Record<string, string | null>) => void;

function inWorkspace(path: string, workspace: string) {
  return path + (workspace ? "?" + new URLSearchParams({ workspace }) : "");
}

async function postPlanning<T>(path: string, body: object, requestId?: string, revision?: number): Promise<T> {
  try {
    const session = await fetch("/api/v2/web/session", { cache: "no-store" });
    if (!session.ok) throw new ApiProblem(session.status, "PLANNING_SESSION_FAILED", writeErrors[session.status] || writeErrors[503]);
    const { headerName, csrfToken } = await session.json();
    const headers: Record<string, string> = { "Content-Type": "application/json", [headerName]: csrfToken };
    if (requestId) headers["Idempotency-Key"] = requestId;
    if (revision !== undefined) headers["If-Match"] = String(revision);
    const response = await fetch("/api/v2/web/planning" + path, { method: "POST", headers, body: JSON.stringify(body), cache: "no-store" });
    if (!response.ok) {
      const problem = await response.json().catch(() => ({}));
      const message = problem.code === "PROJECT_SYSTEM_UNAVAILABLE" ? "所选系统在本发行中不可用，请核对后再保存。"
        : problem.code === "PROJECT_EVIDENCE_CHANGED" ? "知识依据有变化，请重新分析。"
          : problem.code === "PROJECT_EVIDENCE_SCOPE_UNAVAILABLE" ? "当前工作空间没有可用于推荐的参考发行。"
            : writeErrors[response.status] || writeErrors[503];
      throw new ApiProblem(response.status, problem.code || "PLANNING_SAVE_FAILED", message);
    }
    return await response.json();
  } catch (error) {
    if (error instanceof ApiProblem) throw error;
    throw new ApiProblem(503, "PLANNING_SAVE_FAILED", writeErrors[503]!);
  }
}

export default function V2Planning() {
  const [params, setParams] = useSearchParams();
  const workspace = params.get("workspace") || "";
  const projectKey = params.get("project");
  const release = params.get("release");
  const topic = params.get("topic");
  const module = params.get("module");
  const seed: PlanningChoice | undefined = release && topic && module
    ? { topic, module, decision: "UNCONFIRMED" } : undefined;
  const update: Update = (changes) => setParams((previous) => {
    const next = new URLSearchParams(previous);
    for (const [key, value] of Object.entries(changes)) {
      if (value) next.set(key, value);
      else next.delete(key);
    }
    return next;
  });
  const list = useReading<ProjectRow[]>(inWorkspace(projectsPath, workspace), true, planningRead);
  const capabilities = useReading<{ writable: boolean }>("/capabilities", list.isSuccess, planningRead);
  const writable = capabilities.data?.writable === true && !capabilities.isError;
  const projectSaved: Saved = ({ key, revision }, selectedWorkspace) =>
    update({ workspace: selectedWorkspace, project: key, revision: String(revision), topic: null, module: null });

  return <div className="workspace-stack v2-plan-account">
    <PageHeader title="系统规划" eyebrow={<Breadcrumb current="系统规划" />}
      description="登记建设目标、选型与知识依据，按精确发行复查项目修订。"
      actions={projectKey && writable && <Button onClick={() => update({ project: null, revision: null })}>新建建设项目</Button>} />
    <PlanningWorkspace key={workspace} workspace={workspace} writable={capabilities.isSuccess ? writable : undefined}
      choose={(value) => update({ workspace: value, project: null, revision: null, release: null, topic: null, module: null })} />
    <section className="workspace-panel">
      <div className="v2-plan-section-heading"><h2>我的建设项目</h2></div>
      <ReadResult state={list} errors={readErrors}>{(items) => items.length ? <>
        <Select className="v2-plan-project-jump" aria-label="我的建设项目" showSearch optionFilterProp="label"
          value={projectKey && items.some((item) => item.key === projectKey) ? projectKey : undefined} placeholder="搜索并打开已保存项目"
          options={items.map((item) => ({ value: item.key, label: item.title + " · 修订 " + item.latestRevision }))}
          onChange={(selected) => update({ project: selected, revision: null })} />
        <TableScroll label="我的建设项目"><table className="workspace-table v2-plan-project-table">
          <thead><tr><th scope="col">项目名称</th><th scope="col">知识发行</th><th scope="col">最新修订</th><th scope="col">操作</th></tr></thead>
          <tbody>{items.map((item) => <tr key={item.key} className={projectKey === item.key ? "is-selected" : undefined}>
            <th scope="row">{item.title}</th><td>R{item.release}</td><td>{item.latestRevision}</td>
            <td><Button aria-label={`打开项目 ${item.title}`} onClick={() => update({ project: item.key, revision: null })}>
              {projectKey === item.key ? "查看最新修订" : "打开项目"}
            </Button></td>
          </tr>)}</tbody>
        </table></TableScroll></> : <Feedback message="当前工作空间没有可打开的项目。" />}</ReadResult>
    </section>
    {list.isSuccess && <ReadResult state={capabilities} errors={readErrors}>{() => null}</ReadResult>}
    {projectKey ? <ReadResult state={list} errors={readErrors}>{(items) => {
      const latest = items.find((item) => item.key === projectKey)?.latestRevision;
      const revision = params.get("revision") || latest?.toString();
      return revision
        ? <PlanningRevision key={workspace + ":" + projectKey + ":" + revision}
          workspace={workspace} projectKey={projectKey} revision={revision} writable={writable}
          onSaved={projectSaved} onSelect={(value) => update({ revision: String(value) })} />
        : <Feedback message="当前列表未找到该项目。请从列表打开项目，或使用带修订号的链接。" />;
    }}</ReadResult> : writable && list.isSuccess && <PlanningEditor key={`${workspace}:${release}:${seed?.module}`}
      workspace={workspace} pinnedRelease={release} seed={seed} onSaved={projectSaved}
      clearSeed={() => update({ topic: null, module: null })} />}
  </div>;
}

function PlanningWorkspace({ workspace, writable, choose }: {
  workspace: string; writable?: boolean; choose: (workspace: string | null) => void;
}) {
  const [draft, setDraft] = useState(workspace);
  return <section className="workspace-panel">
    <div className="v2-plan-section-heading">
      <div><h2><Icon name="box" />项目工作空间</h2><p>当前空间 {workspace || "默认工作空间"}</p></div>
      {writable !== undefined && <Tag className="v2-business-status">{writable ? "可保存项目" : "仅查看项目"}</Tag>}
    </div>
    <form className="v2-business-form" onSubmit={(event) => { event.preventDefault(); choose(draft.trim() || null); }}>
      <label className="v2-business-input">工作空间标识
        <Input placeholder="留空使用默认工作空间" value={draft} allowClear maxLength={191}
          onChange={(event) => setDraft(event.target.value)} />
      </label>
      <Button htmlType="submit">打开工作空间</Button>
      {import.meta.env.VITE_BIZATLAS_V2_ACCOUNT === "true" && <Link to="/account">查看授权空间 <Icon name="arrow" size={14} /></Link>}
    </form>
  </section>;
}

function PlanningRevision({ workspace, projectKey, revision, writable, onSaved, onSelect }: {
  workspace: string; projectKey: string; revision: string; writable: boolean;
  onSaved: Saved; onSelect: (revision: number) => void;
}) {
  const path = inWorkspace(projectsPath + "/" + encodeURIComponent(projectKey) + "/revisions/" + encodeURIComponent(revision), workspace);
  const state = useReading<Project>(path, true, planningRead);
  return <ReadResult state={state} errors={readErrors}>{(project) => {
    const revisions = Array.from({ length: Math.min(project.latestRevision, 50) }, (_, offset) => project.latestRevision - offset);
    if (!revisions.includes(project.revision)) revisions.push(project.revision);
    const current = project.revision === project.latestRevision;
    return <>
      <section className="workspace-panel">
        <div className="v2-plan-section-heading">
          <h2>{project.title}</h2>
          <Space wrap>
            <Tag className="v2-business-status">{current ? "最新修订" : "历史只读"}</Tag>
            {assistantHistoryEnabled && !workspace && <Link to={{
              pathname: "/assistant",
              search: new URLSearchParams({
                projectReference: project.key,
                projectRevision: String(project.revision),
                projectRelease: String(project.release),
              }).toString(),
            }}>在助手中引用此修订</Link>}
          </Space>
        </div>
        <dl className="v2-business-facts">
          <div><dt>探索发行</dt><dd>R{project.release}</dd></div>
          <div><dt>已选系统</dt><dd>{project.context.systems.length} 项</dd></div>
        </dl>
        <div className="v2-business-form">
          <label className="v2-business-input" htmlFor="v2-plan-revision">方案修订
            <Select id="v2-plan-revision" value={project.revision}
              options={revisions.map((value) => ({ value, label: "修订 " + value }))} onChange={onSelect} />
          </label>
        </div>
        <dl className="v2-plan-revision-copy">
          <div><dt>建设目标</dt><dd>{project.context.goal}</dd></div>
          {project.context.background && <div><dt>业务背景</dt><dd>{project.context.background}</dd></div>}
        </dl>
        {!writable && current && <p>当前会话可以查看已保存的方案。</p>}
      </section>
      <PlanningEvidence choices={project.context.systems}
        path={inWorkspace(projectsPath + "/" + encodeURIComponent(project.key) + "/revisions/" + project.revision + "/evidence", workspace)} />
      {writable && current && <PlanningEditor key={project.key + ":" + project.revision}
        workspace={workspace} pinnedRelease={String(project.release)} project={project} onSaved={onSaved} />}
    </>;
  }}</ReadResult>;
}

function PlanningEditor({ workspace, pinnedRelease, project, seed, onSaved, clearSeed }: {
  workspace: string; pinnedRelease: string | null; project?: Project; seed?: PlanningChoice;
  onSaved: Saved; clearSeed?: () => void;
}) {
  const query = new URLSearchParams();
  if (workspace) query.set("workspace", workspace);
  if (pinnedRelease) query.set("release", pinnedRelease);
  const catalog = useReading<PlanningCatalog>(`${projectsPath}/catalog?${query}`, true, planningRead);
  const source = useReading<IndustryDirectory>(industryDirectoryPath(pinnedRelease), Boolean(seed), stableForm);
  const form = (data: PlanningCatalog) => <PlanningForm catalog={data}
    project={project} seed={seed} onSaved={onSaved} />;
  return <section className="workspace-panel">
    <div className="v2-plan-section-heading"><h2>{project ? "更新项目方案" : "创建建设项目"}</h2></div>
    <ReadResult state={catalog} errors={{ ...readErrors, 409: "当前工作空间还没有可用于规划的探索目录。" }}>{(data) => !seed ? form(data) : <ReadResult state={source}>{(selected) => {
      const visible = data.workspace === "reference" && selected.sequence === data.release
        && data.modules.some(({ key, topic }) => key === seed.module && topic === seed.topic)
        && selected.items.some(({ key, topic }) => key === seed.module && topic === seed.topic);
      return visible ? form(data) : <Feedback message="所选方案在此发行已不可用。">
        <Button onClick={clearSeed}>清除方案选型</Button>
      </Feedback>;
    }}</ReadResult>}</ReadResult>
  </section>;
}

function PlanningForm({ catalog, project, seed, onSaved }: {
  catalog: PlanningCatalog; project?: Project; seed?: PlanningChoice; onSaved: Saved;
}) {
  const { workspace, modules, release, topics: topicLabels } = catalog;
  const [form] = Form.useForm<PlanningFormValues>();
  const [topic, setTopic] = useState<string | undefined>(project?.context.systems[0]?.topic ?? seed?.topic);
  const selected = Form.useWatch("selected", form) ?? [];
  const topics = [...new Set(modules.map((module) => module.topic))];
  const current = modules.filter((module) => module.topic === topic).map(({ key, title }) => ({ value: key, label: title }));
  const labels = Object.fromEntries(modules.map(({ key, title }) => [key, title]));
  const unavailable = selected.filter((key) => !Object.hasOwn(labels, key));
  const choices = [...current, ...selected.filter((key) => !current.some(({ value }) => value === key) && !unavailable.includes(key))
    .map((value) => ({ value, label: labels[value] || value }))];
  const client = useQueryClient();
  const command = useRef<{ payload: string; key: string } | undefined>(undefined);
  const save = useMutation({
    mutationFn: (values: PlanningFormValues) => {
      const brief = planningBrief(values);
      const body = project ? brief : { title: values.title, release, context: brief };
      command.current = planningIdempotencyKey(command.current, body);
      const path = project ? projectsPath + "/" + encodeURIComponent(project.key) + "/choices" : projectsPath;
      return postPlanning<Project>(inWorkspace(path, workspace), body, command.current.key, project?.revision);
    },
    onSuccess: async (result) => {
      const listKey = ["v2-planning", inWorkspace(projectsPath, workspace)];
      await client.cancelQueries({ queryKey: listKey, exact: true });
      client.setQueryData<ProjectRow[]>(listKey, (items = []) => [
        { key: result.key, title: result.title, release: result.release, latestRevision: result.latestRevision },
        ...items.filter((item) => item.key !== result.key),
      ]);
      onSaved(result, workspace);
      void client.invalidateQueries({ queryKey: listKey, exact: true });
    },
  });
  const recommend = useMutation({
    mutationFn: (values: PlanningFormValues) => postPlanning<Advice>(inWorkspace(projectsPath + "/recommendations", workspace),
      { release, context: planningBrief(values) }),
  });
  const recommendedLabels = { ...labels, ...Object.fromEntries([
    ...(recommend.data?.dependencies.flatMap((edge) => edge.candidates.map(({ module }) => [module, labels[module] || module])) ?? []),
    ...(recommend.data?.candidates.map(({ choice, title }) => [choice.module, title]) ?? []),
  ]) };
  const accept = (choice: PlanningChoice) => {
    const chosen = form.getFieldValue("selected") ?? [];
    if (chosen.length >= 12 || chosen.includes(choice.module)) return;
    setTopic(choice.topic);
    form.setFieldValue("selected", [...chosen, choice.module]);
    form.setFieldValue(["decisions", choice.module], choice.decision);
  };
  const initial: PlanningFormValues | undefined = project ? {
    ...project.context, selected: project.context.systems.map(({ module }) => module),
    decisions: Object.fromEntries(project.context.systems.map(({ module, decision }) => [module, decision])),
  } : seed ? { goal: "", selected: [seed.module], decisions: { [seed.module]: seed.decision } } : undefined;

  return <Form form={form} layout="vertical" initialValues={initial} onFinish={(values) => save.mutate(values)}
    onValuesChange={(changed) => { if (Object.keys(changed).some((key) => recommendationInputs.has(key))) recommend.reset(); }}>
    <div className="v2-plan-editor-section">
      <div className="v2-plan-section-heading"><h3>规划目标</h3><Tag className="v2-business-status">探索发行 R{release}</Tag></div>
      <PlanningContextFields creating={!project} />
      <Button loading={recommend.isPending} onClick={() => {
        void form.validateFields(["goal"]).then(() => recommend.mutate(form.getFieldsValue()), () => undefined);
      }}>分析目标并推荐系统</Button>
      {recommend.error && <Alert type="error" title={recommend.error.message} />}
      {recommend.data?.release === release && <Recommendations advice={recommend.data} selected={selected}
        labels={recommendedLabels} accept={accept} openEvidenceInNewTab referenceLinksOnly />}
    </div>
    <div className="v2-plan-editor-section">
      <h3>业务系统选型</h3>
      <Form.Item label="业务专题" htmlFor="v2-planning-topic">
        <Select id="v2-planning-topic" value={topic} allowClear showSearch optionFilterProp="label"
          placeholder="选择专题后浏览该发行的业务系统"
          options={topics.map((key) => ({ value: key, label: topicLabels[key] || key }))}
          onChange={setTopic} />
      </Form.Item>
      <PlanningSystemFields selected={selected} systems={choices} unavailable={unavailable} />
    </div>
    <Space wrap className="v2-plan-save">
      <Button type="primary" htmlType="submit" loading={save.isPending} disabled={unavailable.length > 0}>
        {project ? "保存新修订" : "创建项目"}
      </Button>
      {save.isError && <Alert type="error" title={save.error.message} />}
    </Space>
  </Form>;
}
