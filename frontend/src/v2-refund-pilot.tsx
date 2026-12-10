import { useState, type ReactNode } from "react";
import { Button, Tabs } from "antd";
import { Link, useLocation, useSearchParams } from "react-router";
import { Feedback, Icon, Status, TableScroll } from "./components/presentation";
import { DesignPreview } from "./knowledge";
import type { Detail } from "./v2-reading";
import "./styles/v2-refund-pilot.css";

const fieldLabels: Record<string, string> = {
  task: "核心任务", navigation: "菜单路径", layout: "页面布局", elements: "关键字段与页面元素",
  actions: "操作与反馈", states: "状态说明", permissions: "权限说明", scope: "适用范围",
};

const panels = [
  { key: "business", title: "业务说明", icon: "book" },
  { key: "design", title: "页面设计", icon: "layout" },
  { key: "workflow", title: "状态与流程", icon: "branch" },
  { key: "access", title: "权限与导航", icon: "lock" },
  { key: "development", title: "开发视图", icon: "code" },
] as const;

function firstSentence(text?: string) {
  // 概览只取原文首句，政策条件和完整原文在对应章节继续可读。
  return text?.split(/(?<=[。！？；])|\n/)[0]?.trim();
}

function Section({ title, icon, children }: { title: string; icon?: string; children: ReactNode }) {
  return <section className="refund-section">
    <h3>{icon && <Icon name={icon} size={20} />}{title}</h3>
    {children}
  </section>;
}

function StateTag({ code, children }: { code: string; children: ReactNode }) {
  const tone = code === "unknown" ? "pending" : code === "released" ? "success" : "";
  return <span className={`refund-state ${tone}`}>{children}</span>;
}

