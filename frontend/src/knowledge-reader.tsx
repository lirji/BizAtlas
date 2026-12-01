import { useState, type ReactNode } from "react";
import { Segmented } from "antd";
import type { Detail, KnowledgeReading, Section } from "./contracts";
import { TableScroll } from "./components/presentation";
import { FlowArticle } from "./map-workspaces";
import { HybridBillingCalculator } from "./knowledge-billing-example";

const AUDIENCES = {
  operations: "运营",
  product: "产品",
  engineering: "研发",
} as const;
type Audience = keyof typeof AUDIENCES;
const audienceKeys: Audience[] = ["operations", "product", "engineering"];

function CaseComparison({ comparison }: { comparison: NonNullable<KnowledgeReading["example"]["comparison"]> }) {
  const [index, setIndex] = useState(0);
  const { title, unit, columns, rows } = comparison;
  const active = rows[index];
  return (
    <figure className="reader-comparison">
      <figcaption>{title} · 模拟数据</figcaption>
      <Segmented aria-label={title} value={index} onChange={setIndex}
        options={rows.map((row, value) => ({ label: row.label, value }))} />
      <div aria-live="polite">
        <dl className="reader-comparison-values">
          {columns.map((column, position) => <div key={column}>
            <dt>{column}</dt><dd>{active.values[position].toLocaleString("zh-CN")} {unit}</dd>
          </div>)}
        </dl>
        <p>{active.explanation}</p>
      </div>
      <details>
        <summary>对照全部阶段</summary>
        <TableScroll label={title + "各阶段"}>
          <table className="reader-decision">
            <thead><tr><th scope="col">阶段（{unit}）</th>{columns.map((column) => <th key={column} scope="col">{column}</th>)}</tr></thead>
            <tbody>{rows.map((row) => <tr key={row.label}><th scope="row">{row.label}</th>
              {row.values.map((value, position) => <td key={columns[position]}>{value.toLocaleString("zh-CN")}</td>)}</tr>)}</tbody>
          </table>
        </TableScroll>
      </details>
    </figure>
  );
}

export function ReadingGuide({ reading, detail }: { reading: KnowledgeReading; detail: Detail }) {
  const [audience, setAudience] = useState<Audience | "all">("all");
  const [imageFailed, setImageFailed] = useState(false);
  const { example } = reading;
  const maximum = Math.max(1, ...(example.funnel?.map((stage) => stage.value) || []));
  const { ref } = detail.summary;
  const assetParams = new URLSearchParams({
    workspace: ref.workspace,
    release: String(detail.release.sequence),
    purpose: detail.release.channel === "FORMAL" ? "FORMAL_REVIEW" : "EXPLORATION",
  });
  const illustrationUrl = `/api/v1/knowledge/${encodeURIComponent(ref.id)}/versions/${ref.version}/illustration?${assetParams}`;
  return (
    <>
      <section id="reading" className="article-section reader-intro">
        <h2>一分钟读懂</h2>
        <p>{reading.brief}</p>
        {reading.routes && <div className="reader-route-grid">{reading.routes.map((route) => (
          <div key={route.title}><strong>{route.title}</strong><p>{route.description}</p></div>
        ))}</div>}
        <details className="preview-section">
          <summary>读懂本文术语</summary>
          <dl className="reader-terms">{reading.terms.map(({ term, meaning }) => (
            <div key={term}><dt>{term}</dt><dd>{meaning}</dd></div>
          ))}</dl>
        </details>
      </section>
      <section id="audiences" className="article-section reader-audiences">
        <div className="section-head">
          <h2>按角色阅读</h2>
          <Segmented aria-label="阅读角色" value={audience} onChange={setAudience} options={[
            { label: "综合", value: "all" }, ...audienceKeys.map((value) => ({ label: AUDIENCES[value], value })),
          ]} />
        </div>
        {(audience === "all" ? audienceKeys : [audience]).map((role) => (
          <div className="reader-role" key={role}>
            <h3>{AUDIENCES[role]}视角</h3>
            <dl className="reader-terms">
              {reading.audiences[role].map(({ title, text }) => (
                <div key={title}><dt>{title}</dt><dd>{text}</dd></div>
              ))}
            </dl>
          </div>
        ))}
      </section>
      <section id="example" className="article-section reader-case">
        <span className="reader-example-label">模拟案例</span>
        <h2>{example.title}</h2>
        <p>{example.setup}</p>
        <ol>{example.steps.map((step) => <li key={step}>{step}</li>)}</ol>
        <p><strong>处理结果</strong>　{example.outcome}</p>
        {example.illustration && <figure className="reader-illustration">
          <figcaption>{example.illustration.title} · 原创示意</figcaption>
          {imageFailed ? <p role="status">图片暂时无法读取，可继续查看下列业务标注。</p> :
            <a href={illustrationUrl} target="_blank" rel="noreferrer" aria-label={`查看大图 · ${example.illustration.title}`}>
              <img src={illustrationUrl} alt={example.illustration.alt} loading="lazy" onError={() => setImageFailed(true)} />
            </a>}
          <dl className="reader-terms">{example.illustration.annotations.map(({ label, text }) => (
            <div key={label}><dt>{label}</dt><dd>{text}</dd></div>
          ))}</dl>
          <p className="muted">{example.illustration.scope}</p>
        </figure>}
        {example.comparison && <CaseComparison comparison={example.comparison} />}
        {example.hybridBilling && (
          <HybridBillingCalculator key={JSON.stringify(example.hybridBilling)} example={example.hybridBilling} />
        )}
        {example.funnel && <figure className="reader-funnel">
          <figcaption>转化漏斗 · 模拟数据</figcaption>
          <ol>{example.funnel.map(({ label, value }) => (
            <li key={label}>
              <span>{label}</span><strong>{value.toLocaleString("zh-CN")}</strong>
              <meter aria-label={label} min={0} max={maximum} value={value} />
            </li>
          ))}</ol>
        </figure>}
        <p className="muted">{example.condition}</p>
      </section>
    </>
  );
}

