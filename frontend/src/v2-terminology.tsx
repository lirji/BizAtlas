import { useEffect, useState } from "react";
import { Button, Input, Space } from "antd";
import { Link, useNavigate, useParams, useSearchParams } from "react-router";
import { Breadcrumb, Feedback, Icon, PageHeader } from "./components/presentation";
import { ReadResult, useReading } from "./v2-reading-request";

type Term = {
  code: string;
  label: string;
  definition: string;
  domain: string | null;
  domainTitle: string | null;
  aliases: string[];
  related: { id: string; version: number; title: string }[];
};
type TermPage = { sequence: number; items: Term[] };
type TermDetail = { sequence: number; term: Term };
type Directory = { sequence: number };

function termLink(sequence: number, query = "", code?: string) {
  const params = new URLSearchParams({ release: String(sequence) });
  if (query) params.set("q", query);
  return `/terms${code ? "/" + encodeURIComponent(code) : ""}?${params}`;
}

function useTermList(sequence: number, query: string, enabled = true, mentions = false) {
  const params = new URLSearchParams({ q: query });
  if (mentions) params.set("mentions", "true");
  return useReading<TermPage>(`/releases/${sequence}/terms?${params}`, enabled);
}

export function SearchTerminologyMatches({ query, sequence, domain }: { query: string; sequence: number; domain?: string }) {
  const { data } = useTermList(sequence, query, Boolean(query), true);
  const terms = data?.items.filter((term) => !domain || term.domain === domain);
  if (!data || !terms?.length) return null;
  return <section className="workspace-panel" aria-label="匹配术语">
    <h2>匹配术语</h2>
    <ul className="v2-reading-list">{terms.map((term) => <li key={term.code}>
      <Link to={termLink(data.sequence, query, term.code)}>{term.label}</Link>
      {term.definition && <p>{term.definition}</p>}
      {term.related.length > 0 && <ul>{term.related.slice(0, 3).map(({ id, version, title }) => (
        <li key={id + "@" + version}>
          <Link to={`/knowledge/${encodeURIComponent(id)}/${version}?release=${data.sequence}`}>{title}</Link>
        </li>
      ))}</ul>}
    </li>)}</ul>
  </section>;
}

export function PublishedTerminology() {
  const { code } = useParams();
  const [params] = useSearchParams();
  const release = params.get("release");
  const query = params.get("q")?.trim() || "";
  const directory = useReading<Directory>(`/maps/atlas${release ? "?release=" + encodeURIComponent(release) : ""}`);
  return <div className="workspace-stack">
    <Breadcrumb current="业务术语" parents={[{ label: "业务百科", to: "/library" }]} />
    <PageHeader title="业务术语" />
    <ReadResult state={directory}>{({ sequence }) =>
      <TerminologyWorkspace sequence={sequence} query={query} code={code} />}</ReadResult>
  </div>;
}

function TerminologyWorkspace({ sequence, query, code }: { sequence: number; query: string; code?: string }) {
  const navigate = useNavigate();
  const [text, setText] = useState(query);
  const list = useTermList(sequence, query);
  useEffect(() => setText(query), [query]);
  return <>
    <form role="search" className="term-search" onSubmit={(event) => {
      event.preventDefault();
      navigate(termLink(sequence, text.trim()));
    }}>
      <Space.Compact block>
        <Input aria-label="搜索术语" placeholder="输入 SKU、CTR 或中文术语" maxLength={200} allowClear
          value={text} onChange={(event) => setText(event.target.value)} />
        <Button type="primary" htmlType="submit">搜索</Button>
      </Space.Compact>
    </form>
    <div className="terms-layout">
      <ReadResult state={list} errors={{ 400: "请核对术语查询条件。" }}>{(data) =>
        <aside className="sidebar-panel terminology" aria-label="词条列表">
          <h2>词条</h2>
          {data.items.map((term) => <Link key={term.code} className={code === term.code ? "is-selected" : ""}
            aria-current={code === term.code ? "page" : undefined}
            to={termLink(data.sequence, query, term.code)}>{term.label}</Link>)}
          {!data.items.length && <p>未找到匹配词条。</p>}
        </aside>}</ReadResult>
      {code ? <TerminologyArticle sequence={sequence} code={code} /> : <Feedback message="从词条列表选择一个术语。" />}
    </div>
  </>;
}

function TerminologyArticle({ sequence, code }: { sequence: number; code: string }) {
  const state = useReading<TermDetail>(`/releases/${sequence}/terms/${encodeURIComponent(code)}`);
  return <ReadResult state={state} errors={{ 404: "此发行没有这个词条。" }}>{({ term, sequence: selected }) =>
    <article className="term-article">
      <h2>{term.label}</h2>
      <p>{term.definition}</p>
      {!!term.aliases.length && <div className="chips" aria-label="别名">
        {term.aliases.map((alias) => <span key={alias}>{alias}</span>)}
      </div>}
      {term.domain && term.domainTitle && <Link className="text-link"
        to={`/domains/${encodeURIComponent(term.domain)}?release=${selected}`}>
        {term.domainTitle} <Icon name="arrow" size={15} />
      </Link>}
      <h3>关联知识</h3>
      {term.related.length ? <div className="side-links">{term.related.map(({ id, version, title }) =>
        <Link key={`${id}@${version}`} to={`/knowledge/${encodeURIComponent(id)}/${version}?release=${selected}`}>
          {title} <Icon name="chevron" size={15} />
        </Link>)}</div> : <p>此发行暂无可读的关联知识。</p>}
    </article>}</ReadResult>;
}
