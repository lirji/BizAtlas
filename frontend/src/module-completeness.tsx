import { useEffect, useRef, useState } from "react";
import { Button, Input, Select } from "antd";
import { Link, useSearchParams } from "react-router";
import { refLink, useRead } from "./api";
import { Feedback, Load, TableScroll } from "./components/presentation";
import type { Ref, Release } from "./contracts";
import "./styles/module-completeness.css";

const labels = {
  OVERVIEW: "概览", CAPABILITY: "能力", SCENARIO: "场景", CASE: "案例",
  FUNCTION: "功能", MENU: "菜单", UX_PATTERN: "页面", FLOW: "流程",
  RULE: "规则", METRIC: "指标", DOMAIN_MODEL: "模型", ACCESS_PATTERN: "权限",
  TECHNIQUE: "技术", CHECK: "验收", DEPENDENCIES: "依赖", VISUAL: "可视资料", SOURCE: "公开来源",
} as const;

const statuses = {
  UNBUILT: "尚未建设", BASIC: "基础知识", PARTIAL: "部分覆盖",
  DESIGN_READY: "可参考产品设计", ENGINEERING_READY: "可参考系统建设", UNVERIFIED: "待核验",
} as const;

const states = {
  PRESENT: "已有可读内容", MISSING: "必查栏目缺少可读引用", UNASSESSED: "适用性待核验",
  RELATED_UNLINKED: "关联知识未编入模块", REUSABLE_OTHER_DOMAIN: "可跨领域复用",
  PACK_ONLY: "研究包含有可读引用，页面待编排",
  UNREADABLE: "当前发行或权限不可读", NOT_APPLICABLE: "不适用",
} as const;
const concerns = {
  SINGLE_REFERENCE: "仅一项可读知识", SCENARIO_COVERAGE: "场景覆盖", FUNCTION_DETAIL: "功能深度",
  DESIGN_DETAIL: "菜单与页面", RULE_AND_EXCEPTION: "规则与异常", CASE_AND_VALUE: "运营案例与价值",
  VISUAL_SUPPORT: "图表与交互", SOURCE_DIVERSITY: "来源广度", ASSEMBLY: "模块编排",
  DISPLAY: "API 与页面", DOMAIN_REVIEW: "领域核验",
} as const;
type Section = {
  key: keyof typeof labels;
  count: number;
  expected: boolean;
  state: keyof typeof states;
  note?: string;
  candidates: { ref: Ref; title: string }[];
};
type CoverageModule = {
  key: string;
  title: string;
  topic: string;
  topicTitle: string;
  domain: string;
  depth?: "D1" | "D2" | "D3";
  knowledge: number;
  coreEmpty: number;
  plannedRelated: number;
  plannedInDomain: number;
  unreadableRefs: number;
  pack: "LINKED" | "UNRESOLVED" | "NOT_LINKED";
  status: keyof typeof statuses;
  evidence?: { publicSources: number; supportedE1: number; supportedE2: number };
  sections: Section[];
  gaps: string[];
  findings: { concern: keyof typeof concerns; basis: "RELEASE_SIGNAL" | "EDITOR_REVIEW";
    note: string; references: { ref: Ref; title: string }[] }[];
};
type Matrix = { release: Release; topics: number; plannedNodes: number; modules: CoverageModule[] };

const packs = { LINKED: "精确包已登记", UNRESOLVED: "编排引用待核", NOT_LINKED: "尚未登记独立包" };
const emptyStates = new Set<Section["state"]>(["MISSING", "RELATED_UNLINKED", "REUSABLE_OTHER_DOMAIN", "PACK_ONLY"]);
const isApplicableGap = (section: Section) => section.expected && emptyStates.has(section.state);

export function ModuleCompletenessWorkspace({ active }: { active: boolean }) {
  const [params] = useSearchParams();
  const release = params.get("release");
  const path = "/manage/module-completeness" + (release ? "?" + new URLSearchParams({ release }) : "");
  const query = useRead<Matrix>(path, active);
  return <Load state={query}>{report => <MatrixTable report={report} />}</Load>;
}