type Layout = "overview" | "steps" | "decision" | "fields" | "metric" | "model" | "case";
export const TEMPLATES: Record<string, { title: string; layout: Layout; fields: Record<string, string> }> = {
  CAPABILITY: { title: "能力目标与边界", layout: "overview", fields: { outcome: "解决的问题与产出", boundary: "职责与业务边界" } },
  SCENARIO: { title: "业务情境与处理过程", layout: "steps", fields: { actorTrigger: "谁遇到什么情况", path: "处理过程", outcome: "完成标准" } },
  FUNCTION: { title: "功能操作与结果", layout: "steps", fields: { inputs: "操作前准备", behavior: "系统处理", outcome: "操作结果" } },
  RULE: { title: "业务判断与边界", layout: "decision", fields: { condition: "什么时候适用", decision: "怎样判断和处理", counterexample: "反例与边界" } },
  FLOW: { title: "业务流程与协作", layout: "steps", fields: { startEnd: "流程起止", steps: "执行步骤", branches: "异常与补偿" } },
  UX_PATTERN: { title: "页面规范与继承", layout: "fields", fields: { task: "页面目标", navigation: "菜单与导航", layout: "页面布局", elements: "字段与查询条件", actions: "操作与反馈", states: "页面状态", permissions: "操作权限" } },
  METRIC: { title: "指标口径", layout: "metric", fields: { calculation: "计算方式", population: "统计对象", exclusions: "排除条件与限制" } },
  DOMAIN_MODEL: { title: "业务对象与约束", layout: "model", fields: { entities: "核心业务对象", identity: "对象如何识别", invariants: "必须满足的业务约束" } },
  ACCESS_PATTERN: { title: "角色与操作权限", layout: "decision", fields: { subjects: "使用角色与数据范围", policy: "允许的操作与条件", denials: "拒绝与例外处理" } },
  TECHNIQUE: { title: "技术方案与取舍", layout: "overview", fields: { fit: "适用条件", mechanism: "实现思路", tradeoff: "代价与取舍" } },
  CHECK: { title: "验收检查清单", layout: "steps", fields: { setup: "准备条件", action: "复现动作", assertions: "预期与检查结果" } },
  CASE: { title: "案例背景与观察", layout: "case", fields: { context: "背景与问题", observation: "观察与处理", limits: "适用限制" } },
};

export function readingTitle(type: string) {
  return TEMPLATES[type]?.title || "知识正文";
}

export function TypeReading({ detail, renderSection }: {
  detail: Detail;
  renderSection: (section: Section) => ReactNode;
}) {
  const [step, setStep] = useState(0);
  const [display, setDisplay] = useState<string | null>(null);
  const template = TEMPLATES[detail.summary.type];
  if (detail.representation === "RAW" || !template) {
    return <div className="sections">{detail.sections.filter(({ key }) => key !== "level").map(renderSection)}</div>;
  }
  if (detail.summary.type === "FLOW") {
    return <>
      {detail.sections.filter(({ key }) => key === "startEnd").map((s) => renderSection({ ...s, label: template.fields[s.key]! }))}
      <FlowArticle detail={detail} spec={detail.flowView} selectedIndex={step} setStep={setStep} display={display} setDisplay={setDisplay} embedded />
    </>;
  }
  const sections = Object.entries(template.fields).flatMap(([key, label]) => {
    const section = detail.sections.find((item) => item.key === key);
    return section ? [{ ...section, label }] : [];
  });
  if (detail.designExample?.prototype) {
    const outline = new Set(["task", "navigation", "layout", "permissions"]);
    return <>
      <div className="reader-prototype-outline">
        {sections.filter((section) => outline.has(section.key)).map(renderSection)}
      </div>
      <details className="preview-section">
        <summary>查看发行正文中的字段、操作与状态</summary>
        <div className="sections">{sections.filter((section) => !outline.has(section.key)).map(renderSection)}</div>
      </details>
    </>;
  }
  if (template.layout === "decision" && sections.every((s) => s.format === "TEXT" && s.provenance.kind === "OWN")) {
    return <table className="reader-decision"><thead><tr><th scope="col">判断维度</th><th scope="col">参考内容</th></tr></thead>
      <tbody>{sections.map(({ key, label, text }) => <tr key={key}><th scope="row">{label}</th><td>{text}</td></tr>)}</tbody>
    </table>;
  }
  if (template.layout === "steps") {
    return <ol className="reader-sequence">{sections.map((s) => <li key={s.key}>{renderSection(s)}</li>)}</ol>;
  }
  return <div className={`sections reader-template reader-${template.layout}`}>{sections.map(renderSection)}</div>;
}
