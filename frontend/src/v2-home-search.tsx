import { useEffect, useState } from "react";
import { Button, Input, Select, Space } from "antd";
import { Link, useNavigate, useSearchParams } from "react-router";
import { Feedback, PageHeader } from "./components/presentation";
import { ReadResult, useReading } from "./v2-reading-request";
import { SearchTerminologyMatches } from "./v2-terminology";

type Directory = { sequence: number; topics: { key: string; title: string; scope: string }[] };
type SearchPage = {
  sequence: number;
  total: number;
  nextCursor?: string | null;
  items: { ref: { id: string; version: number }; type: string; title: string; summary: string }[];
};

function searchPath(input: { query: string; release?: string; topic?: string; cursor?: string }) {
  const params = new URLSearchParams({ q: input.query });
  if (input.release) params.set("release", input.release);
  if (input.topic) params.set("topic", input.topic);
  if (input.cursor) params.set("cursor", input.cursor);
  return `/search?${params}`;
}

function KnowledgeSearchBox({ query, release, topic }: { query: string; release?: string; topic?: string }) {
  const navigate = useNavigate();
  const [text, setText] = useState(query);
  useEffect(() => setText(query), [query]);
  return <form role="search" onSubmit={(event) => {
    event.preventDefault();
    if (text.trim()) navigate(searchPath({ query: text.trim(), release, topic }));
  }}>
    <Space.Compact block>
      <Input aria-label="搜索业务知识" placeholder="输入术语、标题或业务问题" maxLength={200}
        value={text} onChange={(event) => setText(event.target.value)} />
      <Button type="primary" htmlType="submit" disabled={!text.trim()}>搜索</Button>
    </Space.Compact>
  </form>;
}

export function V2HomePage() {
  const directory = useReading<Directory>("/maps/atlas");
  return <div className="workspace-stack">
    <PageHeader title="从业务理解到系统设计" description="查找业务能力、流程和产品设计，打开知识的精确版本。" />
    <KnowledgeSearchBox query="" />
    <ReadResult state={directory}>{(data) => <section className="workspace-panel">
      <h2>业务专题</h2>
      <p>探索发行 {data.sequence}</p>
      {!!data.topics.length && <ul className="v2-reading-list">{data.topics.map((topic) =>
        <li key={topic.key}><Link to={`/map/${encodeURIComponent(topic.key)}?release=${data.sequence}`}>{topic.title}</Link>
          {topic.scope && <p>{topic.scope}</p>}</li>)}</ul>}
      {!data.topics.length && <Feedback message="当前发行没有可读专题。" />}
    </section>}</ReadResult>
  </div>;
}

export function V2SearchPage() {
  const [params] = useSearchParams();
  const query = params.get("q")?.trim() || "";
  const release = params.get("release") || undefined;
  const topic = params.get("topic") || undefined;
  const cursor = params.get("cursor") || undefined;
  const directory = useReading<Directory>(`/maps/atlas${release ? `?release=${encodeURIComponent(release)}` : ""}`, Boolean(query));
  return <div className="workspace-stack">
    <PageHeader title="搜索知识" />
    <KnowledgeSearchBox query={query} release={release} topic={topic} />
    {!query && <Feedback message="输入术语、标题或业务问题开始查询。" />}
    {query && <ReadResult state={directory}>{(data) =>
      <V2SearchResults query={query} topic={topic} cursor={cursor} directory={data} />}</ReadResult>}
  </div>;
}

function V2SearchResults({ query, topic, cursor, directory }: { query: string; topic?: string; cursor?: string; directory: Directory }) {
  const navigate = useNavigate();
  const release = String(directory.sequence);
  const args = new URLSearchParams({ q: query });
  if (topic) args.set("topic", topic);
  if (cursor) args.set("cursor", cursor);
  const results = useReading<SearchPage>(`/releases/${release}/search-page?${args}`);
  return <section className="workspace-panel">
    <div className="workspace-filters">
      <Select allowClear showSearch virtual={false} optionFilterProp="label" aria-label="筛选业务专题" placeholder="所有业务专题" value={topic}
        onChange={(value) => navigate(searchPath({ query, release, topic: value }))}
        options={directory.topics.map(({ key, title }) => ({ value: key, label: title }))} />
      <span>探索发行 {release}</span>
    </div>
    {results.error?.status === 409
      ? <Feedback error message="搜索结果或授权已变化，请从第一页重新读取。">
          <Link className="button" to={searchPath({ query, release, topic })}>重新查询</Link>
        </Feedback>
      : <>
        <SearchTerminologyMatches query={query} sequence={directory.sequence} />
        <ReadResult state={results} errors={{ 400: "请核对搜索条件。", 503: "搜索服务暂时不可用，请稍后重试。" }}>{(page) => <>
          <h2>“{query}” · {page.total} 条知识</h2>
          {page.items.length ? <ul className="v2-reading-list">{page.items.map(({ ref, title, summary }) =>
            <li key={`${ref.id}@${ref.version}`}>
              <Link to={`/knowledge/${encodeURIComponent(ref.id)}/${ref.version}?release=${page.sequence}`}>{title}</Link>
              {summary && <p>{summary}</p>}
            </li>)}</ul> : <Feedback message="没有符合条件的可读知识。" />}
          <Space wrap>
            {cursor && <Link className="button" to={searchPath({ query, release, topic })}>回到第一页</Link>}
            {page.nextCursor && <Link className="button" to={searchPath({ query, release, topic, cursor: page.nextCursor })}>下一页</Link>}
          </Space>
        </>}</ReadResult>
      </>}
  </section>;
}
