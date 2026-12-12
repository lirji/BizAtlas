import { lazy, useMemo, useState, type ReactNode } from "react";
import { Link, Navigate, Route, Routes, useLocation, useNavigationType, useParams, useSearchParams } from "react-router";
import { Input, Segmented, Select } from "antd";
import { Feedback, Icon, PageHeader, Status } from "./components/presentation";
import { TOPIC_ICON, TYPE } from "./explore";
import { ALL_FLOW_KINDS, CapabilityDirectory, FlowArticle, FLOW_KINDS, type CapabilityNode, type FlowArticleDetail, type SetMapContext } from "./map-workspaces";
import { CAPABILITY_NODE_KIND } from "./contracts";
import type { AuthoredContent, DesignExample, FlowPresentation } from "./contracts";
import { DesignPreview } from "./knowledge";
import { PublishedMedia, publishedResearchIllustration } from "./published-media";
import { PublishedDesignIndex } from "./v2-design-reference";
import { IndustrySolutions, industrySolutionsHref } from "./v2-industry-solutions";
import { V2MapModules } from "./v2-map-modules";
import { readSearchOrigin, V2HomePage, V2SearchPage } from "./v2-home-search";
import { PublishedTerminology } from "./v2-terminology";
import { ReadResult, useReading } from "./v2-reading-request";
import { AssistantDraftAction } from "./v2-assistant-knowledge-handoff";
import { KnowledgeField, knowledgeFacts, TypedKnowledgeContent } from "./v2-knowledge-content";
import { knowledgeFieldLabel, knowledgePanels } from "./v2-knowledge-presentation";
import { KnowledgeReader } from "./v2-knowledge-reader";
import { uxKnowledgeInfo, uxKnowledgePanels } from "./v2-knowledge-ux";
import { isPilotPage, usesKnowledgeReader } from "./v2-ui-pilot";
import { RevisionEntry, type DraftClassification } from "./v2-revision-source";
import "./styles/workspaces.css";
import "./styles/v2-reading.css";
import "./styles/v2-map-visual.css";

const V2Planning = import.meta.env.VITE_BIZATLAS_V2_PLANNING === "true" ? lazy(() => import("./v2-planning")) : null;
const V2AssistantHistory = import.meta.env.VITE_BIZATLAS_V2_ASSISTANT_HISTORY === "true"
  ? lazy(() => import("./v2-assistant-history")) : null;
const V2Account = import.meta.env.VITE_BIZATLAS_V2_ACCOUNT === "true" ? lazy(() => import("./v2-account")) : null;
const readingEnabled = import.meta.env.VITE_BIZATLAS_V2_READING === "true";
const mapDiscoveryEnabled = import.meta.env.VITE_BIZATLAS_V2_DISCOVERY_UI === "true";

const flowSearchMessages: Record<number, string> = {
  400: "请输入有效的流程关键词。",
  403: "当前账号没有已发行知识的搜索权限。",
  404: "当前环境未提供该发行的流程搜索。",
  503: "流程搜索暂时不可用，请稍后重试。",
};
const fields: Record<string, string> = {
  title: "标题", summary: "摘要",
  steps: "执行步骤", branches: "异常与补偿", startEnd: "起止条件",
  definition: "定义", boundaries: "职责边界", boundary: "职责边界", value: "业务价值",
  description: "说明", goal: "目标", trigger: "触发条件", result: "结果", preconditions: "前置条件",
  inputs: "输入", outputs: "输出", exceptions: "异常处理", actions: "操作",
  decision: "业务决策", rationale: "决策依据", formula: "公式", unit: "单位",
  rule: "规则", procedure: "处理步骤", purpose: "用途", example: "示例", checks: "检查项",
  actor: "业务参与方", responsibility: "责任", scope: "适用范围", explanation: "解读",
  roles: "角色", interaction: "交互", fields: "字段", flow: "流程", metric: "指标",
};
const relationType: Record<string, string> = {
  REQUIRES: "依赖", IMPLEMENTS: "实现", VARIANT_OF: "变体", RELATED_TO: "关联",
  PRECEDES: "先于", USES: "使用", GOVERNED_BY: "受规则约束", MEASURES: "衡量",
  PART_OF: "组成", SUPPORTS: "支撑", DEPENDS_ON: "依赖", ILLUSTRATES: "示例", REFERENCES: "参考与引用",
  CONTAINS: "包含", HAS_SCENARIO: "业务场景", REALIZED_BY: "系统功能", GOVERNS: "业务规则",
  DESIGNED_AS: "页面设计", IMPLEMENTED_BY: "实现参考", VALIDATED_BY: "验收场景",
  CONFLICTS_WITH: "冲突", ALTERNATIVE_TO: "备选", SUPERSEDED_BY: "被替代",
};
type Ref = { id: string; version: number };
type Card = Ref & { type: string; title: string; summary: string };
type Topic = { key: string; title: string; scope: string };
type TreeNode = { stableKey: string; title: string; level: string; definition: string; card: Card | null; children: TreeNode[] };
type Module = { key: string; title: string; domain: string; cards: Card[] };
type TopicPage = {
  topic: Topic;
  domains: { key: string; title: string; definition: string; nodes: TreeNode[] }[];
  groups: { title: string; modules: Module[] }[];
  flows: Card[];
  related: Topic[];
  flowOptions: Record<string, { kind: FlowPresentation["kind"]; primary: boolean }>;
};
type MapPage = { sequence: number; topics: Topic[]; selected: TopicPage | null };
type DomainPage = { sequence: number; title: string; definition: string; topics: { key: string; title: string }[]; gaps: string[]; cards: Card[] };
type Related = Ref & { type: string; reason: string | null; conditions: unknown; strength: string; title: string; outgoing: boolean };
type Version = { sequence: number; version: number };
export type Detail = {
  reference: Version & { knowledgeId: string };
  type: string;
  title: string;
  summary: string;
  scope: string;
  sections: Record<string, string>;
  purpose: string;
  lifecycle: string;
  partial: boolean;
  inherited: Record<string, { sequence: number; knowledgeId: string; version: number }>;
  designExample?: DesignExample | null;
  authoredContent?: AuthoredContent | null;
  draftClassification?: DraftClassification | null;
  researchIllustration?: { assetId: string; title: string; alt: string } | null;
  flow: { presentation: FlowPresentation | null } | null;
  relations: Related[];
  versions: Version[];
  claims: { key: string; text: string; level: string; sources: { title: string; url: string; locator: string }[] }[];
};
type Change = { path: string; before: string | null; after: string | null };

