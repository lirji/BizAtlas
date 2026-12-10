import { useEffect, useRef, useState } from "react";
import { Button, Input, Space } from "antd";
import { Link, useLocation, useNavigate, useParams, useSearchParams } from "react-router";
import { Breadcrumb, Feedback, Icon, PageHeader } from "./components/presentation";
import { ReadResult, useReading } from "./v2-reading-request";
import "./styles/v2-search-visual.css";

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

function RelatedKnowledge({ items, sequence }: { items: Term["related"]; sequence: number }) {
  return <ul className="v2-term-related">{items.map(({ id, version, title }) => <li key={`${id}@${version}`}>
    <Link to={`/knowledge/${encodeURIComponent(id)}/${version}?release=${sequence}`}>
      {title} <Icon name="chevron" size={15} />
    </Link>
  </li>)}</ul>;
}

export function SearchTerminologyMatches({ query, sequence, domains }: { query: string; sequence: number; domains?: string[] }) {
  const { data, isFetching, isError } = useTermList(sequence, query, Boolean(query), true);
  const terms = data?.items.filter(({ domain }) => !domains?.length || (domain && domains.includes(domain)));
  if (isFetching || isError || !data || !terms?.length) return null;
  return <section className="v2-search-term-matches v2-lookup-panel" aria-labelledby="search-matched-terms">
    <h2 id="search-matched-terms"><Icon name="book" size={20} />匹配术语</h2>
    <ul className="v2-search-term-list">{terms.map((term) => <li key={term.code}>
      <h3><Link to={termLink(data.sequence, query, term.code)}>{term.label}<Icon name="arrow" size={15} /></Link></h3>
      {term.definition && <p>{term.definition}</p>}
      {term.related.length > 0 && <RelatedKnowledge items={term.related.slice(0, 3)} sequence={data.sequence} />}
    </li>)}</ul>
  </section>;
}

export function PublishedTerminology() {
  const { code } = useParams();
  const [params] = useSearchParams();
  const release = params.get("release");
  const query = params.get("q")?.trim() || "";
  const directory = useReading<Directory>(`/maps/atlas${release ? "?release=" + encodeURIComponent(release) : ""}`);
  return <div className="v2-lookup-shell">
    <Breadcrumb current="业务术语" />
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
    <section className="v2-lookup-heading">
      <PageHeader title="业务术语" description="按术语名称或别名查找定义，并继续阅读同一发行中的关联知识。" />
      <form role="search" onSubmit={(event) => {
        event.preventDefault();
        navigate(termLink(sequence, text.trim()));
      }}>
        <Space.Compact block size="large">
          <Input aria-label="搜索术语" placeholder="输入术语名称或别名" maxLength={200} allowClear
            prefix={<Icon name="search" />} value={text} onChange={(event) => setText(event.target.value)} />
          <Button type="primary" htmlType="submit">搜索</Button>
        </Space.Compact>
      </form>
    </section>
    <div className={code ? "v2-terms-layout" : "v2-lookup-content"}>
      {code && <div className="v2-terms-detail">
        <TerminologyArticle sequence={sequence} code={code} query={query} />
      </div>}
      <ReadResult state={list} errors={{ 400: "请核对术语查询条件。" }}>{(data) =>
        <TerminologyDirectory data={data} query={query} code={code} />
      }</ReadResult>
    </div>
  </>;
}

function TerminologyDirectory({ data, query, code }: { data: TermPage; query: string; code?: string }) {
  const { sequence, items } = data;
  return <section className={code ? "v2-lookup-panel v2-terms-directory is-index" : "v2-lookup-panel v2-terms-directory"} aria-labelledby="term-directory-title">
    <header className="v2-search-result-heading">
      <div>
        <h2 id="term-directory-title">{query ? `“${query}”的词条` : "词条目录"}</h2>
        <p role="status">{items.length} 个可读词条</p>
      </div>
      <span className="v2-lookup-release">探索发行 R{sequence}</span>
    </header>
    {items.length > 0 ? <ul className="v2-term-directory-list" aria-label="词条列表">{items.map((term) => <li key={term.code}>
      <Link to={termLink(sequence, query, term.code)} state={{ focusTerm: true }}
        aria-current={code === term.code ? "page" : undefined}>
        <span className="v2-term-entry-copy">
          <strong>{term.label}</strong>
          {!code && term.aliases.length > 0 && <span className="v2-term-alias-summary">{term.aliases.slice(0, 3).join(" · ")}</span>}
          {!code && term.definition && <span className="v2-term-excerpt">{term.definition}</span>}
        </span>
        <Icon name="chevron" size={16} />
      </Link>
    </li>)}</ul> : <Feedback message="当前发行没有匹配的词条。">
      {query && <Link className="button" to={termLink(sequence)}>查看全部词条</Link>}
    </Feedback>}
  </section>;
}

function TerminologyArticle({ sequence, code, query }: { sequence: number; code: string; query: string }) {
  const state = useReading<TermDetail>(`/releases/${sequence}/terms/${encodeURIComponent(code)}`);
  const location = useLocation();
  const heading = useRef<HTMLHeadingElement>(null);
  const focused = useRef("");
  useEffect(() => {
    if (!location.state?.focusTerm || state.isFetching || !heading.current || focused.current === location.key) return;
    focused.current = location.key;
    heading.current.focus();
  }, [location.key, location.state, state.isFetching]);
  return <ReadResult state={state} errors={{ 404: "此发行没有这个词条。" }}>{({ term, sequence: selected }) =>
    <article className="v2-lookup-panel v2-term-article">
      <Link className="text-link" to={termLink(selected, query)}>返回词条列表</Link>
      <header>
        <div>
          <h2 ref={heading} tabIndex={-1}>{term.label}</h2>
          {term.domain && term.domainTitle && <Link className="text-link"
            to={`/domains/${encodeURIComponent(term.domain)}?release=${selected}`}>
            {term.domainTitle} <Icon name="arrow" size={15} />
          </Link>}
        </div>
        <span className="v2-lookup-release">探索发行 R{selected}</span>
      </header>
      <section className="v2-term-definition">
        <h3><Icon name="book" size={18} />词条定义</h3>
        <p>{term.definition}</p>
      </section>
      {!!term.aliases.length && <section className="v2-term-aliases">
        <h3>别名</h3>
        <ul>{term.aliases.map((alias) => <li key={alias}>{alias}</li>)}</ul>
      </section>}
      <section>
        <h3>关联知识</h3>
        {term.related.length ? <RelatedKnowledge items={term.related} sequence={selected} />
          : <p>此发行暂无可读的关联知识。</p>}
      </section>
    </article>}</ReadResult>;
}
