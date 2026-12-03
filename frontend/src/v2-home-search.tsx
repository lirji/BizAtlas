import { useEffect, useState } from "react";
import { Button, Input, Select, Space } from "antd";
import { Link, useLocation, useNavigate, useSearchParams } from "react-router";
import { Feedback, PageHeader } from "./components/presentation";
import { TYPE } from "./explore";
import { ReadResult, useReading } from "./v2-reading-request";
import { SearchTerminologyMatches } from "./v2-terminology";

type Directory = { sequence: number; topics: { key: string; title: string; scope: string }[] };
const dimensions = {
  domain: "业务领域", industry: "行业", terminal: "应用终端", role: "业务角色", mode: "业务模式",
  type: "知识类型", evidence: "证据等级", source: "知识来源",
} as const;
type Dimension = keyof typeof dimensions;
type Filters = Partial<Record<Dimension, string[]>>;
const facetKeys = Object.keys(dimensions) as Dimension[];
const facetLabels: Partial<Record<Dimension, Record<string, string>>> = { type: TYPE, evidence: { UNASSESSED: "未评估" } };
type SearchPage = {
  sequence: number;
  total: number;
  nextCursor?: string | null;
  items: { ref: { id: string; version: number }; type: string; title: string; summary: string }[];
  facets: { dimension: Dimension; buckets: { code: string; label: string; count: number }[] }[];
};

function searchParams(input: { query: string; release?: string; topic?: string; cursor?: string; filters?: Filters }) {
  const params = new URLSearchParams({ q: input.query });
  if (input.release) params.set("release", input.release);
  if (input.topic) params.set("topic", input.topic);
  if (input.cursor) params.set("cursor", input.cursor);
  for (const dimension of facetKeys) {
    input.filters?.[dimension]?.forEach((value) => params.append(dimension, value));
  }
  return params;
}

function searchPath(input: Parameters<typeof searchParams>[0]) {
  return `/search?${searchParams(input)}`;
}

function KnowledgeSearchBox({ query, release, topic, filters }: { query: string; release?: string; topic?: string; filters?: Filters }) {
  const navigate = useNavigate();
  const [text, setText] = useState(query);
  useEffect(() => setText(query), [query]);
  return <form role="search" onSubmit={(event) => {
    event.preventDefault();
    navigate(searchPath({ query: text.trim(), release, topic, filters }));
  }}>
    <Space.Compact block>
      <Input aria-label="搜索业务知识" placeholder="输入术语、标题或业务问题" maxLength={200}
        value={text} onChange={(event) => setText(event.target.value)} />
      <Button type="primary" htmlType="submit">搜索</Button>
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
  const filters = Object.fromEntries(facetKeys.map((dimension) => [dimension, params.getAll(dimension)])) as Filters;
  const directory = useReading<Directory>(`/maps/atlas${release ? `?release=${encodeURIComponent(release)}` : ""}`);
  return <div className="workspace-stack">
    <PageHeader title="搜索知识" />
    <KnowledgeSearchBox query={query} release={release} topic={topic} filters={filters} />
    <ReadResult state={directory}>{(data) =>
      <V2SearchResults query={query} topic={topic} cursor={cursor} directory={data} filters={filters} />}</ReadResult>
  </div>;
}