function knowledgeHref(ref: Ref, release: number, purpose?: string) {
  const params = new URLSearchParams({ release: String(release) });
  if (purpose && purpose !== "EXPLORATION") params.set("purpose", purpose);
  return `/knowledge/${ref.id}/${ref.version}?${params}`;
}

function detailPath(id: string, version: string | number, sequence: string | number) {
  return `/releases/${encodeURIComponent(sequence)}/knowledge/${encodeURIComponent(id)}/${encodeURIComponent(version)}`;
}

function mapHref(topic: string, release?: number, view?: string) {
  const query = new URLSearchParams();
  if (release) query.set("release", String(release));
  if (view) query.set("view", view);
  return `/map/${encodeURIComponent(topic)}${query.size ? "?" + query : ""}`;
}

function ReadingOrigin({ release }: { release: number }) {
  const { state } = useLocation();
  const search = readSearchOrigin(state?.searchOriginKey);
  if (search) {
    return <Link to={search.href} state={{ pages: search.pages }}>返回搜索结果</Link>;
  }
  const design: unknown = state?.fromDesign;
  if (typeof design === "string" && /^\/design(?:\?|$)/.test(design)) {
    return <Link to={design}>返回产品设计参考</Link>;
  }
  const origin: unknown = state?.fromReading ?? state?.fromMap;
  const fromReading = typeof origin === "string" && /^\/map\/[a-z0-9-]+\?/.test(origin) ? origin : null;
  const originQuery = new URLSearchParams(fromReading?.slice(fromReading.indexOf("?") + 1));
  const fromFlow = originQuery.get("view") === "flow";
  const fromModule = originQuery.has("module");
  return fromReading
    ? <Link to={fromReading} state={{ restoreCapability: !fromFlow && !fromModule }}>{fromFlow ? "返回流程目录" : fromModule ? "返回模块总览" : "返回能力目录"}</Link>
    : <Link to={mapHref("atlas", release)}>业务地图</Link>;
}

function CardList({ cards, release, fromReading }: { cards: Card[]; release: number; fromReading?: string }) {
  return <ul className="v2-reading-list">
    {cards.map((card) => <li key={card.id + "@" + card.version}>
      <Link to={knowledgeHref(card, release)} state={fromReading ? { fromReading } : undefined}>{card.title}</Link>
      <small>{TYPE[card.type] || card.type} · v{card.version}</small>
      {card.summary && <p>{card.summary}</p>}
    </li>)}
  </ul>;
}

function CapabilityPreview({ node, sequence }: { node: CapabilityNode; sequence: number }) {
  const { pathname, search } = useLocation();
  const fromReading = pathname + search;
  return <section className="capability-content" id="capability-active-preview" aria-label="能力预览">
    <div className="preview-heading"><h2>{node.label}</h2>{node.level && <span className="level">{node.level}</span>}</div>
    {node.definition && <p>{node.definition}</p>}
    {node.ref ? <CapabilityEvidence reference={node.ref} sequence={sequence} fromReading={fromReading} />
      : node.nodeKind === CAPABILITY_NODE_KIND.planned ? <Status value={CAPABILITY_NODE_KIND.planned} />
        : <Link to={`/domains/${node.domain}?release=${sequence}`} state={{ fromReading }}>查看领域百科</Link>}
  </section>;
}

