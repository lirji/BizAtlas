import { useRef, useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Form, Input, Select, Space } from "antd";
import { useSearchParams } from "react-router";
import { ApiProblem } from "./api";
import { Feedback, PageHeader } from "./components/presentation";
import { PlanningContextFields, PlanningSystemFields, planningBrief,
  planningIdempotencyKey, type PlanningBrief, type PlanningChoice, type PlanningFormValues } from "./project-planning-fields";
import { industryDirectoryPath, type IndustryDirectory } from "./v2-industry-solutions";
import { ReadResult, useReading } from "./v2-reading-request";
import { PlanningEvidence } from "./v2-planning-evidence";
import { Recommendations, type Advice } from "./planning-recommendations";
import "./styles/workspaces.css";

const projectsPath = "/projects";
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
type Topic = { key: string; title: string };
type ModuleMap = {
  sequence: number; topics: Topic[];
  selected: { groups: { title: string; modules: { key: string; title: string; cards: unknown[] }[] }[] } | null;
};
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
  const projectSaved = ({ key, revision }: Project) => update({ project: key, revision: String(revision), topic: null, module: null });

  return <div className="workspace-stack">
    <PageHeader title="系统规划" description="保存建设目标和系统选择，并按固定知识发行查看项目修订。"
      actions={projectKey && writable && <Button onClick={() => update({ project: null, revision: null })}>新建建设项目</Button>} />
    <PlanningWorkspace key={workspace} workspace={workspace}
      choose={(value) => update({ workspace: value, project: null, revision: null })} />
    <section className="workspace-panel">
      <h2>我的建设项目</h2>
      <ReadResult state={list} errors={readErrors}>{(items) => items.length ? <Select aria-label="我的建设项目" showSearch optionFilterProp="label"
        value={projectKey && items.some((item) => item.key === projectKey) ? projectKey : undefined} placeholder="打开已保存项目"
        options={items.map((item) => ({ value: item.key, label: item.title + " · 修订 " + item.latestRevision }))}
        onChange={(selected) => update({ project: selected, revision: null })} /> : <Feedback message="当前工作空间没有可打开的项目。" />}</ReadResult>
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

function PlanningWorkspace({ workspace, choose }: { workspace: string; choose: (workspace: string | null) => void }) {
  const [draft, setDraft] = useState(workspace);
  return <section className="workspace-panel">
    <h2>项目工作空间</h2>
    <form onSubmit={(event) => { event.preventDefault(); choose(draft.trim() || null); }}>
      <Space wrap>
        <Input aria-label="工作空间标识" placeholder="留空使用默认工作空间" value={draft} allowClear maxLength={191}
          onChange={(event) => setDraft(event.target.value)} />
        <Button htmlType="submit">打开工作空间</Button>
      </Space>
    </form>
  </section>;
}

function PlanningRevision({ workspace, projectKey, revision, writable, onSaved, onSelect }: {
  workspace: string; projectKey: string; revision: string; writable: boolean;
  onSaved: (project: Project) => void; onSelect: (revision: number) => void;
}) {
  const path = inWorkspace(projectsPath + "/" + encodeURIComponent(projectKey) + "/revisions/" + encodeURIComponent(revision), workspace);
  const state = useReading<Project>(path, true, planningRead);
  return <ReadResult state={state} errors={readErrors}>{(project) => {
    const revisions = Array.from({ length: Math.min(project.latestRevision, 50) }, (_, offset) => project.latestRevision - offset);
    if (!revisions.includes(project.revision)) revisions.push(project.revision);
    const current = project.revision === project.latestRevision;
    return <>
      <section className="workspace-panel">
        <h2>{project.title}</h2>
        <p>探索发行 {project.release} · 修订 {project.revision}{!current && " · 历史只读"}</p>
        <Select aria-label="方案修订" value={project.revision}
          options={revisions.map((value) => ({ value, label: "修订 " + value }))} onChange={onSelect} />
        <p>{project.context.goal}</p>
        {project.context.background && <p>{project.context.background}</p>}
        {!writable && current && <p>当前会话可以查看已保存的方案。</p>}
      </section>
      <PlanningEvidence choices={project.context.systems} release={project.release}
        path={inWorkspace(projectsPath + "/" + encodeURIComponent(project.key) + "/revisions/" + project.revision + "/evidence", workspace)} />
      {writable && current && <PlanningEditor key={project.key + ":" + project.revision}
        workspace={workspace} pinnedRelease={String(project.release)} project={project} onSaved={onSaved} />}
    </>;
  }}</ReadResult>;
}