function V2SearchResults({ query, topic, cursor, directory, filters }: {
  query: string; topic?: string; cursor?: string; directory: Directory; filters: Filters;
}) {
  const navigate = useNavigate();
  const location = useLocation();
  const release = String(directory.sequence);
  const current = { query, release, topic, filters };
  const args = searchParams({ ...current, cursor });
  args.set("view", "facets");
  const results = useReading<SearchPage>(`/releases/${release}/search-page?${args}`);
  const priorPages: (string | null)[] = cursor && Array.isArray(location.state?.pages) ? location.state.pages : [];
  return <section className="workspace-panel">
    <div className="workspace-filters">
      <Select allowClear showSearch virtual={false} optionFilterProp="label" aria-label="筛选业务专题" placeholder="所有业务专题" value={topic}
        onChange={(value) => navigate(searchPath({ ...current, topic: value }))}
        options={directory.topics.map(({ key, title }) => ({ value: key, label: title }))} />
      <span>探索发行 {release}</span>
    </div>
    {results.error?.status === 409
      ? <Feedback error message="搜索结果或授权已变化，请从第一页重新读取。">
          <Link className="button" to={searchPath(current)}>重新查询</Link>
        </Feedback>
      : <>
        <SearchTerminologyMatches query={query} sequence={directory.sequence} domain={filters.domain?.[0]} />
        <ReadResult state={results} errors={{ 400: "请核对搜索条件。", 503: "搜索服务暂时不可用，请稍后重试。" }}>{(page) => <>
          <div className={page.facets.length || facetKeys.some((dimension) => filters[dimension]?.length) ? "search-layout" : undefined}>
            <SearchFacets facets={page.facets} filters={filters} clear={() => navigate(searchPath({ query, release, topic }))}
              onChange={(dimension, values) => navigate(searchPath({ ...current, filters: { ...filters, [dimension]: values } }))} />
            <div>
              <h2>{query ? `“${query}”` : "全部知识"} · {page.total} 条知识</h2>
              {page.items.length ? <ul className="v2-reading-list">{page.items.map(({ ref, title, summary }) =>
                <li key={`${ref.id}@${ref.version}`}>
                  <Link to={`/knowledge/${encodeURIComponent(ref.id)}/${ref.version}?release=${page.sequence}`}>{title}</Link>
                  {summary && <p>{summary}</p>}
                </li>)}</ul> : <Feedback message="没有符合条件的可读知识。" />}
              <Space wrap>
                {priorPages.length > 0 && <Link className="button"
                  to={searchPath({ ...current, cursor: priorPages.at(-1) || undefined })}
                  state={{ pages: priorPages.slice(0, -1) }}>上一页</Link>}
                {cursor && <Link className="button" to={searchPath(current)}>回到第一页</Link>}
                {page.nextCursor && <Link className="button" to={searchPath({ ...current, cursor: page.nextCursor })}
                  state={{ pages: [...priorPages, cursor || null] }}>下一页</Link>}
              </Space>
            </div>
          </div>
        </>}</ReadResult>
      </>}
  </section>;
}

function SearchFacets({ facets, filters, clear, onChange }: {
  facets: SearchPage["facets"]; filters: Filters; clear: () => void; onChange: (dimension: Dimension, values: string[]) => void;
}) {
  const visible = facetKeys.filter((dimension) => facets.some((facet) => facet.dimension === dimension) || filters[dimension]?.length);
  if (!visible.length) return null;
  return <aside className="sidebar-panel facets" aria-label="搜索分面">
    <div className="search-filter-heading">
      <h2>筛选</h2>
      {facetKeys.some((dimension) => filters[dimension]?.length) && <Button type="link" onClick={clear}>清除筛选</Button>}
    </div>
    {visible.map((dimension) => {
      const selected = filters[dimension] ?? [];
      const options = (facets.find((facet) => facet.dimension === dimension)?.buckets ?? [])
        .map((bucket) => ({ value: bucket.code, label: `${facetLabels[dimension]?.[bucket.code] || bucket.label} · ${bucket.count}` }));
      for (const value of selected) {
        if (!options.some((option) => option.value === value)) options.push({ value, label: facetLabels[dimension]?.[value] || value });
      }
      return <label key={dimension}>{dimensions[dimension]}
        <Select mode="multiple" aria-label={dimensions[dimension]} placeholder="不限" allowClear
          optionFilterProp="label" value={selected} options={options} onChange={(values) => onChange(dimension, values)} />
      </label>;
    })}
  </aside>;
}