function CapabilityEvidence({ reference, sequence, fromReading }: { reference: Ref; sequence: number; fromReading: string }) {
  const entry = useReading<Detail>(detailPath(reference.id, reference.version, sequence));
  return <ReadResult state={entry}>{(detail) => <>
    <div className="preview-section"><h3>适用范围</h3><p>{detail.scope || detail.summary}</p></div>
    <Link to={knowledgeHref(reference, sequence)} state={{ fromReading }}>查看完整知识 <Icon name="arrow" size={15} /></Link>
    {detail.relations.length > 0 && <div className="preview-section"><h3>关联知识</h3>
      <RelatedLinks entries={detail.relations} release={sequence} fromReading={fromReading} />
    </div>}
    <details className="preview-section"><summary>来源与知识状态</summary>
      <p><Status value="CANDIDATE" /> · 发行 {sequence} · {new Set(detail.claims.flatMap((claim) => claim.sources.map((source) => source.url))).size} 项可访问来源</p>
      <ul className="v2-reading-list">{detail.claims.map((claim) => <li key={claim.key}>{claim.text}<small>{claim.level}</small></li>)}</ul>
    </details>
  </>}</ReadResult>;
}

function TopicCapabilities({ page, sequence, params, change }: {
  page: TopicPage; sequence: number; params: URLSearchParams; change: SetMapContext;
}) {
  const navigation = useNavigationType();
  const location = useLocation();
  const nodes = useMemo(() => {
    const flat: CapabilityNode[] = [];
    function visit(node: TreeNode, parentKey: string) {
      const ref = node.card ? { id: node.card.id, version: node.card.version, workspace: "reference" } : undefined;
      flat.push({ key: node.stableKey, parentKey, label: node.title, level: node.level, definition: node.definition,
        nodeKind: ref ? CAPABILITY_NODE_KIND.knowledge : CAPABILITY_NODE_KIND.planned, hasChildren: node.children.length > 0, ref });
      node.children.forEach((child) => visit(child, node.stableKey));
    }
    for (const domain of page.domains) {
      const key = `${page.topic.key}.${domain.key}`;
      flat.push({ key, parentKey: null, label: domain.title, level: "L0", definition: domain.definition,
        nodeKind: CAPABILITY_NODE_KIND.group, hasChildren: domain.nodes.length > 0, domain: domain.key });
      domain.nodes.forEach((child) => visit(child, key));
    }
    return flat;
  }, [page]);
  if (!nodes.length) return <Feedback message="此专题暂无能力树。" />;
  return <CapabilityDirectory nodes={nodes} params={params} change={change}
    restoreFocus={navigation === "POP" || location.state?.restoreCapability === true}
    renderPreview={(node) => <CapabilityPreview key={node.key} node={node} sequence={sequence} />} />;
}

function MapDiscoveryFrame({ className = "", children }: { className?: string; children: ReactNode }) {
  return mapDiscoveryEnabled
    ? <div className={className ? `v2-map-discovery ${className}` : "v2-map-discovery"}>{children}</div>
    : <>{children}</>;
}

function TopicView({ page, sequence }: { page: TopicPage; sequence: number }) {
  const [params, setParams] = useSearchParams();
  const tabs = [{ key: "systems", label: "系统导航" }, { key: "tree", label: "业务能力树" }, { key: "flow", label: "业务流程" }] as const;
  const view = tabs.find((item) => item.key === params.get("view"))?.key || (params.has("node") ? "tree" : "systems");
  const change: SetMapContext = (patch, replace = false) => setParams((previous) => {
    const next = new URLSearchParams(previous);
    for (const [key, value] of Object.entries(patch)) {
      if (value === null) next.delete(key);
      else next.set(key, value);
    }
    return next;
  }, { replace });
  if ((view === "tree" || view === "flow") && !params.has("release")) {
    const pinned = new URLSearchParams(params);
    pinned.set("release", String(sequence));
    return <Navigate replace to={{ search: "?" + pinned }} />;
  }
  const picker = <Segmented aria-label="专题视图" value={view} options={tabs.map(({ key, label }) => ({ value: key, label }))}
    onChange={(next) => change({ release: String(sequence), view: next })} />;
  return <MapDiscoveryFrame className="v2-map-topic">
    <PageHeader title={page.topic.title} description={page.topic.scope}
      eyebrow={<Link to={mapHref("atlas", sequence)}>业务地图</Link>} actions={<span className="quiet-label">探索发行 {sequence}</span>} />
    {mapDiscoveryEnabled ? <div className="v2-map-view-picker">{picker}</div> : picker}
    {view === "systems" && <V2MapModules groups={page.groups} topic={page.topic.key} sequence={sequence} params={params} change={change} />}
    {view === "tree" && <TopicCapabilities key={page.topic.key + "@" + sequence} page={page} sequence={sequence} params={params} change={change} />}
    {view === "flow" && <TopicFlows page={page} sequence={sequence} params={params} change={change} />}
    {page.related.length > 0 && <section className="workspace-panel"><h2>关联专题</h2>
      <ul className={mapDiscoveryEnabled ? "v2-map-related-topics" : "v2-reading-list"}>{page.related.map((item) => <li key={item.key}>
        <Link to={mapHref(item.key, sequence, view)}>{item.title}</Link>
      </li>)}</ul>
    </section>}
  </MapDiscoveryFrame>;
}

