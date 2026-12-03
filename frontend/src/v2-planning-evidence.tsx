import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { Alert, Button, Space } from "antd";
import { Link } from "react-router";
import { ApiProblem, refLink } from "./api";
import { Feedback } from "./components/presentation";
import { TYPE } from "./explore";
import { planningDecisionLabels, type PlanningBrief, type PlanningChoice } from "./project-planning-fields";
import { downloadProjectPlan, type PlanningExport, type PlanningExportFormat } from "./project-plan-export";
import { SystemPackExport } from "./system-pack";
import { ReadResult, useReading } from "./v2-reading-request";

type Exact = { sequence: number; knowledgeId: string; version: number };
type Reference = { ref: Exact; title: string; type: string };
type Dependency = {
  source: Exact; sourceTitle: string; target: Exact; targetTitle: string; reason: string; strength: "HARD" | "SOFT";
  conditions: Record<string, "ANY" | (string | boolean)[]> | null;
};
type System = {
  choice: PlanningChoice; overview: {
    title: string; description: string | null; counts: Record<string, number>; references: Reference[];
    gaps: string[]; dependencies: Dependency[];
  } | null;
};
type ProjectEvidence = {
  key: string; title: string; workspace: string; release: number; revision: number; latestRevision: number; context: PlanningBrief; systems: System[];
};

const formats: Record<PlanningExportFormat, string> = {
  JSON: "下载 JSON", MARKDOWN: "下载 Markdown", PRD: "下载 PRD", CODEX: "下载 Codex 提示词",
};
const errors: Record<number, string> = {
  401: "请登录以查看项目设计依据。",
  403: "当前账号没有项目或知识访问权。",
  404: "当前工作空间的项目修订或固定发行不可读。",
  409: "当前工作空间、知识权限或项目状态无法生成设计依据，请核对后重新读取。",
  503: "项目设计依据暂时无法读取，请稍后重试。",
};

function authorityRef(workspace: string, ref: Exact) {
  return { workspace, id: ref.knowledgeId, version: ref.version };
}

function exportIndex(project: ProjectEvidence): PlanningExport {
  return { ...project, systems: project.systems.map(({ choice, overview }) => ({
    choice, overview: overview ? {
      key: choice.module,
      title: overview.title,
      counts: overview.counts,
      gaps: overview.gaps,
      references: overview.references.map(({ ref, ...card }) => ({ ...card, ref: authorityRef(project.workspace, ref) })),
      dependencies: overview.dependencies.map(({ source, target, conditions, ...edge }) => ({
        ...edge, source: authorityRef(project.workspace, source), target: authorityRef(project.workspace, target), conditions: conditions ?? undefined,
      })),
    } : undefined,
  })) };
}

function exactKey(ref: Exact) { return ref.knowledgeId + "@" + ref.version; }

function EvidenceTitle({ workspace, ref, title }: { workspace: string; ref: Exact; title: string }) {
  return workspace === "reference" ? <Link to={refLink(authorityRef(workspace, ref), ref.sequence)}>{title}</Link>
    : <span>{title} · {exactKey(ref)}</span>;
}

function moduleHref({ topic, module }: PlanningChoice, release: number) {
  return "/map/" + encodeURIComponent(topic) + "?" + new URLSearchParams({ module, release: String(release) });
}

export function PlanningEvidence({ path, choices }: { path: string; choices: PlanningChoice[] }) {
  const [expanded, setExpanded] = useState(false);
  const state = useReading<ProjectEvidence>(path, expanded, { area: "planning" });
  const download = useMutation({
    mutationFn: async (format: PlanningExportFormat) => {
      const response = await fetch("/api/v2/web/planning" + path, { cache: "no-store" })
        .catch(() => { throw new ApiProblem(503, "PROJECT_EVIDENCE_UNAVAILABLE", errors[503]!); });
      if (!response.ok) {
        const problem = await response.json().catch(() => ({}));
        const message = problem.code === "PROJECT_EVIDENCE_SCOPE_UNAVAILABLE"
          ? "项目工作空间当前无对应的知识权威设计依据。" : errors[response.status] || errors[503]!;
        throw new ApiProblem(response.status, problem.code || "PROJECT_EVIDENCE_DOWNLOAD_FAILED", message);
      }
      downloadProjectPlan(exportIndex(await response.json()), format);
    },
  });
  return <section className="workspace-panel">
    <h2>系统与设计依据</h2>
    <Space wrap>
      <Button aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>{expanded ? "收起设计依据" : "查看设计依据"}</Button>
      {(Object.entries(formats) as [PlanningExportFormat, string][]).map(([format, label]) =>
        <Button key={format} disabled={download.isPending} onClick={() => download.mutate(format)}>{label}</Button>)}
    </Space>
    {download.error && <Alert type="error" title={download.error.message} />}
    {expanded ? <ReadResult state={state} errors={errors}>{(evidence) => evidence.systems.length
      ? evidence.systems.map(({ choice, overview }) => <details className="preview-section" key={choice.module}>
        <summary>{overview?.title || "所选系统当前不可用"} · {planningDecisionLabels[choice.decision]}</summary>
        {overview && <>
          {overview.description && <p>{overview.description}</p>}
          {evidence.workspace === "reference"
            ? <Link to={moduleHref(choice, evidence.release)}>打开系统总览与知识包</Link>
            : <SystemPackExport key={`${evidence.workspace}:${evidence.release}:${choice.module}`}
                module={{ key: choice.module, title: overview.title, counts: overview.counts }} topic={choice.topic}
                release={evidence.release} workspace={evidence.workspace} transport="v2"
                labels={Object.entries(TYPE).filter(([code]) => overview.counts[code] > 0)} />}
          <div className="system-panel-stack">{[...Map.groupBy(overview.references, ({ type }) => type)].map(([type, cards]) =>
            <details key={type}><summary>{TYPE[type] || type} · {cards.length}</summary>
              <ul className="v2-reading-list">{cards.map((card) => <li key={exactKey(card.ref)}>
                <EvidenceTitle workspace={evidence.workspace} {...card} />
                {evidence.workspace === "reference" && <small>{exactKey(card.ref)}</small>}
              </li>)}</ul>
            </details>)}</div>
          {!!(overview.dependencies.length || overview.gaps.length) && <details>
            <summary>依赖及已登记缺口</summary>
            <ul className="v2-reading-list">
              {overview.dependencies.map((edge, index) => <li key={exactKey(edge.source) + exactKey(edge.target) + index}>
                <EvidenceTitle workspace={evidence.workspace} ref={edge.source} title={edge.sourceTitle} />{" → "}
                <EvidenceTitle workspace={evidence.workspace} ref={edge.target} title={edge.targetTitle} />
                <p>{edge.strength === "HARD" ? "必要依赖" : "参考依赖"} · {edge.reason}</p>
                {!!Object.keys(edge.conditions ?? {}).length && <small>适用条件 · {JSON.stringify(edge.conditions)}</small>}
              </li>)}
              {overview.gaps.map((gap) => <li key={gap}>{gap}</li>)}
            </ul>
          </details>}
        </>}
      </details>) : <Feedback message="此修订未选择业务系统。" />}</ReadResult>
      : choices.length > 0 && <ul className="v2-reading-list">{choices.map((choice) => <li key={choice.module}>
        {choice.module} · {planningDecisionLabels[choice.decision]}
      </li>)}</ul>}
  </section>;
}
