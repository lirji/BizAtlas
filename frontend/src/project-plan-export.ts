import { refLink } from "./api";
import type { ModuleOverview, Summary } from "./contracts";
import { TYPE } from "./explore";
import { planningDecisionLabels as decisionLabels, type PlanningBrief, type PlanningChoice } from "./project-planning-fields";

export type PlanningExportFormat = "JSON" | "MARKDOWN" | "PRD" | "CODEX";
export interface PlanningExport {
  key: string; title: string; release: number; revision: number; latestRevision: number; context: PlanningBrief;
  workspace?: string;
  systems: { choice: PlanningChoice; overview?: {
    key: string; title: string; counts: Record<string, number>; references: Pick<Summary, "ref" | "type" | "title">[];
    gaps: string[]; dependencies: ModuleOverview["dependencies"];
  } }[];
}

export function downloadProjectPlan(project: PlanningExport, format: PlanningExportFormat) {
  const json = format === "JSON";
  const content = json ? JSON.stringify({ ...project, use: "RESEARCH" }, null, 2) : markdown(project, format);
  const url = URL.createObjectURL(new Blob([content], { type: json ? "application/json" : "text/markdown;charset=utf-8" }));
  const link = document.createElement("a");
  link.href = url;
  link.download = "BizAtlas-" + project.key + "-r" + project.revision + "-" + format.toLowerCase() + (json ? ".json" : ".md");
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function markdown(project: PlanningExport, format: Exclude<PlanningExportFormat, "JSON">) {
  const referenceLinks = !project.workspace || project.workspace === "reference";
  const evidence = (ref: Summary["ref"], title: string) => referenceLinks ? `[${title}](${refLink(ref, project.release)})`
    : `${title} · ${ref.workspace}/${ref.id}@${ref.version}`;
  const intro = format === "CODEX"
    ? "请依据下列目标和固定发行中的系统总览开展方案设计。先读取授权知识包并注明精确引用。列出功能、菜单、页面、上下游、异常和验收。把待确认事项留给业务负责人。"
    : format === "PRD" ? "研究版产品需求。功能、交互、规则、依赖和验收沿所选系统的精确知识继续核对。" : "研究方案";
  return [
    "# " + project.title, "", intro, "", "## 建设目标", "", project.context.goal,
    "", "## 业务背景", "", project.context.background || "待补充", "",
    "## 项目语境", "",
    ...([["行业", project.context.industry], ["业务模式", project.context.mode], ["应用终端", project.context.terminal],
      ["主要角色", project.context.role]] as const).map(([label, value]) => "- " + label + " · " + (value || "待确认")),
    "", "## 系统选型", "", (project.workspace ? project.workspace + " · " : "") + "探索发行 " + project.release + " · 修订 " + project.revision, "",
    ...project.systems.flatMap(({ choice, overview }) => {
      if (!overview) return ["- 所选系统当前不可用"];
      const path = "/map/" + choice.topic + "?module=" + choice.module + "&release=" + project.release;
      return [
        "### " + overview.title + " · " + decisionLabels[choice.decision], "",
        ...(referenceLinks ? ["[系统总览与研究包](" + path + ")", ""] : []),
        ...overview.references.map((item) => "- " + (TYPE[item.type] || item.type) + " · " + evidence(item.ref, item.title) +
          (referenceLinks ? " · " + item.ref.id + "@" + item.ref.version : "")),
        ...overview.dependencies.map(({ source, sourceTitle, target, targetTitle, strength, reason, conditions }) =>
          "- " + (strength === "HARD" ? "强依赖" : "弱依赖") + " · " + evidence(source, sourceTitle) +
          " → " + evidence(target, targetTitle) + " · " + reason +
          (conditions && Object.keys(conditions).length ? " · 适用条件待确认 " + JSON.stringify(conditions) : "")),
        ...overview.gaps.map((gap) => "- 已登记缺口 · " + gap), "",
      ];
    }),
  ].join("\n") + "\n";
}