function MapDirectory({ sequence, topics }: { sequence: number; topics: Topic[] }) {
  const [params, setParams] = useSearchParams();
  const { state } = useLocation();
  const query = params.get("topicQuery") || "";
  const text = query.trim().toLocaleLowerCase();
  const visible = text ? topics.filter((topic) =>
    [topic.title, topic.scope].some((value) => value?.toLocaleLowerCase().includes(text))) : topics;
  function updateQuery(value: string) {
    const next = new URLSearchParams(params);
    if (value) next.set("topicQuery", value);
    else next.delete("topicQuery");
    setParams(next, { replace: true, state, preventScrollReset: true });
  }
  return <div className="v2-map-discovery">
    <PageHeader title="业务地图" description="按专题查看系统模块、能力层级和业务流程。"
      actions={<>
        <span className="quiet-label">探索发行 {sequence}</span>
        <Link className="button" to={industrySolutionsHref(sequence)}><Icon name="globe" /> 行业解决方案</Link>
      </>} />
    <section className="workspace-panel v2-map-directory" aria-label="业务专题目录">
      <div className="v2-map-directory-bar">
        <div><h2>专题目录</h2>
          <p role="status">{text ? `匹配 ${visible.length} 个专题` : `共 ${topics.length} 个专题`}</p>
        </div>
        <Input aria-label="搜索业务专题" placeholder="专题名称或业务范围" prefix={<Icon name="search" />}
          allowClear maxLength={128} value={query} onChange={(event) => updateQuery(event.target.value)} />
      </div>
      {visible.length ? <ul className="v2-map-directory-grid">
        {visible.map((topic) => <li key={topic.key}>
          <Link className="v2-map-directory-card" to={mapHref(topic.key, sequence)} aria-label={topic.title}>
            <span className="v2-map-topic-icon"><Icon name={TOPIC_ICON[topic.key] || "atlas"} size={21} /></span>
            <div><h3>{topic.title}</h3>{topic.scope && <p>{topic.scope}</p>}</div>
            <Icon name="chevron" size={16} />
          </Link>
        </li>)}
      </ul> : <Feedback message={text ? "没有匹配的专题。" : "该发行暂无可阅读的专题。"}>
        {text && <button className="button" onClick={() => updateQuery("")}>清除搜索</button>}
      </Feedback>}
    </section>
  </div>;
}

function MapScreen() {
  const { topic = "atlas" } = useParams();
  const [params] = useSearchParams();
  const release = params.get("release");
  const showSolutions = topic === "atlas" && params.get("view") === "solutions";
  const request = new URLSearchParams();
  if (release !== null) request.set("release", release);
  if (params.get("view") === "flow") request.set("flowOptions", "true");
  const map = useReading<MapPage>(`/maps/${encodeURIComponent(topic)}${request.size ? "?" + request : ""}`, !showSolutions);
  if (showSolutions) return <MapDiscoveryFrame><IndustrySolutions release={release} /></MapDiscoveryFrame>;
  return <ReadResult state={map}>{(page) => page.selected ? <TopicView page={page.selected} sequence={page.sequence} />
    : mapDiscoveryEnabled ? <MapDirectory sequence={page.sequence} topics={page.topics} /> : <>
    <PageHeader title="业务地图" description="按专题查看系统模块、能力层级和业务流程。"
      actions={<>
        <span className="quiet-label">探索发行 {page.sequence}</span>
        <Link className="button" to={industrySolutionsHref(page.sequence)}>行业解决方案</Link>
      </>} />
    <div className="v2-reading-topics">
      {page.topics.map((item) => <section className="workspace-panel" key={item.key}>
        <h2><Link to={mapHref(item.key, page.sequence)}>{item.title}</Link></h2><p>{item.scope}</p>
      </section>)}
    </div>
  </>}</ReadResult>;
}

function DomainAt({ sequence, code }: { sequence: string; code: string }) {
  const state = useReading<DomainPage>(`/releases/${encodeURIComponent(sequence)}/domains/${encodeURIComponent(code)}`);
  const { state: locationState } = useLocation();
  const [params, setParams] = useSearchParams();
  const type = params.get("type");
  return <ReadResult state={state}>{(domain) => {
    const types = [...new Set(domain.cards.map((card) => card.type))];
    const selected = domain.cards.filter((card) => !type || card.type === type);
    return <MapDiscoveryFrame className="v2-map-domain">
      <PageHeader title={domain.title} description={domain.definition} eyebrow={<ReadingOrigin release={domain.sequence} />}
        actions={<span className="quiet-label">L0 业务领域 · 发行 {domain.sequence}</span>} />
      <div className="domain-content">
        <div>
          <div className="section-head"><h2>领域知识</h2>
            <Select aria-label="筛选知识类型" value={type ?? ""} virtual={false} options={[
              { value: "", label: "全部类型" }, ...types.map((value) => ({ value, label: TYPE[value] || value })),
            ]} onChange={(value) => setParams((previous) => {
              const next = new URLSearchParams(previous);
              if (value) next.set("type", value);
              else next.delete("type");
              return next;
            }, { replace: true, state: locationState })} />
          </div>
          {selected.length ? <CardList cards={selected} release={domain.sequence} fromReading={locationState?.fromReading} />
            : <Feedback message="当前范围暂无可阅读的知识。" />}
        </div>
        <aside className="side-info">
          <h2>建设缺口</h2>
          {domain.gaps.length ? <ul>{domain.gaps.map((gap, index) => <li key={index}>{gap}</li>)}</ul> : <p>暂无登记的目录缺口。</p>}
          <h2>收录专题</h2>
          <ul className="v2-reading-list">{domain.topics.map((topic) => <li key={topic.key}>
            <Link to={mapHref(topic.key, domain.sequence, "tree")}>{topic.title}</Link>
          </li>)}</ul>
        </aside>
      </div>
    </MapDiscoveryFrame>;
  }}</ReadResult>;
}

