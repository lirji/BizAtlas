import { useEffect, useId, useState } from "react";
import { Button, Input, Select, Space } from "antd";
import { Link, useLocation, useNavigate, useSearchParams } from "react-router";
import { Feedback, Icon, PageHeader } from "./components/presentation";
import { TOPIC_ICON, TYPE } from "./explore";
import { ReadResult, useReading } from "./v2-reading-request";
import { SearchTerminologyMatches } from "./v2-terminology";
import { industryDirectoryPath, industrySolutionsHref, type IndustryDirectory } from "./v2-industry-solutions";
import { pilotRefundHref } from "./v2-ui-pilot";
import "./styles/v2-discovery.css";

type Topic = { key: string; title: string; scope: string };
type Directory = { sequence: number; topics: Topic[] };
const studyGroups = [
  { id: "commerce", title: "交易与用户增长", icon: "shop", keys: ["ecommerce", "marketing", "membership", "commercialization", "discovery", "community", "c-end"] },
  { id: "enterprise", title: "企业经营与供应链", icon: "box", keys: ["erp", "scm", "wms", "srm", "tms", "manufacturing", "finance", "crm"] },
  { id: "platform", title: "通用平台与组织协同", icon: "layout", keys: ["b-end", "saas", "oa", "open-platform", "analytics", "hrm", "itsm", "support", "ai-application-platform"] },
  { id: "industry", title: "垂直行业", icon: "globe", keys: ["retail", "local-life", "automotive", "restaurant", "education", "travel"] },
];
const topicIcon = Object.fromEntries(studyGroups.flatMap(({ icon, keys }) => keys.map((key) => [key, icon])));
const quickQueries = ["退款渠道回执", "采购入库", "优惠券叠加", "角色权限"];
const featureLinks = [
  { title: "查业务系统", description: "定位系统职责、模块和业务对象", icon: "box", path: (sequence: number) => `/map/atlas?release=${sequence}` },
  { title: "看业务流程", description: "梳理节点、异常和上下游交接", icon: "branch", path: (sequence: number) => `/map/ecommerce?view=flow&release=${sequence}` },
  { title: "找产品设计", description: "查阅功能、菜单和页面参考", icon: "layout", path: (sequence: number) => `/design?release=${sequence}` },
];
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

function KnowledgeSearchBox({ query, release, topic, filters, home = false }: {
  query: string; release?: string; topic?: string; filters?: Filters; home?: boolean;
}) {
  const navigate = useNavigate();
  const [text, setText] = useState(query);
  useEffect(() => setText(query), [query]);
  return <form role="search" onSubmit={(event) => {
    event.preventDefault();
    navigate(searchPath({ query: text.trim(), release, topic, filters }));
  }}>
    <Space.Compact block size={home ? "large" : undefined}>
      <Input aria-label="搜索业务知识" placeholder="输入术语、标题或业务问题" maxLength={200}
        prefix={home ? <Icon name="search" /> : undefined} allowClear={home}
        value={text} onChange={(event) => setText(event.target.value)} />
      <Button type="primary" htmlType="submit">搜索</Button>
    </Space.Compact>
  </form>;
}

export function V2HomePage({ pilot = false }: { pilot?: boolean }) {
  const directory = useReading<Directory>("/maps/atlas");
  const sequence = directory.data?.sequence;
  if (!pilot) return <div className="workspace-stack">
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
  return <div className="v2-discovery-stack">
    <section className="v2-home-hero" aria-labelledby="v2-home-heading">
      <div className="v2-home-hero-copy">
        <h1 id="v2-home-heading">从业务理解到系统设计</h1>
        <p>查找业务概念、流程、规则和页面设计，沿着精确引用核对原始知识。</p>
        <KnowledgeSearchBox query="" release={sequence?.toString()} home />
        <div className="v2-home-queries"><span>常用查询</span>
          {quickQueries.map((query) => <Link key={query} to={searchPath({ query, release: sequence?.toString() })}>{query}</Link>)}
        </div>
      </div>
      {sequence !== undefined && <nav className="v2-home-shortcuts" aria-label="按任务探索">
        {featureLinks.filter(({ icon }) => icon !== "branch" || directory.data?.topics.some(({ key }) => key === "ecommerce"))
          .map(({ title, description, icon, path }) => <Link key={title} to={path(sequence)}>
            <span className="v2-discovery-icon"><Icon name={icon} /></span>
            <span><strong>{title}</strong><small>{description}</small></span>
            <Icon name="chevron" size={15} />
          </Link>)}
      </nav>}
    </section>
    <ReadResult state={directory}>{({ sequence, topics }) => <>
      <V2TopicDirectory sequence={sequence} topics={topics} />
      <HomeIndustryOverview sequence={sequence} />
      {sequence === 81 && <HomeKnowledgeFeature />}
    </>}</ReadResult>
  </div>;
}

function HomeKnowledgeFeature() {
  const sample = useReading<{ title: string; summary: string }>(
    "/releases/81/knowledge/ux.aftersale.split-refund-desk/1?purpose=EXPLORATION&representation=RESOLVED",
  );
  if (!sample.data || sample.error) return null;
  return <section className="v2-home-feature" aria-label="页面设计精选">
    <span className="v2-discovery-icon"><Icon name="layout" size={22} /></span>
    <div><h2>页面设计精选</h2><Link to={pilotRefundHref}>{sample.data.title} <Icon name="arrow" size={16} /></Link>
      <p>{sample.data.summary}</p></div>
  </section>;
}