function MatrixTable({ report }: { report: Matrix }) {
  const [term, setTerm] = useState("");
  const [topic, setTopic] = useState("");
  const [status, setStatus] = useState("");
  const [concern, setConcern] = useState("");
  const [emptyColumn, setEmptyColumn] = useState("");
  const [coreOnly, setCoreOnly] = useState(false);
  const [selected, setSelected] = useState("");
  const detail = useRef<HTMLElement>(null);
  const query = term.trim().toLocaleLowerCase();
  const blankCounts = new Map(report.modules.map(module => [module.key, module.sections.filter(isApplicableGap).length]));
  const modules = report.modules.filter(m => (!topic || topic === m.topic) && (!status || status === m.status)
      && (!concern || m.findings.some(finding => finding.concern === concern
        || concern === "editor" && finding.basis === "EDITOR_REVIEW"))
      && (!emptyColumn || m.sections.some(section => isApplicableGap(section)
        && (emptyColumn === "any" || emptyColumn === section.key)))
      && (!coreOnly || m.coreEmpty >= 2) && (!query || (m.title + " " + m.key).toLocaleLowerCase().includes(query)));
  modules.sort((a, b) => (blankCounts.get(b.key) ?? 0) - (blankCounts.get(a.key) ?? 0) || a.knowledge - b.knowledge);
  const attention = report.modules.filter(module => module.coreEmpty >= 2).length;
  const anyBlank = [...blankCounts.values()].filter(count => count > 0).length;
  const multipleBlanks = [...blankCounts.values()].filter(count => count > 1).length;
  const chosen = modules.find(module => module.key === selected);
  const chosenKey = chosen?.key;
  useEffect(() => {
    if (chosenKey) detail.current?.focus();
  }, [chosenKey]);
  const topics = [...new Map(report.modules.map(module => [module.topic, module.topicTitle])).entries()];
  const link = (m: CoverageModule) => "/map/" + m.topic + "?" + new URLSearchParams({
    module: m.key, release: String(report.release.sequence),
  });

  return <section className="completeness" aria-label="业务模块完整性矩阵">
    <div className="completeness-intro">
      <h2>业务模块完整性矩阵</h2>
      <p>探索发行 {report.release.sequence} · {report.topics} 个专题 · {report.modules.length} 个模块 · {report.plannedNodes} 个待建能力节点</p>
      <p>适用栏目为空的模块 {anyBlank} 个，其中两项及以上 {multipleBlanks} 个。场景、功能、菜单、页面四项中至少两项为空的模块 {attention} 个。</p>
      <p>有 {report.modules.filter(module => module.findings.length).length} 个模块有薄弱项线索或编辑走查记录。展开模块可核对依据。</p>
    </div>
    <div className="completeness-filters">
      <Input aria-label="查找模块" placeholder="模块名称或编码" value={term} onChange={e => setTerm(e.target.value)} allowClear />
      <Select aria-label="按业务专题筛选" value={topic} onChange={setTopic}
        options={[{ value: "", label: "全部专题" }, ...topics.map(([value, label]) => ({ value, label }))]} />
      <Select aria-label="按完整性状态筛选" value={status} onChange={setStatus}
        options={[{ value: "", label: "全部完成度" }, ...Object.entries(statuses).map(([value, label]) => ({ value, label }))]} />
      <Select aria-label="按薄弱项筛选" value={concern} onChange={setConcern}
        options={[{ value: "", label: "全部薄弱项" }, { value: "editor", label: "已有编辑走查" },
          ...Object.entries(concerns).map(([value, label]) => ({ value, label }))]} />
      <Select aria-label="按适用空白栏目筛选" value={emptyColumn} onChange={setEmptyColumn} showSearch optionFilterProp="label"
        options={[{ value: "", label: "所有栏目状态" }, { value: "any", label: "任一适用栏目为空" },
          ...Object.entries(labels).map(([value, label]) => ({ value, label: `${label}为空` }))]} />
      <Button aria-pressed={coreOnly} type={coreOnly ? "primary" : "default"} onClick={() => setCoreOnly(!coreOnly)}>核心多项为空</Button>
    </div>
    <p aria-live="polite">当前显示 {modules.length} 个模块。空栏目可展开核对。</p>
    {modules.length ? <TableScroll label="模块各栏目内容、深度与待建节点">
      <table className="completeness-table">
        <thead><tr>
          <th scope="col">业务模块</th><th scope="col">所属专题</th><th scope="col">完成度</th><th scope="col">深度</th>
          {Object.values(labels).map(label => <th scope="col" key={label}>{label}</th>)}
          <th scope="col">关联待建</th>
        </tr></thead>
        <tbody>{modules.map(module => <tr key={module.key}>
          <th scope="row">
            <div className="completeness-module-title">
              <Link to={link(module)}>{module.title}</Link>
              <Button size="small" aria-label={"核对" + module.title} aria-expanded={selected === module.key}
                aria-controls={selected === module.key ? "module-completeness-detail" : undefined}
                onClick={() => setSelected(current => current === module.key ? "" : module.key)}>核对</Button>
            </div>
          </th><td>{module.topicTitle}</td>
          <td>{statuses[module.status]}</td><td>{module.depth ?? "待走查"}</td>
          {module.sections.map(section => <td key={section.key}>
            <span className="completeness-count" data-state={section.state}
              title={section.note ?? states[section.state]}>{section.state === "NOT_APPLICABLE" ? "不适用"
                : section.state === "UNASSESSED" ? "待核" : section.state === "UNREADABLE" ? "不可读" : section.count}
            </span>
          </td>)}
          <td>{module.plannedRelated}</td>
        </tr>)}</tbody>
      </table>
    </TableScroll> : <Feedback message="当前筛选没有找到模块。" />}
    {chosen && <section className="completeness-detail" aria-label={chosen.title + "栏目核对"}
      id="module-completeness-detail" tabIndex={-1} ref={detail}>
      <h3>{chosen.title}栏目核对</h3>
      <p>{packs[chosen.pack]} · {chosen.unreadableRefs} 项目录引用当前不可读 · 所属领域 {chosen.plannedInDomain} 个待建节点</p>
      {chosen.evidence && <p>可公开追溯的证据支持 E1 陈述 {chosen.evidence.supportedE1} 项、E2 陈述 {chosen.evidence.supportedE2} 项。</p>}
      {chosen.findings.length > 0 && <>
        <h4>薄弱项复查</h4>
        <ul>{chosen.findings.map(finding => <li key={finding.concern}>
          <strong>{concerns[finding.concern]} · {finding.basis === "EDITOR_REVIEW" ? "编辑走查" : "发行线索"}</strong>
          <p>{finding.note}</p>
          {finding.references.length > 0 && <ul>{finding.references.map(candidate =>
            <li key={candidate.ref.id + "@" + candidate.ref.version}>
              <Link to={refLink(candidate.ref, report.release.sequence)}>{candidate.title}</Link>
            </li>)}</ul>}
          <Link to={"/manage/tasks?" + new URLSearchParams({
            title: chosen.title + " · " + concerns[finding.concern],
            note: "R" + report.release.sequence + " · " + chosen.key + "。" + finding.note
              + finding.references.map(candidate => " " + candidate.ref.id + "@" + candidate.ref.version).join(""),
            kind: chosen.coreEmpty >= 2 ? "GAP" : "QUALITY",
          })}>登记{concerns[finding.concern]}任务</Link>
        </li>)}</ul>
      </>}
      <ul>{chosen.sections.filter(section => section.count === 0).map(section => <li key={section.key}>
        <strong>{labels[section.key]} · {states[section.state]}</strong>
        {section.note && <p>{section.note}</p>}
        {section.candidates.length > 0 && <ul>{section.candidates.map(candidate =>
          <li key={candidate.ref.id + "@" + candidate.ref.version}>
            <Link to={refLink(candidate.ref, report.release.sequence)}>{candidate.title}</Link>
          </li>)}</ul>}
      </li>)}</ul>
      {chosen.gaps.length > 0 && <ul>{chosen.gaps.map(gap => <li key={gap}>{gap}</li>)}</ul>}
      <Link to={link(chosen) + "&area=gaps"}>查看模块知识缺口</Link>
    </section>}
  </section>;
}