function PlanningEditor({ workspace, pinnedRelease, project, seed, onSaved, clearSeed }: {
  workspace: string; pinnedRelease: string | null; project?: Project; seed?: PlanningChoice;
  onSaved: (project: Project) => void; clearSeed?: () => void;
}) {
  const catalog = useReading<ModuleMap>("/maps/atlas" + (pinnedRelease ? "?" + new URLSearchParams({ release: pinnedRelease }) : ""),
    true, stableForm);
  const source = useReading<IndustryDirectory>(industryDirectoryPath(pinnedRelease), Boolean(seed), stableForm);
  const form = (data: ModuleMap) => <PlanningForm workspace={workspace} topics={data.topics} release={data.sequence}
    project={project} seed={seed} onSaved={onSaved} />;
  return <section className="workspace-panel">
    <h2>{project ? "更新项目方案" : "创建建设项目"}</h2>
    <ReadResult state={catalog}>{(data) => !seed ? form(data) : <ReadResult state={source}>{(selected) => {
      const visible = selected.sequence === data.sequence && selected.items.some(({ key, topic }) => key === seed.module && topic === seed.topic);
      return visible ? form(data) : <Feedback message="所选方案在此发行已不可用。">
        <Button onClick={clearSeed}>清除方案选型</Button>
      </Feedback>;
    }}</ReadResult>}</ReadResult>
  </section>;
}

function PlanningForm({ workspace, topics, release, project, seed, onSaved }: {
  workspace: string; topics: Topic[]; release: number; project?: Project; seed?: PlanningChoice; onSaved: (project: Project) => void;
}) {
  const [form] = Form.useForm<PlanningFormValues>();
  const [topic, setTopic] = useState<string | undefined>(project?.context.systems[0]?.topic ?? seed?.topic);
  const [knownOptions, storeOptions] = useState<Record<string, string>>({});
  const selected = Form.useWatch("selected", form) ?? [];
  const paths = topic ? "/maps/" + encodeURIComponent(topic) + "?release=" + release : "";
  const modules = useReading<ModuleMap>(paths, !!topic);
  const catalog = modules.isSuccess && !modules.isFetching ? modules.data.selected : null;
  const current = catalog?.groups.flatMap((group) => group.modules.filter((module) => module.cards.length > 0)
    .map((module) => ({ value: module.key, label: module.title }))) ?? [];
  const labels = { ...knownOptions, ...Object.fromEntries(current.map(({ value, label }) => [value, label])) };
  const selectedOnTopic = selected.filter((key) => key.split(".")[1] === topic);
  const unavailable = catalog ? selectedOnTopic.filter((key) => !current.some(({ value }) => value === key)) : [];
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
      onSaved(result);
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
    storeOptions(recommendedLabels);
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
    <p>探索发行 {release}</p>
    <PlanningContextFields creating={!project} />
    <Button loading={recommend.isPending} onClick={() => {
      void form.validateFields(["goal"]).then(() => recommend.mutate(form.getFieldsValue()), () => undefined);
    }}>分析目标并推荐系统</Button>
    {recommend.error && <Alert type="error" title={recommend.error.message} />}
    {recommend.data?.release === release && <Recommendations advice={recommend.data} selected={selected}
      labels={recommendedLabels} accept={accept} openEvidenceInNewTab />}
    <Form.Item label="业务专题" htmlFor="v2-planning-topic">
      <Select id="v2-planning-topic" value={topic} allowClear showSearch optionFilterProp="label"
        placeholder="选择专题后浏览该发行的业务系统"
        options={topics.map(({ key, title }) => ({ value: key, label: title }))}
        onChange={(value) => { storeOptions(labels); setTopic(value); }} />
    </Form.Item>
    {!!topic && modules.isError && <ReadResult state={modules}>{() => null}</ReadResult>}
    <PlanningSystemFields selected={selected} systems={choices} unavailable={unavailable} loading={!!topic && modules.isFetching} />
    <Space wrap>
      <Button type="primary" htmlType="submit" loading={save.isPending} disabled={unavailable.length > 0}>
        {project ? "保存新修订" : "创建项目"}
      </Button>
      {save.isError && <Alert type="error" title={save.error.message} />}
    </Space>
  </Form>;
}