function V2TopicDirectory({ sequence, topics }: Directory) {
  const [params, setParams] = useSearchParams();
  const query = params.get("topicQuery") || "";
  const requestedCategory = params.get("topicGroup") || "";
  const headingId = useId();
  const knownKeys = new Set(studyGroups.flatMap(({ keys }) => keys));
  const index = new Map(topics.map((topic) => [topic.key, topic]));
  const groups = studyGroups.map(({ id, title, keys }) => ({ id, title, topics: keys.flatMap((key) => index.get(key) || []) }));
  groups.push({ id: "other", title: "其他专题", topics: topics.filter(({ key }) => !knownKeys.has(key)) });
  const available = groups.filter((group) => group.topics.length);
  const category = available.some(({ id }) => id === requestedCategory) ? requestedCategory : "";
  const keyword = query.trim().toLowerCase();
  const visible = available.filter(({ id }) => !category || category === id).map((group) => ({
    ...group, topics: group.topics.filter(({ title, scope }) => [title, scope].some((value) => value?.toLowerCase().includes(keyword))),
  })).filter((group) => group.topics.length);
  const preview = !keyword && !category;
  function updateFilter(key: "topicQuery" | "topicGroup", value: string) {
    setParams((previous) => {
      const next = new URLSearchParams(previous);
      if (value) next.set(key, value);
      else next.delete(key);
      return next;
    }, { replace: true, preventScrollReset: true });
  }
  return <section className="v2-discovery-section v2-topic-directory" aria-labelledby={headingId}>
    <header className="v2-discovery-heading">
      <div><h2 id={headingId}>业务专题</h2><p>探索发行 R{sequence} · {topics.length} 个专题</p></div>
      <Link className="text-link" to={`/map/atlas?release=${sequence}`}>查看全部专题 <Icon name="arrow" size={16} /></Link>
    </header>
    {!!topics.length && <div className="v2-topic-toolbar">
      <div className="v2-topic-categories" aria-label="按类别筛选专题" role="group">
        {[{ id: "", title: "全部" }, ...available].map(({ id, title }) => <Button type={category === id ? "primary" : "default"}
          key={id} onClick={() => updateFilter("topicGroup", id)} aria-pressed={category === id}>{title}</Button>)}
      </div>
      <Input aria-label="搜索业务专题" allowClear maxLength={100} placeholder="搜索专题名称或范围" value={query}
        prefix={<Icon name="search" size={16} />} onChange={(event) => updateFilter("topicQuery", event.target.value)} />
    </div>}
    <div className={`v2-topic-groups${visible.length === 1 ? " is-single" : ""}`}>{visible.map((group) => <div className="v2-topic-group" key={group.id}>
      <h3>{group.title}<span>{group.topics.length} 个专题</span></h3>
      <div className="v2-topic-grid">{(preview ? group.topics.slice(0, 2) : group.topics).map((topic) =>
        <Link className="v2-topic-card" key={topic.key} to={`/map/${encodeURIComponent(topic.key)}?release=${sequence}`}>
          <span className="v2-discovery-icon"><Icon name={TOPIC_ICON[topic.key] || topicIcon[topic.key] || "book"} /></span>
          <span className="v2-topic-copy"><strong>{topic.title}</strong>{topic.scope && <span>{topic.scope}</span>}</span>
          <Icon name="chevron" size={15} />
        </Link>)}
      </div>
    </div>)}</div>
    {!visible.length && <Feedback message={topics.length ? "没有匹配的业务专题。" : "当前发行没有可读专题。"}>
      {!!topics.length && <Button onClick={() => setParams((previous) => {
        const next = new URLSearchParams(previous);
        next.delete("topicQuery");
        next.delete("topicGroup");
        return next;
      }, { replace: true, preventScrollReset: true })}>清除筛选</Button>}
    </Feedback>}
  </section>;
}

function HomeIndustryOverview({ sequence }: { sequence: number }) {
  const state = useReading<IndustryDirectory>(industryDirectoryPath(String(sequence)));
  return <ReadResult state={state}>{({ items }) => items.length > 0 &&
    <section className="v2-discovery-section" aria-label="行业解决方案">
      <header className="v2-discovery-heading">
        <div><h2>行业解决方案</h2><p>{items.length} 个方案</p></div>
        <Link className="text-link" to={industrySolutionsHref(sequence)}>查看全部方案 <Icon name="arrow" size={16} /></Link>
      </header>
      <div className="v2-home-solutions">{items.slice(0, 3).map((solution) => {
        const params = new URLSearchParams({ module: solution.key, release: String(sequence), origin: "solutions" });
        return <Link key={solution.key} className="v2-home-solution" to={`/map/${encodeURIComponent(solution.topic)}?${params}`}>
          <span>{solution.topicTitle}{solution.depth && ` · ${solution.depth} 走查`}</span>
          <strong>{solution.title}<Icon name="chevron" size={15} /></strong>
          {solution.description && <p>{solution.description}</p>}
        </Link>;
      })}</div>
    </section>}
  </ReadResult>;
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
