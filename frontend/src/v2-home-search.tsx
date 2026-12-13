import { useEffect, useId, useState } from "react";
import { Button, Input, Select, Space } from "antd";
import { Link, useLocation, useNavigate, useSearchParams } from "react-router";
import { Breadcrumb, Feedback, Icon, LoadingState, PageHeader } from "./components/presentation";
import { TOPIC_ICON, TYPE } from "./explore";
import { AssistantDraftAction } from "./v2-assistant-knowledge-handoff";
import { ReadResult, useReading } from "./v2-reading-request";
import { SearchTerminologyMatches } from "./v2-terminology";
import { industryDirectoryPath, industrySolutionsHref, type IndustryDirectory } from "./v2-industry-solutions";
import { pilotRefundHref } from "./v2-ui-pilot";
import "./styles/v2-discovery.css";
import "./styles/v2-search-visual.css";

type Topic = { key: string; title: string; scope: string };
type Directory = { sequence: number; policyEpoch?: number; topics: Topic[] };
const studyGroups = [
  { id: "commerce", title: "交易与用户增长", icon: "shop", keys: ["ecommerce", "marketing", "membership", "commercialization", "discovery", "community", "c-end"] },
  { id: "enterprise", title: "企业经营与供应链", icon: "box", keys: ["erp", "scm", "wms", "srm", "tms", "manufacturing", "finance", "crm"] },
  { id: "platform", title: "通用平台与组织协同", icon: "layout", keys: ["b-end", "saas", "oa", "open-platform", "analytics", "hrm", "itsm", "support", "ai-application-platform"] },
  { id: "industry", title: "垂直行业", icon: "globe", keys: ["retail", "local-life", "automotive", "restaurant", "education", "travel"] },
];
const topicIcon = Object.fromEntries(studyGroups.flatMap(({ icon, keys }) => keys.map((key) => [key, icon])));
const quickQueries = ["APS 有限排程", "订单部分退款怎么分摊优惠券", "采购入库", "角色权限"];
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
type SearchOrigin = { href: string; question: string; pages: (string | null)[] };
const searchOriginLimit = 12;
const searchOrigins = new Map<string, SearchOrigin>();
const facetKeys = Object.keys(dimensions) as Dimension[];
const facetLabels: Partial<Record<Dimension, Record<string, string>>> = { type: TYPE, evidence: { UNASSESSED: "未评估" } };
type SearchPage = {
  sequence: number;
  policyEpoch: number;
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

export function readSearchOrigin(key: unknown) {
  return typeof key === "string" ? searchOrigins.get(key) : undefined;
}

function rememberSearchOrigin(key: string, origin: SearchOrigin) {
  // 详情页只保存入口标识，避免将私有搜索词额外复制到浏览器历史状态。
  searchOrigins.delete(key);
  if (searchOrigins.size >= searchOriginLimit) {
    const oldest = searchOrigins.keys().next().value;
    if (oldest !== undefined) searchOrigins.delete(oldest);
  }
  searchOrigins.set(key, origin);
}

function KnowledgeSearchBox({ query, release, topic, filters, home = false, large = false }: {
  query: string; release?: string; topic?: string; filters?: Filters; home?: boolean; large?: boolean;
}) {
  const navigate = useNavigate();
  const [text, setText] = useState(query);
  useEffect(() => setText(query), [query]);
  return <form role="search" onSubmit={(event) => {
    event.preventDefault();
    navigate(searchPath({ query: text.trim(), release, topic, filters }));
  }}>
    <Space.Compact block size={home || large ? "large" : undefined}>
      <Input aria-label="搜索业务知识" placeholder="输入术语、标题或业务问题" maxLength={200}
        prefix={home || large ? <Icon name="search" /> : undefined} allowClear={home || large}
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

function ReleaseMismatch() {
  return <Feedback error message="发行版本不一致，请重新打开搜索页。">
    <Link className="button" to="/map/atlas">返回业务地图</Link>
  </Feedback>;
}

export function V2SearchPage() {
  const [params] = useSearchParams();
  const query = params.get("q")?.trim() || "";
  const release = params.get("release") || undefined;
  const topic = params.get("topic") || undefined;
  const cursor = params.get("cursor") || undefined;
  const filters = Object.fromEntries(facetKeys.map((dimension) => [dimension, params.getAll(dimension)])) as Filters;
  const directory = useReading<Directory>(`/maps/atlas${release ? `?release=${encodeURIComponent(release)}` : ""}`);
  // 仅规范的精确发行可提前读取。默认发行必须等目录解析，刷新期间也不显示旧结果。
  const explicit = release && /^[1-9][0-9]{0,9}$/.test(release) && Number(release) <= 4_294_967_295 ? release : undefined;
  const confirmed = directory.isSuccess && directory.fetchStatus === "idle" ? directory.data : undefined;
  // 旧目录没有策略修订。确认后切回串行组件，卸载提前读取的观察者并重新取证。
  const parallel = explicit && !directory.isError && (!directory.data || directory.data.policyEpoch !== undefined);
  const results = (sequence: string, data?: Directory) => (
    <V2SearchResults key={sequence} parallel={!!parallel} release={sequence} query={query} topic={topic} cursor={cursor} directory={data} filters={filters} />
  );
  return <div className="v2-lookup-shell">
    <Breadcrumb current="搜索知识" />
    <section className="v2-lookup-heading">
      <PageHeader title="搜索知识" description="按术语、知识标题或业务问题查找，再用专题和分面缩小范围。" />
      <KnowledgeSearchBox query={query} release={release ?? directory.data?.sequence.toString()} topic={topic} filters={filters} large />
    </section>
    {directory.fetchStatus === "paused" ? <LoadingState />
      : confirmed && release && String(confirmed.sequence) !== release ? <ReleaseMismatch />
      : parallel ? results(explicit, confirmed)
      : <ReadResult state={directory}>{data => results(String(data.sequence), data)}</ReadResult>}
  </div>;
}

function V2SearchResults({ query, release, topic, cursor, directory, filters, parallel }: {
  parallel: boolean; query: string; release: string; topic?: string; cursor?: string; directory?: Directory; filters: Filters;
}) {
  const navigate = useNavigate();
  const location = useLocation();
  const current = { query, release, topic, filters };
  const args = searchParams({ ...current, cursor });
  args.set("view", "facets");
  const path = `/releases/${release}/search-page?${args}`;
  const results = useReading<SearchPage>(path, true, { queryScope: parallel ? "parallel-search" : undefined });
  const epoch = directory?.policyEpoch;
  const page = results.data;
  // 同一发行内也可能撤回单卡。只重读一次落后于目录的结果，持续不一致时留给用户重试。
  const outdated = epoch !== undefined && page !== undefined && page.sequence === directory?.sequence
    && (!Number.isSafeInteger(epoch) || epoch < 1 || !Number.isSafeInteger(page.policyEpoch) || page.policyEpoch < epoch);
  const [lastRetry, setLastRetry] = useState<string>();
  const { refetch, isSuccess, fetchStatus } = results;
  const retryKey = outdated && isSuccess && fetchStatus === "idle" ? `${epoch}:${path}` : undefined;
  const retrying = retryKey !== undefined && lastRetry !== retryKey;
  useEffect(() => {
    if (!retrying) return;
    setLastRetry(retryKey);
    void refetch();
  }, [retrying, retryKey, refetch]);
  const priorPages: (string | null)[] = cursor && Array.isArray(location.state?.pages) ? location.state.pages : [];
  const searchOrigin = { href: searchPath({ ...current, cursor }), question: query, pages: priorPages };
  const filterCount = facetKeys.reduce((total, dimension) => total + (filters[dimension]?.length ?? 0), 0);
  const clear = () => navigate(searchPath({ query, release }));
  const topicId = useId();
  const [expanded, setExpanded] = useState(false);
  // 先完成的查询只留在当前观察者内。目录拒绝或错版会卸载本组件并取消未完成的请求。
  if (!directory) return <LoadingState />;
  return <div className="v2-lookup-content">
    <section className="v2-search-scope v2-lookup-panel" aria-label="搜索范围">
      <div className="v2-search-topic">
        <label htmlFor={topicId}>业务专题</label>
        <Select allowClear showSearch virtual={false} optionFilterProp="label" aria-label="筛选业务专题" placeholder="所有业务专题" value={topic}
          id={topicId}
          onChange={(value) => navigate(searchPath({ ...current, topic: value }))}
          options={directory.topics.map(({ key, title }) => ({ value: key, label: title }))} />
      </div>
      {(filterCount > 0 || topic) && <Button onClick={clear}>清除筛选</Button>}
      <span className="v2-lookup-release">探索发行 R{release}</span>
    </section>
    {retrying || fetchStatus === "paused" ? <LoadingState /> : results.error?.status === 409
      ? <Feedback error message="搜索结果或授权已变化，请从第一页重新读取。">
          <Link className="button" to={searchPath(current)}>重新查询</Link>
        </Feedback>
      : <ReadResult state={results} errors={{ 400: "请核对搜索条件。", 503: "搜索服务暂时不可用，请稍后重试。" }}>{(page) => {
        if (page.sequence !== directory.sequence) return <ReleaseMismatch />;
        if (outdated) return <Feedback error message="授权已更新，请重新读取搜索结果。">
          <button className="button" onClick={() => refetch()}>重试读取</button>
        </Feedback>;
        const hasFacets = page.facets.length > 0 || filterCount > 0;
        return <div className={hasFacets ? "v2-search-columns" : "v2-lookup-content"}>
          {hasFacets && <SearchFacets facets={page.facets} filters={filters} count={filterCount} expanded={expanded}
            toggle={() => setExpanded(!expanded)}
            onChange={(dimension, values) => navigate(searchPath({ ...current, filters: { ...filters, [dimension]: values } }))} />}
          <div className="v2-lookup-content">
            <SearchTerminologyMatches query={query} sequence={page.sequence} domains={filters.domain} />
            <section className="v2-search-results v2-lookup-panel" aria-labelledby="search-result-title">
              <header className="v2-search-result-heading">
                <div>
                  <h2 id="search-result-title">{query ? `“${query}”的知识结果` : "全部知识"}</h2>
                  <p role="status">{page.total.toLocaleString("zh-CN")} 条可读知识</p>
                </div>
                {query && <AssistantDraftAction draft={{ sequence: page.sequence, question: query }} />}
              </header>
              {page.items.length ? <ul className="v2-search-result-list">{page.items.map(({ ref, type, title, summary }) =>
                <li className="v2-search-result" key={`${ref.id}@${ref.version}`}>
                  <span className="v2-search-result-icon"><Icon name={searchTypeIcons[type] ?? "book"} size={20} /></span>
                  <div>
                    <div className="v2-search-result-meta"><span>{TYPE[type] ?? "业务知识"}</span><span>v{ref.version}</span></div>
                    <h3><Link to={`/knowledge/${encodeURIComponent(ref.id)}/${ref.version}?release=${page.sequence}`}
                      state={{ searchOriginKey: location.key }} onClick={() => rememberSearchOrigin(location.key, searchOrigin)}>
                      <SearchHighlight text={title} query={query} />
                    </Link></h3>
                    {summary && <p><SearchHighlight text={summary} query={query} /></p>}
                    <AssistantDraftAction onResult accessibleLabel={`用“${title}”问 AI`}
                      draft={{ sequence: page.sequence, question: query, reference: { knowledgeId: ref.id, version: ref.version } }} />
                  </div>
                </li>)}</ul> : <Feedback message="没有符合条件的可读知识。">
                  {(filterCount > 0 || topic) && <Button onClick={clear}>清除筛选后重试</Button>}
                </Feedback>}
              {(cursor || page.nextCursor) && <nav className="v2-search-pagination" aria-label="搜索分页"><Space wrap>
                {priorPages.length > 0 && <Link className="button"
                  to={searchPath({ ...current, cursor: priorPages.at(-1) || undefined })}
                  state={{ pages: priorPages.slice(0, -1) }}>上一页</Link>}
                {cursor && <Link className="button" to={searchPath(current)}>回到第一页</Link>}
                {page.nextCursor && <Link className="button" to={searchPath({ ...current, cursor: page.nextCursor })}
                  state={{ pages: [...priorPages, cursor || null] }}>下一页</Link>}
              </Space></nav>}
            </section>
          </div>
        </div>;
      }}</ReadResult>}
  </div>;
}

const searchTypeIcons: Record<string, string> = {
  CAPABILITY: "box", SCENARIO: "people", FUNCTION: "layout", RULE: "lock",
  FLOW: "branch", UX_PATTERN: "window", ACCESS_PATTERN: "lock", METRIC: "chart", DOMAIN_MODEL: "box",
  CHECK: "list", TECHNIQUE: "code", CASE: "book",
};

function SearchHighlight({ text, query }: { text: string; query: string }) {
  // 搜索词只用于普通文本匹配。高亮仍按 React 文本节点渲染。
  if (!query || query.length > 200) return text;
  const pattern = query.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  return text.split(new RegExp(`(${pattern})`, "gi")).map((part, index) =>
    index % 2 === 1 ? <mark key={index}>{part}</mark> : part);
}

function SearchFacets({ facets, filters, count, expanded, toggle, onChange }: {
  facets: SearchPage["facets"]; filters: Filters; count: number;
  expanded: boolean; toggle: () => void; onChange: (dimension: Dimension, values: string[]) => void;
}) {
  const panelId = useId();
  const visible = facetKeys.filter((dimension) => facets.some((facet) => facet.dimension === dimension) || filters[dimension]?.length);
  if (!visible.length) return null;
  return <aside className="v2-search-facets v2-lookup-panel" aria-label="搜索分面">
    <div className="v2-search-facets-heading">
      <h2>筛选结果</h2>
      {count > 0 && <span className="v2-lookup-release">已选 {count} 项</span>}
    </div>
    <Button className="v2-search-facets-toggle" onClick={toggle} aria-expanded={expanded} aria-controls={panelId}>
      {expanded ? "收起筛选" : count > 0 ? `筛选结果 · 已选 ${count} 项` : "筛选结果"}
    </Button>
    <div id={panelId} className="v2-search-facet-controls" data-expanded={expanded}>{visible.map((dimension) => {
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
    })}</div>
  </aside>;
}