function DomainScreen() {
  const { code = "" } = useParams();
  const [params] = useSearchParams();
  const release = params.get("release");
  const head = useReading<MapPage>("/maps/atlas", release === null);
  if (release !== null) return <DomainAt code={code} sequence={release} />;
  return <ReadResult state={head}>{(page) => <Navigate replace to={`?release=${page.sequence}`} />}</ReadResult>;
}

function RelatedLinks({ entries, release, fromReading, purpose }: { entries: Related[]; release: number; fromReading?: string; purpose?: string }) {
  return <ul className="v2-reading-list">
    {entries.map((entry, index) => <li key={`${entry.id}@${entry.version}:${entry.type}:${index}`}>
      <Link to={knowledgeHref(entry, release, purpose)} state={fromReading ? { fromReading } : undefined}>{entry.title}</Link>
      <small>{entry.outgoing ? "下游" : "上游"} · {relationType[entry.type] || "关联"} · v{entry.version}</small>
      {entry.reason && <p>{entry.reason}</p>}
    </li>)}
  </ul>;
}

function flowKey(card: Ref) { return `${card.id}@${card.version}`; }

function TopicFlows({ page, sequence, params, change }: {
  page: TopicPage; sequence: number; params: URLSearchParams; change: SetMapContext;
}) {
  const kind = params.get("kind") || ALL_FLOW_KINDS;
  const requested = params.get("flow");
  const options = page.flowOptions || {};
  const query = params.get("q") || "";
  const inTopic = page.flows.filter((card) => kind === ALL_FLOW_KINDS || options[flowKey(card)]?.kind === kind)
    .sort((left, right) => Number(!!options[flowKey(right)]?.primary) - Number(!!options[flowKey(left)]?.primary));
  const selected = requested ? inTopic.find((flow) => flowKey(flow) === requested) : inTopic[0];
  if (!page.flows.length) return <Feedback message="此专题暂无可阅读的流程。" />;
  const flows = inTopic.map((card) => <button className="flow-directory-item" key={flowKey(card)} aria-pressed={selected === card}
    onClick={() => change({ flow: flowKey(card), step: null, diagram: null })}>
    <Icon name="branch" size={16} /><span>{card.title}</span>
    {options[flowKey(card)] && <small>{FLOW_KINDS[options[flowKey(card)]!.kind]}</small>}
  </button>);
  return <div className="flow-workspace">
    <section className="flow-directory" aria-label="流程目录">
      <div className="flow-directory-title"><h2>流程目录</h2>
        {mapDiscoveryEnabled && <span className="quiet-label">{inTopic.length} 条流程</span>}
        <Select aria-label="筛选流程类别" virtual={false} value={kind} onChange={(value) => change({
          kind: value === ALL_FLOW_KINDS ? null : value, flow: null, step: null, diagram: null,
        })} options={[{ value: ALL_FLOW_KINDS, label: "全部链路" }, ...Object.entries(FLOW_KINDS)
          .filter(([value]) => Object.values(options).some((item) => item.kind === value))
          .map(([value, label]) => ({ value, label }))]} />
      </div>
      <div className="v2-flow-search">
        <Input.Search key={query} defaultValue={query} allowClear maxLength={128} aria-label="搜索已发行流程"
          placeholder="流程名称或业务关键词" onSearch={(value) => change({ q: value.trim() || null })} />
        {query && <FlowMatches sequence={sequence} query={query} cards={page.flows} choose={(flow) => change({
          kind: null, flow: flowKey(flow), step: null, diagram: null,
        })} />}
      </div>
      {mapDiscoveryEnabled && flows.length > 0
        ? <div className="v2-map-flow-list" role="region" aria-label="本专题流程列表" tabIndex={0}>{flows}</div>
        : flows}
    </section>
    {selected ? <FlowAt reference={selected} sequence={sequence} params={params} change={change} />
      : <Feedback message={requested ? "所选流程在此发行中不可阅读。" : "此类别暂无流程知识。"} />}
  </div>;
}

