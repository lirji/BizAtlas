import { useState, type ReactNode } from "react";
import { Button, Tabs } from "antd";
import { Link, useLocation, useSearchParams } from "react-router";
import { Feedback, Icon, Status } from "./components/presentation";
import { KnowledgeSection, type ReadingFact, type ReadingPanel } from "./components/knowledge-reading";
import { TYPE } from "./explore";
import type { Detail } from "./v2-reading";
import "./styles/v2-knowledge-reader.css";

const developer = { key: "development", title: "开发视图", icon: "code" };

export function KnowledgeReader({ entry, panels, facts, keyInfo = [], path = [], icon = "book", settings,
  revision, ask, evidence, history, related, origin }: {
  entry: Detail;
  panels: ReadingPanel[];
  facts: ReadingFact[];
  keyInfo?: ReadingFact[];
  path?: string[];
  icon?: string;
  settings: ReactNode;
  revision: ReactNode;
  ask: ReactNode;
  evidence: ReactNode;
  history: ReactNode;
  related: ReactNode;
  origin: ReactNode;
}) {
  const [params, setParams] = useSearchParams();
  const { state } = useLocation();
  const [copy, setCopy] = useState("");
  const { sequence, version, knowledgeId } = entry.reference;
  const formal = entry.purpose === "SYSTEM_PLAN" || entry.purpose === "FORMAL_REVIEW";
  const workspace = formal ? "正式发行" : "探索发行";
  const development: ReadingPanel = { ...developer, content: <>
    <KnowledgeSection title="精确引用" icon="code">
      <p><code>{knowledgeId}@{version}</code> · 参考空间 · {workspace} R{sequence}</p>
      {entry.lifecycle && <div className="knowledge-reader-lifecycle"><Status value={entry.lifecycle} /></div>}
      {settings}
      <details className="knowledge-reader-raw"><summary>查看当前可读原始字段</summary>
        <pre>{JSON.stringify(entry.sections, null, 2)}</pre>
      </details>
    </KnowledgeSection>
    {evidence}
    {history}
  </> };
  const tabs = [...panels, development];
  const selected = tabs.find(({ key }) => key === params.get("tab")) ?? tabs[0];

  function tabSearch(key: string) {
    const next = new URLSearchParams(params);
    if (key === tabs[0].key) next.delete("tab");
    else next.set("tab", key);
    return next;
  }

  function reveal(key: string) {
    setParams(tabSearch(key), { preventScrollReset: true, state });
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

  return <div className="v2-knowledge-reader">
    <nav className="knowledge-reader-breadcrumb" aria-label="当前位置">
      <Link to="/" aria-label="首页"><Icon name="home" size={17} /></Link><Icon name="chevron" size={14} />
      {origin}
      {path.map((part, index) => <span key={index}><Icon name="chevron" size={14} />{part}</span>)}
    </nav>
    <header className="knowledge-reader-heading">
      <div>
        <div className="knowledge-reader-title"><h1>{entry.title}</h1>
          <div className="knowledge-reader-badges">
            <span className="knowledge-reader-release">R{sequence} · v{version}</span>
            <span className="knowledge-reader-kind">{entry.type === "UX_PATTERN" ? "页面规范" : TYPE[entry.type] ?? "知识"}</span>
            {formal ? <Status value="PUBLISHED" /> : <Status value="CANDIDATE" />}
          </div>
        </div>
        {entry.summary && <p>{entry.summary}</p>}
      </div>
      <div className="knowledge-reader-toolbar">
        <Button onClick={copyLink} icon={<Icon name="link" size={16} />}>复制链接</Button>
        {ask}
        {revision}
        {copy && <span className="knowledge-reader-copy-note" role="status">{copy}</span>}
      </div>
    </header>
    {entry.partial && <Feedback message="部分继承内容当前不可读取。" />}
    {facts.length > 0 && <section className="knowledge-reader-overview" aria-labelledby="knowledge-overview-title">
      <span className="knowledge-reader-overview-icon"><Icon name={icon} size={34} /></span>
      <div>
        <h2 id="knowledge-overview-title">知识概览</h2>
        <dl className={`knowledge-reader-facts${facts.length < 4 ? " is-compact" : ""}`}>
          {facts.map(({ title, icon, body }) => <div key={title}>
            <dt><Icon name={icon} size={19} />{title}</dt><dd>{body}</dd>
          </div>)}
        </dl>
      </div>
    </section>}
    <div className="knowledge-reader-reading">
      <nav className="knowledge-reader-compact-tabs" aria-label="知识阅读栏目">
        {tabs.map(({ key, title, icon }) => <Link key={key} to={{ search: tabSearch(key).toString() }}
          state={state} preventScrollReset aria-current={selected.key === key ? "location" : undefined}>
          <Icon name={icon} size={17} />{title}
        </Link>)}
      </nav>
      <Tabs className="knowledge-reader-tabs" activeKey={selected.key} onChange={reveal} destroyOnHidden
        items={tabs.map(({ key, title, icon, content }) => ({
          key,
          label: <span><Icon name={icon} size={20} />{title}</span>,
          children: <div className="knowledge-reader-body">
            <article className="knowledge-reader-document" aria-label={title}>
              <h2>{title}</h2>{content}
            </article>
            <aside className="knowledge-reader-aside" aria-label="关键业务信息">
              <h2>关键业务信息</h2>
              {keyInfo.map(({ title, icon, body }) => <div key={title} className="knowledge-reader-aside-group">
                <h3><Icon name={icon} size={18} />{title}</h3>{body}
              </div>)}
              {related && <div className="knowledge-reader-aside-group">
                <h3><Icon name="link" size={18} />关联知识</h3>{related}
              </div>}
              <div className="knowledge-reader-aside-group">
                <h3><Icon name="book" size={18} />来源与版本</h3>
                <Link className="knowledge-reader-aside-link" to={{ search: tabSearch(developer.key).toString() }}
                  state={state} preventScrollReset>核对证据与历史 <Icon name="arrow" size={16} /></Link>
              </div>
            </aside>
          </div>,
        }))} />
    </div>
  </div>;
}
