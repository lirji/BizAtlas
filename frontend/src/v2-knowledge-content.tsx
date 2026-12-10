import type { ReactNode } from "react";
import { Link } from "react-router";
import { KnowledgeSection, firstSentence, type ReadingFact } from "./components/knowledge-reading";
import { Feedback, TableScroll } from "./components/presentation";
import { knowledgeFieldLabel, type KnowledgePanel } from "./v2-knowledge-presentation";
import type { Detail } from "./v2-reading";

export function knowledgeFieldSource(entry: Detail, key: string) {
  const source = entry.inherited[key];
  if (!source) return null;
  const params = new URLSearchParams({ release: String(source.sequence), purpose: entry.purpose });
  return <Link to={`/knowledge/${encodeURIComponent(source.knowledgeId)}/${source.version}?${params}`}>查看继承来源</Link>;
}

export function KnowledgeField({ entry, name, icon, children }: {
  entry: Detail; name: string; icon?: string; children?: ReactNode;
}) {
  const text = name === "scope" ? entry.scope || entry.sections.scope : entry.sections[name];
  if (!text && !children) return null;
  return <KnowledgeSection title={knowledgeFieldLabel(name)} icon={icon}>
    {children ?? <p>{text}</p>}
    {knowledgeFieldSource(entry, name)}
  </KnowledgeSection>;
}

export function knowledgeFacts(entry: Detail, main: KnowledgePanel): ReadingFact[] {
  const scope = firstSentence(entry.scope || entry.sections.scope);
  return [
    ...(scope ? [{ title: "适用范围", icon: "box", body: scope }] : []),
    ...main.fields.filter((key) => key !== "scope" && !!entry.sections[key]).slice(0, 2)
      .map((key) => ({ title: knowledgeFieldLabel(key), icon: main.icon, body: firstSentence(entry.sections[key]) })),
  ];
}

function TypedFields({ panel, entry, fields }: { panel: KnowledgePanel; entry: Detail; fields: string[] }) {
  const mainFields = fields.filter((name) => entry.sections[name]);
  const field = (name: string) => <KnowledgeField key={name} entry={entry} name={name} />;
  const value = (key: string) => <>{entry.sections[key]}{knowledgeFieldSource(entry, key)}</>;
  const [subject, rule, ...exceptions] = fields;
  if (panel.layout === "decision" && entry.sections[subject] && entry.sections[rule]) {
    return <>
      <KnowledgeSection title={entry.type === "ACCESS_PATTERN" ? "授权条件" : "判断条件与结果"}>
        <TableScroll label={entry.type === "ACCESS_PATTERN" ? "角色与操作授权" : "业务规则决策表"}>
          <table className="workspace-table">
            <thead><tr><th scope="col">{knowledgeFieldLabel(subject)}</th><th scope="col">{knowledgeFieldLabel(rule)}</th></tr></thead>
            <tbody><tr><td>{value(subject)}</td><td>{value(rule)}</td></tr></tbody>
          </table>
        </TableScroll>
      </KnowledgeSection>
      {exceptions.map(field)}
    </>;
  }
  if (!mainFields.length) return null;
  if (panel.layout === "definition" || panel.layout === "model") {
    return <dl className="knowledge-reader-dictionary">
      {mainFields.map((key) => <div key={key}>
        <dt>{knowledgeFieldLabel(key)}</dt><dd>{value(key)}</dd>
      </div>)}
    </dl>;
  }
  return mainFields.map((name) => {
    const text = entry.sections[name];
    // 只用明确的箭头拆分步骤，普通过程描述保持原句。
    const steps = panel.layout === "steps" && ["path", "behavior", "steps"].includes(name)
      ? text.split(/\s*→\s*/).filter(Boolean) : [];
    const highlighted = (panel.layout === "check" && name === "assertions")
      || (panel.layout === "case" && name === "observation");
    return <KnowledgeField key={name} name={name} entry={entry}>
      {steps.length > 1 ? <ol className="knowledge-reader-items">{steps.map((step, index) => <li key={index}>{step}</li>)}</ol>
        : highlighted ? <div className="knowledge-reader-passage"><p>{text}</p></div> : undefined}
    </KnowledgeField>;
  });
}

export function TypedKnowledgeContent({ entry, panel, flow, media }: {
  entry: Detail; panel: KnowledgePanel; flow?: ReactNode; media?: ReactNode;
}) {
  const primary = panel.fields.filter((key) => key !== "scope" && (!flow || (key !== "steps" && key !== "branches")));
  const others = Object.keys(entry.sections).filter((key) => key !== "scope" && !panel.fields.includes(key));
  const { sequence } = entry.reference;
  const children = entry.type === "CAPABILITY" ? entry.relations.filter(({ type, outgoing }) =>
    (type === "CONTAINS" && outgoing) || (type === "PART_OF" && !outgoing)) : [];
  const readable = entry.scope || Object.values(entry.sections).some(Boolean) || flow || media;
  return <>
    <KnowledgeField entry={entry} name="scope" icon="box" />
    <TypedFields panel={panel} fields={primary} entry={entry} />
    {flow && <KnowledgeSection title="流程步骤与异常处理" icon="branch">{flow}
      {knowledgeFieldSource(entry, "steps")}{knowledgeFieldSource(entry, "branches")}
    </KnowledgeSection>}
    {others.map((name) => <KnowledgeField key={name} entry={entry} name={name} />)}
    {children.length > 0 && <KnowledgeSection title="下级能力" icon="branch">
      <ul className="knowledge-reader-items">{children.map(({ id, version, title, type }) =>
        <li key={`${id}@${version}:${type}`}>
          <Link to={`/knowledge/${encodeURIComponent(id)}/${version}?${new URLSearchParams({ release: String(sequence), purpose: entry.purpose })}`}>{title}</Link>
        </li>)}</ul>
    </KnowledgeSection>}
    {media}
    {!readable && <Feedback message="当前版本暂无可阅读的正文内容。" />}
  </>;
}