function FlowMatches({ sequence, query, cards, choose }: {
  sequence: number; query: string; cards: Card[]; choose: (card: Card) => void;
}) {
  const result = useReading<{ references: { knowledgeId: string; version: number }[] }>(
    `/releases/${sequence}/search?q=${encodeURIComponent(query)}`,
  );
  return <section className="preview-section" aria-label="流程搜索结果"><h3>本专题匹配结果</h3>
    <ReadResult state={result} errors={flowSearchMessages}>{({ references }) => {
      const byRef = new Map(cards.map((card) => [flowKey(card), card]));
      const matches = references.flatMap((ref) => byRef.get(`${ref.knowledgeId}@${ref.version}`) || []);
      return matches.length ? <ul className="v2-reading-list">{matches.map((card) => <li key={flowKey(card)}>
        <button className="text-button" onClick={() => choose(card)}>{card.title}</button>
      </li>)}</ul> : <p>本专题无匹配流程，可从下方目录选择。</p>;
    }}</ReadResult>
  </section>;
}

function FlowAt({ reference, sequence, params, change }: {
  reference: Ref; sequence: number; params: URLSearchParams; change: SetMapContext;
}) {
  const entry = useReading<Detail>(detailPath(reference.id, reference.version, sequence));
  return <ReadResult state={entry}>{(detail) => <PublishedFlow detail={detail} params={params} change={(patch) => change({
    flow: flowKey(reference), ...patch,
  }, true)} />}</ReadResult>;
}

function PublishedFlow({ detail, params, change, embedded }: {
  detail: Detail; params: URLSearchParams; change: SetMapContext; embedded?: boolean;
}) {
  const ref = { id: detail.reference.knowledgeId, version: detail.reference.version, workspace: "reference" };
  const model: FlowArticleDetail = {
    summary: { ref, title: detail.title, summary: detail.summary }, release: { sequence: detail.reference.sequence },
    sections: Object.entries(detail.sections).map(([key, text]) => ({ key, text })),
    relations: detail.relations.map(({ id, version, title, outgoing, type }) => {
      const peer = { id, version, workspace: "reference" };
      const current = { ref, title: detail.title };
      const other = { ref: peer, title };
      const [source, target] = outgoing ? [current, other] : [other, current];
      return { source: source.ref, sourceTitle: source.title, target: target.ref, targetTitle: target.title, type };
    }),
  };
  return <FlowArticle detail={model} spec={detail.flow?.presentation || undefined} embedded={embedded}
    selectedIndex={Number(params.get("step") || 0)} setStep={(step) => change({ step: String(step) })}
    display={params.get("diagram")} setDisplay={(diagram) => change({ diagram: diagram === "sequence" ? null : diagram })} />;
}

