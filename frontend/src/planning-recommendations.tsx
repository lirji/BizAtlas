import { Button } from "antd";
import { Link } from "react-router";
import { refLink } from "./api";
import { Feedback } from "./components/presentation";
import type { Summary } from "./contracts";
import { planningDecisionLabels as decisionLabels, type PlanningChoice as Choice } from "./project-planning-fields";

type Evidence = Pick<Summary, "ref" | "title">;
export interface Advice {
  release: number;
  candidates: { choice: Choice; title: string; scope: string; matched: string[]; evidence: Evidence[]; gaps: string[] }[];
  dependencies: { source: Evidence; target: Evidence; candidates: Choice[]; reason: string; strength: "HARD" | "SOFT";
    conditions?: Record<string, unknown>; conflictsWithScope: boolean }[];
  excluded: string[];
}

export function Recommendations({ advice, selected, labels, accept, openEvidenceInNewTab = false, referenceLinksOnly = false }: {
  advice: Advice; selected: string[]; labels: Record<string, string>; accept: (choice: Choice) => void;
  openEvidenceInNewTab?: boolean; referenceLinksOnly?: boolean;
}) {
  const link = ({ ref, title }: Evidence) => referenceLinksOnly && ref.workspace !== "reference"
    ? <span>{title} · {ref.id}@{ref.version}</span> : <Link to={refLink(ref, advice.release)}
    target={openEvidenceInNewTab ? "_blank" : undefined} rel={openEvidenceInNewTab ? "noopener" : undefined}>{title}</Link>;
  const canAdd = (choice: Choice) => labels[choice.module] && !selected.includes(choice.module) && selected.length < 12;
  return <section className="preview-section" aria-label="系统推荐结果">
    <h3>发行 {advice.release} 的系统推荐</h3>
    <p>依据探索发行中的候选知识，请核对适用范围与依赖后采纳。</p>
    {advice.candidates.length === 0 && <Feedback message="未匹配可读系统，可补充业务对象或选择系统后再分析。" />}
    {advice.excluded.length > 0 && <p>需求中排除的系统 · {advice.excluded.join("、")}</p>}
    {advice.candidates.map(({ choice, title, scope, matched, evidence, gaps }) => <details key={choice.module}>
      <summary>{title} · 命中 {matched.join("、")} · {decisionLabels[choice.decision]}</summary>
      {scope && <p>{scope}</p>}
      <ul>{evidence.map((item) => <li key={item.ref.id}>{link(item)}</li>)}
        {gaps.map((gap) => <li key={gap}>{gap}</li>)}</ul>
      {canAdd(choice) && <Button onClick={() => accept(choice)}>采纳{title}</Button>}
    </details>)}
    {advice.dependencies.length > 0 && <div>
      <h4>待确认的跨系统依赖</h4>
      <ul>{advice.dependencies.map((edge, index) => <li key={edge.source.ref.id + edge.target.ref.id + index}>
        {link(edge.source)} → {link(edge.target)} · {edge.strength === "HARD" ? "强依赖" : "弱依赖"}
        {edge.conflictsWithScope && " · 与排除范围冲突"}
        <p>{edge.reason}</p>
        {edge.conditions && Object.keys(edge.conditions).length > 0 &&
          <p>适用条件 · {Object.entries(edge.conditions).map(([key, value]) =>
            key + " " + (Array.isArray(value) ? value.join("、") : String(value))).join("，")}</p>}
        {edge.candidates.filter(canAdd).map((choice) =>
          <Button key={choice.module} onClick={() => accept(choice)}>纳入待确认 · {labels[choice.module]}</Button>)}
      </li>)}</ul>
    </div>}
  </section>;
}