export function RefundPilot({ entry, settings, revision, evidence, history, media, related, origin }: {
  entry: Detail;
  settings: ReactNode;
  revision: ReactNode;
  evidence: ReactNode;
  history: ReactNode;
  media: ReactNode;
  related: ReactNode;
  origin: ReactNode;
}) {
  const [params, setParams] = useSearchParams();
  const [copy, setCopy] = useState("");
  const { state: originState } = useLocation();
  const selected = panels.find(({ key }) => key === params.get("tab")) ?? panels[0];
  const { sequence, version, knowledgeId } = entry.reference;
  const { sections, designExample: sample, scope } = entry;
  const path = sections.navigation?.split(/\s+[/／>]\s+/).filter(Boolean) ?? [];
  const states = sample?.states ?? [];
  const actions = sample?.actions ?? [];
  const facts = [
    scope && { title: "适用范围", icon: "box", body: firstSentence(scope) },
    sections.task && { title: "核心任务", icon: "list", body: firstSentence(sections.task) },
    path.length > 1 && { title: "所属菜单", icon: "layout", body: path.at(-2) },
    states.length > 0 && { title: "关键状态", icon: "branch", body: <span className="refund-states">
      {states.map(({ key, label }) => <StateTag key={key} code={key}>{label}</StateTag>)}
    </span> },
    sections.permissions && { title: "访问权限", icon: "lock", body: firstSentence(sections.permissions) },
  ].filter((fact) => typeof fact === "object");

  function tabSearch(key: string) {
    const next = new URLSearchParams(params);
    if (key === "business") next.delete("tab");
    else next.set("tab", key);
    return next;
  }

  function reveal(key: string) {
    setParams(tabSearch(key), { preventScrollReset: true, state: originState });
  }

  function bodyField(key: string, icon?: string) {
    if (!sections[key]) return null;
    const reference = entry.inherited[key];
    const sourceQuery = reference && new URLSearchParams({ release: String(reference.sequence), purpose: entry.purpose });
    return <Section title={fieldLabels[key] ?? "补充说明"} icon={icon}>
      <p>{sections[key]}</p>
      {reference && <Link to={`/knowledge/${encodeURIComponent(reference.knowledgeId)}/${reference.version}?${sourceQuery}`}>查看继承来源</Link>}
    </Section>;
  }

  async function copyLink() {
    try {
      const url = new URL(window.location.href);
      url.searchParams.delete("representation");
      await navigator.clipboard.writeText(url.href);
      setCopy("已复制链接");
    } catch {
      setCopy("复制失败，可从地址栏复制。");
    }
  }

  const content = {
    business: <>
      {scope ? <Section title="适用范围" icon="box"><p>{scope}</p></Section> : bodyField("scope", "box")}
      {bodyField("task", "list")}
      {!!actions.length && <Section title="典型使用场景" icon="people">
        <ul className="refund-scenarios">{actions.map(({ key, label, precondition, onSuccess }) => <li key={key}>
          <strong>{label}</strong>{precondition && <p>{precondition}{onSuccess ? `，${onSuccess}。` : "。"}</p>}
        </li>)}</ul>
      </Section>}
      {Object.keys(sections).filter((key) => !Object.hasOwn(fieldLabels, key)).map((key) =>
        <div key={key}>{bodyField(key)}</div>)}
    </>,
    design: <>
      {sample && <DesignPreview sample={sample} title={entry.title} release={sequence} purpose={entry.purpose} />}
      {bodyField("layout", "layout")}
      {bodyField("elements", "list")}
      {media}
    </>,
    workflow: <>
      {!!states.length && <Section title="状态与恢复方式" icon="branch">
        <TableScroll label="退款状态与恢复方式"><table className="workspace-table">
          <thead><tr><th scope="col">状态</th><th scope="col">业务含义</th><th scope="col">恢复方式</th></tr></thead>
          <tbody>{states.map(({ key, label, message, recovery }) => <tr key={key}>
            <th scope="row"><StateTag code={key}>{label}</StateTag></th><td>{message}</td><td>{recovery || "—"}</td>
          </tr>)}</tbody>
        </table></TableScroll>
      </Section>}
      {!!actions.length && <Section title="操作条件与结果" icon="list">
        <TableScroll label="退款操作条件与结果"><table className="workspace-table">
          <thead><tr><th scope="col">业务操作</th><th scope="col">适用条件</th><th scope="col">完成反馈</th></tr></thead>
          <tbody>{actions.map(({ key, label, precondition, onSuccess }) => <tr key={key}>
            <th scope="row">{label}</th><td>{precondition || "—"}</td><td>{onSuccess || "—"}</td>
          </tr>)}</tbody>
        </table></TableScroll>
      </Section>}
      {bodyField("states", "branch")}
      {bodyField("actions", "list")}
    </>,
    access: <>
      {path.length > 1 ? <Section title="菜单路径" icon="layout">
        <ol className="refund-menu-path">{path.map((part, i) => <li key={i}>
          {i > 0 && <Icon name="chevron" size={14} />}{part}
        </li>)}</ol>
      </Section> : bodyField("navigation", "layout")}
      {bodyField("permissions", "lock")}
    </>,
    development: <>
      <Section title="精确引用" icon="code">
        <p><code>{knowledgeId}@{version}</code> · 参考空间 · 探索发行 R{sequence}</p>
        {entry.lifecycle && <div className="refund-lifecycle"><Status value={entry.lifecycle} /></div>}
        {settings}
        <details className="refund-raw"><summary>查看当前可读原始字段</summary>
          <pre>{JSON.stringify(sections, null, 2)}</pre>
        </details>
      </Section>
      {evidence}
      {history}
    </>,
  };

  return <div className="refund-pilot">
    <nav className="refund-breadcrumb" aria-label="当前位置">
      <Link to="/" aria-label="首页"><Icon name="home" size={17} /></Link><Icon name="chevron" size={14} />
      {origin}
      {path.map((part, i) => <span key={i}><Icon name="chevron" size={14} />{part}</span>)}
    </nav>
    <header className="refund-heading">
      <div>
        <div className="refund-title"><h1>{entry.title}</h1>
          <div className="refund-badges"><span className="refund-release">R{sequence} · v{version}</span>
            <span className="refund-kind">页面规范</span><Status value="CANDIDATE" />
          </div>
        </div>
        <p>{entry.summary}</p>
      </div>
      <div className="refund-toolbar">
        <Button onClick={copyLink} icon={<Icon name="link" size={16} />}>复制链接</Button>
        {revision}
        {copy && <span className="refund-copy-note" role="status">{copy}</span>}
      </div>
    </header>
    {entry.partial && <Feedback message="部分继承内容当前不可读取。" />}
    {facts.length > 0 && <section className="refund-overview" aria-labelledby="refund-overview-title">
      <span className="refund-overview-icon"><Icon name="window" size={34} /></span>
      <div>
        <h2 id="refund-overview-title">知识概览</h2>
        <dl className="refund-facts">{facts.map(({ title, icon, body }) => <div key={title}>
          <dt><Icon name={icon} size={19} />{title}</dt><dd>{body}</dd>
        </div>)}</dl>
      </div>
    </section>}
    <div className="refund-reading">
      <nav className="refund-compact-tabs" aria-label="知识阅读栏目">
        {panels.map(({ key, title, icon }) => <Link key={key} to={{ search: tabSearch(key).toString() }}
          state={originState} preventScrollReset aria-current={selected.key === key ? "location" : undefined}>
          <Icon name={icon} size={17} />{title}
        </Link>)}
      </nav>
      <Tabs className="refund-tabs" activeKey={selected.key} onChange={reveal} destroyOnHidden items={panels.map(({ key, title, icon }) => ({
      key,
      label: <span><Icon name={icon} size={20} />{title}</span>,
      children: <div className="refund-body">
        <article className="refund-document" aria-label={title}>
          <h2>{title}</h2>
          {content[key]}
        </article>
        <aside className="refund-aside" aria-label="关键业务信息">
          <h2>关键业务信息</h2>
          {!!path.length && <div className="refund-aside-group">
            <h3><Icon name="box" size={18} />业务归属</h3>
            <p>{path[0]}</p>
          </div>}
          {!!sample?.fields?.length && <div className="refund-aside-group">
            <h3><Icon name="list" size={18} />页面关注对象</h3>
            <ul>{sample.fields.map(({ key: id, label }) => <li key={id}>{label}</li>)}</ul>
          </div>}
          {!!actions.length && <div className="refund-aside-group">
            <h3><Icon name="branch" size={18} />主要操作</h3>
            <ul>{actions.map(({ key: id, label }) => <li key={id}>{label}</li>)}</ul>
          </div>}
          {related && <div className="refund-aside-group">
            <h3><Icon name="link" size={18} />关联知识</h3>
            {related}
          </div>}
          <div className="refund-aside-group">
            <h3><Icon name="book" size={18} />来源与版本</h3>
            <button className="refund-aside-link" type="button" onClick={() => reveal("development")}>核对证据与历史 <Icon name="arrow" size={16} /></button>
          </div>
        </aside>
      </div>,
      }))} />
    </div>
  </div>;
}