function VersionCompare({ entry, versions }: { entry: Detail; versions: Version[] }) {
  const [baseline, setBaseline] = useState("");
  const picked = versions.find((version) => String(version.version) === baseline);
  const { knowledgeId, version, sequence } = entry.reference;
  const path = detailPath(knowledgeId, version, sequence);
  const baselineQuery = new URLSearchParams({ purpose: entry.purpose });
  if (picked) {
    baselineQuery.set("baseRelease", String(picked.sequence));
    baselineQuery.set("baseVersion", String(picked.version));
  }
  const diff = useReading<Change[]>(path + "/diff?" + baselineQuery, !!picked);
  return <details><summary>比较原始文本字段</summary>
    <label>基准版本{" "}<select value={baseline} onChange={(event) => setBaseline(event.target.value)}>
      <option value="">请选择</option>
      {versions.map((candidate) => <option key={candidate.version} value={candidate.version}>
        v{candidate.version} · 发行 {candidate.sequence}
      </option>)}
    </select></label>
    {picked && <ReadResult state={diff}>{(changes) => changes.length ? <div className="v2-reading-stack">
      {changes.map((change) => {
        const key = change.path.replace(/^body\//, "");
        return <section className="v2-reading-article" key={change.path}>
          <h3>{knowledgeFieldLabel(key)}</h3>
          <div className="v2-reading-topics">
            <div><strong>v{picked.version}</strong><p>{change.before ?? "此版本没有该字段"}</p></div>
            <div><strong>v{version}</strong><p>{change.after ?? "此版本没有该字段"}</p></div>
          </div>
        </section>;
      })}
    </div> : <p>所选版本的原始文本字段一致。</p>}</ReadResult>}
  </details>;
}

function sourceUrl(value: string) {
  try {
    const url = new URL(value);
    return url.protocol === "https:" && !url.username && !url.password ? url.href : null;
  } catch {
    return null;
  }
}

function Content({ entry }: { entry: Detail }) {
  const location = useLocation();
  const [params, setParams] = useSearchParams();
  const { reference: { knowledgeId, sequence, version } } = entry;
  const purpose = entry.purpose;
  const formal = purpose === "SYSTEM_PLAN" || purpose === "FORMAL_REVIEW";
  const searchQuery = readSearchOrigin(location.state?.searchOriginKey)?.question ?? "";
  const ask = purpose === "EXPLORATION" ? <AssistantDraftAction label="用此知识问 AI"
    draft={{ sequence, question: searchQuery, reference: { knowledgeId, version } }} /> : null;
  const raw = params.get("representation") === "RAW";
  const choosePurpose = (next: string) => setParams((previous) => {
    const search = new URLSearchParams(previous);
    const formalNext = next === "SYSTEM_PLAN" || next === "FORMAL_REVIEW";
    if (formal !== formalNext) search.delete("release");
    search.set("purpose", next);
    return search;
  }, { state: location.state });
  const sections = Object.entries(entry.sections).filter(([key]) => !entry.flow || (key !== "steps" && key !== "branches"));
  const otherVersions = entry.versions.filter((item) => item.version !== version);
  const revision = import.meta.env.VITE_BIZATLAS_V2_GOVERNANCE === "true" && !formal
    ? <RevisionEntry reference={entry.reference} type={entry.type} classification={entry.draftClassification} />
    : null;
  const settings = <section className="context-band" aria-label="知识阅读设置">
      <Select aria-label="阅读用途" value={purpose} virtual={false} onChange={choosePurpose} options={[
        { value: "EXPLORATION", label: "探索阅读" }, { value: "RESEARCH", label: "研究参考" },
        { value: "DESIGN_REFERENCE", label: "产品设计参考" }, { value: "SYSTEM_PLAN", label: "系统规划（正式）" },
        { value: "FORMAL_REVIEW", label: "正式评审" },
      ]} />
      <Segmented aria-label="正文模式" options={[{ label: "完整阅读", value: "RESOLVED" }, { label: "查看原文", value: "RAW" }]}
        value={raw ? "RAW" : "RESOLVED"} onChange={(value) => setParams((previous) => {
          const next = new URLSearchParams(previous);
          next.set("representation", value);
          return next;
        }, { replace: true, state: location.state })} />
    </section>;
  const hasAssets = entry.researchIllustration || entry.authoredContent?.blocks?.length || entry.authoredContent?.images.length;
  const assets = hasAssets ? <>
    <PublishedMedia reference={entry.reference} purpose={purpose} content={entry.authoredContent ?? undefined} />
    {entry.researchIllustration && <ResearchIllustration entry={entry} />}
  </> : null;
  const flow = entry.flow && <PublishedFlow detail={entry} params={params} embedded change={(patch) => setParams((previous) => {
    const next = new URLSearchParams(previous);
    for (const [key, value] of Object.entries(patch)) {
      if (value === null) next.delete(key);
      else next.set(key, value);
    }
    return next;
  }, { replace: true, state: location.state })} />;
  const evidence = entry.claims.length > 0 && <section className="workspace-panel"><h2>关键陈述与来源</h2>
    <ul className="v2-reading-list">{entry.claims.map((claim) => <li key={claim.key}>
      <p>{claim.text}</p><small>声明证据等级 {claim.level}</small>
      {claim.sources.map((source, index) => {
        const href = sourceUrl(source.url);
        return href && <div key={index}>
          <a href={href} target="_blank" rel="noreferrer">{source.title || "查看来源"}</a>
          {source.locator && <small>{source.locator}</small>}
        </div>;
      })}
    </li>)}</ul>
  </section>;
  const history = <section className="workspace-panel"><h2>版本历史</h2>
    <ul className="v2-reading-list">{entry.versions.map((past) => <li key={past.version}>
      {past.version === version ? <span>v{past.version} · 当前阅读版本</span>
        : <Link to={knowledgeHref({ id: knowledgeId, version: past.version }, past.sequence, purpose)}>阅读 v{past.version}</Link>}
    </li>)}</ul>
    {otherVersions.length > 0 && <VersionCompare entry={entry} versions={otherVersions} key={sequence + ":" + version} />}
  </section>;
  const related = entry.relations.length
    ? <RelatedLinks entries={entry.relations} release={sequence} purpose={purpose} />
    : null;
  if (usesKnowledgeReader(location.pathname, location.search)) {
    const [main] = knowledgePanels(entry.type);
    const isUx = entry.type === "UX_PATTERN";
    const ux = isUx ? uxKnowledgeInfo(entry) : null;
    const panels = isUx
      ? uxKnowledgePanels({ entry, media: assets,
        bodyField: (name, icon, body) => <KnowledgeField entry={entry} name={name} icon={icon}>{body}</KnowledgeField> })
      : [{ ...main, content: <TypedKnowledgeContent entry={entry} panel={main} flow={flow} media={assets} /> }];
    return <KnowledgeReader entry={entry} panels={panels} facts={ux?.facts ?? knowledgeFacts(entry, main)}
      path={ux?.path} keyInfo={ux?.aside} icon={isUx ? "window" : main.icon}
      settings={settings} revision={revision} ask={ask} evidence={evidence} history={history}
      related={related} origin={<ReadingOrigin release={sequence} />} />;
  }
  return <>
    <PageHeader title={entry.title} description={entry.summary}
      eyebrow={<ReadingOrigin release={sequence} />}
      actions={<>
        <span className="quiet-label">{TYPE[entry.type] || entry.type} · v{version} · {formal ? "正式发行" : "探索发行"} {sequence}</span>
        {ask}
        {revision}
      </>} />
    {settings}
    <div className="v2-reading-stack">
      {flow}
      {entry.designExample && <DesignPreview sample={entry.designExample} title={entry.title} release={sequence} purpose={purpose} />}
      {entry.partial && <Feedback message="部分继承内容当前不可读取。" />}
      {(entry.scope || sections.length > 0) && <article className="workspace-panel v2-reading-article"><h2>知识正文</h2>
        {entry.scope && <section><h3>适用范围</h3><p>{entry.scope}</p></section>}
        {sections.filter(([key]) => key !== "scope" || !entry.scope).map(([key, value]) =>
          <section key={key}><h3>{fields[key] || key}</h3><p>{value}</p>
            {entry.inherited[key] && <Link to={knowledgeHref({ id: entry.inherited[key].knowledgeId,
              version: entry.inherited[key].version }, sequence, purpose)}>查看继承来源</Link>}
          </section>)}
      </article>}
      {assets}
      <section className="workspace-panel"><h2>关联知识</h2>
        {related ?? <p>此版本暂无可读的关联知识。</p>}
      </section>
      {evidence}
      {history}
    </div>
  </>;
}

function ResearchIllustration({ entry }: { entry: Detail }) {
  const [failed, setFailed] = useState(false);
  const image = entry.researchIllustration;
  if (!image) return null;
  const source = publishedResearchIllustration(entry.reference, image.assetId);
  return <figure className="workspace-panel v2-reading-figure">
    <figcaption>{image.title} {(!failed) && <a href={source} target="_blank" rel="noopener">打开原图</a>}</figcaption>
    {failed ? <Feedback message="当前无法读取研究插图。" /> : <img src={source} alt={image.alt} onError={() => setFailed(true)} />}
  </figure>;
}

function KnowledgeAt({ sequence, id, version, purpose, representation }: {
  sequence: string; id: string; version: string; purpose: string; representation: string;
}) {
  const args = new URLSearchParams({ purpose, representation });
  const entry = useReading<Detail>(detailPath(id, version, sequence) + "?" + args);
  return <ReadResult state={entry}>{(detail) => <Content entry={detail} />}</ReadResult>;
}

function KnowledgeScreen() {
  const [params] = useSearchParams();
  const location = useLocation();
  const { id = "", version } = useParams();
  const release = params.get("release");
  const purpose = params.get("purpose") ?? "EXPLORATION";
  const representation = params.get("representation") ?? "RESOLVED";
  const query = new URLSearchParams({ purpose });
  if (release !== null) query.set("release", release);
  const head = useReading<{ sequence: number; version: number }>(`/current/${encodeURIComponent(id)}?${query}`, !release || !version);
  if (release !== null && version) return <KnowledgeAt id={id} version={version} sequence={release} purpose={purpose} representation={representation} />;
  return <ReadResult state={head}>{(exact) => {
    const target = new URLSearchParams(params);
    target.set("release", String(exact.sequence));
    return <Navigate replace state={location.state} to={`/knowledge/${id}/${version ?? exact.version}?${target}`} />;
  }}</ReadResult>;
}

export default function BrowserReading() {
  const { pathname, search, hash, state } = useLocation();
  const pilot = isPilotPage(pathname, search);
  return <div className="v2-reading">
    {!pilot && <header className="v2-reading-header"><nav aria-label="V2 工作空间">
      <Link className="v2-reading-brand" to={readingEnabled ? "/" : "/account"}><Icon name="atlas" />BizAtlas V2</Link>
      {readingEnabled && <><Link to="/search">搜索</Link>
        <Link to="/terms">术语</Link>
        <Link to="/map/atlas">业务地图</Link>
        <Link to="/design">产品设计</Link>
        {V2Planning && <Link to="/plan">系统规划</Link>}
        {V2AssistantHistory && <Link to="/assistant">业务助手</Link>}
      </>}
      {import.meta.env.VITE_BIZATLAS_V2_GOVERNANCE === "true" && <Link to="/manage">知识管理</Link>}
      {V2Account && <Link to="/account">我的账号</Link>}
    </nav></header>}
    <main className="v2-reading-main" id={pilot ? "v2-main" : undefined} tabIndex={pilot ? -1 : undefined}>
      <Routes>
        {readingEnabled && <Route path="/" element={<V2HomePage pilot={pilot} />} />}
        {readingEnabled && <Route path="/search" element={<V2SearchPage />} />}
        {readingEnabled && <Route path="/terms/:code?" element={<PublishedTerminology />} />}
        <Route path="/map" element={<Navigate replace to={{ pathname: "/map/atlas", search, hash }} state={state} />} />
        <Route path="/map/:topic" element={<MapScreen />} />
        <Route path="/domains/:code" element={<DomainScreen />} />
        <Route path="/knowledge/:id/:version?" element={<KnowledgeScreen />} />
        <Route path="/design" element={<PublishedDesignIndex />} />
        {V2Planning && <Route path="/plan" element={<V2Planning />} />}
        {V2AssistantHistory && <Route path="/assistant" element={<V2AssistantHistory />} />}
        {V2Account && <Route path="/account" element={<V2Account />} />}
        <Route path="*" element={<Feedback error message="请提供专题或精确知识版本。" />} />
      </Routes>
    </main>
  </div>;
}
