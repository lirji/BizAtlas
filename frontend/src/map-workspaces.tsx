import { atOrBelowBreakpoint } from "./styles/theme";
import { useEffect, useMemo, useRef, useState } from "react";
import { useInfiniteQuery } from "@tanstack/react-query";
import { Input, Select, Segmented } from "antd";
import { Link, useLocation } from "react-router";
import { api, refLink, useRead } from "./api";
import { CAPABILITY_NODE_KIND } from "./contracts";
import type { Detail, FlowPresentation, MapNode, MapResult, ModuleOverview, ModuleSummary, Ref, Summary } from "./contracts";
import { Feedback, Icon, Load, Status } from "./components/presentation";
import { StepGuide } from "./guided-reading";

const KNOWLEDGE_TYPES: Record<string, string> = {
  CAPABILITY: "业务能力", SCENARIO: "业务场景", FUNCTION: "系统功能", UX_PATTERN: "页面设计",
  RULE: "业务规则", FLOW: "业务流程", METRIC: "业务指标", DOMAIN_MODEL: "领域模型",
  ACCESS_PATTERN: "权限模式", TECHNIQUE: "技术参考", CHECK: "验收场景", CASE: "业务案例",
};
const DETAIL_TYPES = ["CAPABILITY", "SCENARIO", "FUNCTION", "UX_PATTERN", "RULE", "FLOW"];
const CAPABILITY_FILTER = { all: "all", readable: "readable", planned: "planned" } as const;
export const ALL_FLOW_KINDS = "ALL";
export const FLOW_KINDS: Record<string, string> = {
  FORWARD: "正向", REVERSE: "逆向", LIFECYCLE: "生命周期", CROSS_SYSTEM: "跨系统",
};
const exact = (ref: Ref) => ref.id + "@" + ref.version;
const sectionText = (detail: FlowArticleDetail, key: string) => detail.sections.find((s) => s.key === key)?.text || "";

type FlowRelationDetail = {
  summary: Pick<Summary, "ref">;
  release: Pick<Detail["release"], "sequence">;
  relations: Pick<Detail["relations"][number], "type" | "source" | "target" | "sourceTitle" | "targetTitle">[];
};
export type FlowArticleDetail = FlowRelationDetail & {
  summary: Pick<Summary, "ref" | "title" | "summary">;
  sections: Pick<Detail["sections"][number], "key" | "text">[];
};

export type SetMapContext = (patch: Record<string, string | null>, replace?: boolean) => void;

function KnowledgeLink({ reference, release, children }: { reference: Ref; release?: number; children: React.ReactNode }) {
  const location = useLocation();
  const purpose = new URLSearchParams(location.search).get("purpose");
  const target = refLink(reference, release);
  const href = purpose ? target + (release ? "&" : "?") + "purpose=" + encodeURIComponent(purpose) : target;
  return <Link to={href} state={{ fromMap: location.pathname + location.search }}>{children}</Link>;
}

function ModuleFacts({ module }: { module: ModuleSummary }) {
  return (
    <div className="module-facts">
      <span>{module.count} 项知识</span>
      <span>{module.counts?.FUNCTION ?? 0} 功能</span>
      <span>{module.counts?.UX_PATTERN ?? 0} 页面</span>
    </div>
  );
}

export function ModuleCatalog({
  data, params, change, topic, selected,
}: {
  data: MapResult; params: URLSearchParams; change: SetMapContext; topic: string; selected?: string | null;
}) {
  const query = params.get("mq") || "";
  const category = params.get("group") || "";
  const release = data.release?.sequence;
  const groups = data.moduleGroups || [];
  const allModules = groups.flatMap((g) => g.modules);
  const visible = groups
    .filter((g) => !category || g.title === category)
    .map((g) => ({ ...g, modules: g.modules.filter((m) => [m.title, m.description, m.key].some((value) => value?.toLowerCase().includes(query.trim().toLowerCase()))) }))
    .filter((g) => g.modules.length);
  const preview = allModules.find((m) => m.key === selected);
  const mainFlow = data.flows.find((item) => data.flowViews?.[exact(item.ref)]?.primary);
  const presentation = mainFlow && data.flowViews?.[exact(mainFlow.ref)];
  const counts = allModules.filter((m) => m.depth).length;

  return (
    <>
      {presentation && mainFlow && topic !== "atlas" && (
        <section className="topic-lifecycle" aria-label="业务链路概览">
          <div className="catalog-section-heading">
            <div><h2>业务链路</h2><p>{mainFlow.title}</p></div>
            <button className="button small" onClick={() => change({ view: "flow", flow: exact(mainFlow.ref), preview: null })}>查看业务流程 <Icon name="arrow" size={14} /></button>
          </div>
          <ol tabIndex={0} aria-label="链路阶段">
            {presentation.steps.map((step, index) => (
              <li key={step.label}><button onClick={() => change({ view: "flow", flow: exact(mainFlow.ref), step: String(index), preview: null })}>{step.label}</button></li>
            ))}
          </ol>
        </section>
      )}
      <div className="catalog-toolbar">
        <div>
          <h2>{topic === "atlas" ? "业务系统库" : "业务模块"}</h2>
          <p>{allModules.length} 个模块 · {groups.length} 个分组{counts > 0 && " · " + counts + " 个已评估深度"}</p>
        </div>
        <div className="catalog-filters">
          <Input allowClear aria-label="搜索业务模块" prefix={<Icon name="search" size={16} />} placeholder="模块名称、简介或标识" value={query}
            onChange={(e) => change({ mq: e.target.value || null, preview: null }, true)} />
          <Select aria-label="筛选模块分组" value={category} onChange={(value) => change({ group: value || null, preview: null }, true)}
            options={[{ value: "", label: "全部分组" }, ...groups.map((g) => ({ value: g.title, label: g.title }))]} />
        </div>
      </div>
      <div className={"catalog-grid-layout" + (preview ? " has-preview" : "")}>
        <div className="catalog-groups">
          {visible.map((group) => (
            <section key={group.title} className="catalog-group">
              <div className="catalog-group-title"><h3>{group.title}</h3><span>{group.modules.length} 个模块</span></div>
              <div className="catalog-tiles">
                {group.modules.map((module) => (
                  <button type="button" className="catalog-tile" key={module.key} aria-pressed={preview?.key === module.key}
                    onClick={() => change({ preview: preview?.key === module.key ? null : module.key })}>
                    <span className="catalog-tile-title"><strong>{module.title}</strong><Icon name="chevron" size={15} /></span>
                    {module.description && <span className="catalog-tile-description">{module.description}</span>}
                    <ModuleFacts module={module} />
                    {module.depth && <span className="depth-mark">{module.depth} 走查</span>}
                    {module.availability === "NO_READABLE_REFERENCE" && <span className="module-note">此发行无可读引用</span>}
                    {module.availability === "PLANNED" && <span className="module-note">待建设</span>}
                  </button>
                ))}
              </div>
            </section>
          ))}
          {!visible.length && <Feedback message={groups.length ? "没有匹配的业务模块" : "此发行可从能力树查看目录"}>
            {groups.length > 0 && <button className="button" onClick={() => change({ mq: null, group: null }, true)}>清除筛选</button>}
          </Feedback>}
        </div>
        {preview && <ModuleQuickView key={preview.key} module={preview} release={release} params={params} close={() => change({ preview: null })} />}
      </div>
    </>
  );
}

function ModuleQuickView({ module, release, params, close }: {
  module: ModuleSummary; release?: number; params: URLSearchParams; close: () => void;
}) {
  const topic = module.key.split(".")[1];
  const request = new URLSearchParams({ module: module.key });
  if (release) request.set("release", String(release));
  const detail = useRead<MapResult>("/maps/" + topic + "?" + request);
  const activeParams = new URLSearchParams(params);
  activeParams.delete("preview");
  activeParams.delete("view");
  activeParams.set("module", module.key);
  if (release) activeParams.set("release", String(release));
  const location = useLocation();
  const detailLink = "/map/" + topic + "?" + activeParams;
  const fromMap = location.pathname + location.search;
  const pane = useRef<HTMLElement>(null);
  useEffect(() => {
    if (atOrBelowBreakpoint("module")) pane.current?.scrollIntoView({ block: "start" });
  }, [module.key]);
  return (
    <aside ref={pane} className="module-quick" aria-label="模块快速预览">
      <div className="preview-heading"><div><span className="quiet-label">模块预览</span><h2>{module.title}</h2></div>
        <button className="icon-button" aria-label="关闭模块预览" onClick={close}>×</button>
      </div>
      {module.description && <p>{module.description}</p>}
      {module.depth && <span className="depth-mark">{module.depth} · 限定范围走查</span>}
      {release && <p className="preview-release">探索发行 {release}</p>}
      <Load state={detail}>
        {(result) => result.module && <ModuleBrief module={result.module} detailLink={detailLink} fromMap={fromMap} release={release} />}
      </Load>
      <Link to={detailLink} state={{ fromMap }} className="button primary">打开模块总览 <Icon name="arrow" size={15} /></Link>
    </aside>
  );
}

function ModuleBrief({ module, detailLink, fromMap, release }: {
  module: ModuleOverview; detailLink: string; fromMap: string; release?: number;
}) {
  return (
    <>
      {module.lifecycle.length > 0 && <section className="preview-section"><h3>生命周期</h3><p>{module.lifecycle.join(" → ")}</p></section>}
      <section className="preview-section">
        <h3>知识构成</h3>
        <div className="preview-counts">
          {DETAIL_TYPES.filter((key) => module.counts[key]).map((key) => (
            <Link key={key} to={detailLink + "#module-" + key} state={{ fromMap }}><span>{KNOWLEDGE_TYPES[key]}</span><strong>{module.counts[key]}</strong></Link>
          ))}
          {module.menus.length > 0 && <Link to={detailLink + "#module-menus"} state={{ fromMap }}><span>运营菜单</span><strong>{module.menus.length}</strong></Link>}
        </div>
        {!module.knowledge.length && <p>{module.availability === "NO_READABLE_REFERENCE" ? "当前发行无可读引用" : "暂无已建设知识"}</p>}
      </section>
      {module.dependencies.length > 0 && (
        <details className="preview-section"><summary>{module.dependencies.length} 条上下游依赖</summary>
          <ul>{module.dependencies.slice(0, 5).map((edge) => (
            <li key={exact(edge.source) + exact(edge.target)}>
              <KnowledgeLink reference={edge.source} release={release}>{edge.sourceTitle}</KnowledgeLink> → <KnowledgeLink reference={edge.target} release={release}>{edge.targetTitle}</KnowledgeLink>
            </li>
          ))}</ul>
        </details>
      )}
      {module.gaps.length > 0 && <details className="preview-section"><summary>{module.gaps.length} 项知识缺口</summary><ul>{module.gaps.map((gap) => <li key={gap}>{gap}</li>)}</ul></details>}
    </>
  );
}

function useCapabilityPages(data: MapResult, topic: string) {
  const endpoint = "/maps/" + topic + "?limit=50" + (data.release ? "&release=" + data.release.sequence : "");
  const tree = useInfiniteQuery({
    queryKey: ["map-capabilities", endpoint, data.taxonomyVersion],
    initialPageParam: undefined as string | undefined,
    initialData: !data.nextCursor ? { pages: [data], pageParams: [undefined] } : undefined,
    queryFn: ({ pageParam, signal }) => api<MapResult>(endpoint + (pageParam ? "&cursor=" + encodeURIComponent(pageParam) : ""), { signal }),
    getNextPageParam: (page) => page.nextCursor || undefined,
    staleTime: 0,
    retry: false,
  });
  useEffect(() => {
    // 后续页固定为首屏发行，避免新发布时把两个版本的能力树拼在一起。
    if (tree.hasNextPage && !tree.isFetching && !tree.isError) void tree.fetchNextPage();
  }, [tree.hasNextPage, tree.isFetching, tree.isError, tree.fetchNextPage]);
  return tree;
}

export function CapabilityExplorer({ data, topic, params, change }: {
  data: MapResult; topic: string; params: URLSearchParams; change: SetMapContext;
}) {
  const tree = useCapabilityPages(data, topic);
  const nodes = useMemo(() => tree.data?.pages.flatMap((page) => page.nodes) || data.nodes, [tree.data, data.nodes]);
  return <CapabilityDirectory nodes={nodes} params={params} change={change} pending={tree.hasNextPage || tree.isPending}
    retry={tree.isError ? () => { void tree.refetch(); } : undefined}
    renderPreview={(node) => <CapabilityPreview key={node.key} node={node} release={data.release?.sequence} />} />;
}

export type CapabilityNode = Pick<MapNode, "key" | "parentKey" | "label" | "definition" | "nodeKind" | "hasChildren" | "level" | "domain" | "ref" | "gap">;

export function CapabilityDirectory({ nodes, params, change, pending, retry, renderPreview, restoreFocus = false }: {
  nodes: CapabilityNode[];
  params: URLSearchParams;
  change: SetMapContext;
  pending?: boolean;
  retry?: () => void;
  renderPreview: (node: CapabilityNode) => React.ReactNode;
  restoreFocus?: boolean;
}) {
  const [opened, setOpened] = useState<Set<string>>(() => new Set(nodes.filter((node) => !node.parentKey).map((node) => node.key)));
  const query = params.get("nq") || "";
  const rawStatus = params.get("status");
  const status = rawStatus === CAPABILITY_FILTER.readable || rawStatus === CAPABILITY_FILTER.planned ? rawStatus : CAPABILITY_FILTER.all;
  const selected = params.get("capability") || params.get("node");
  const pick = nodes.find((node) => node.key === selected);
  const filtering = query.trim().length > 0 || status !== CAPABILITY_FILTER.all;
  const lookup = new Map(nodes.map((node) => [node.key, node]));
  const direct = new Set(nodes.filter((node) => {
    const text = [node.label, node.definition, node.ref?.id].join(" ").toLowerCase();
    return text.includes(query.trim().toLowerCase()) && (status === CAPABILITY_FILTER.all || (status === CAPABILITY_FILTER.readable ? !!node.ref : node.nodeKind === CAPABILITY_NODE_KIND.planned));
  }).map((node) => node.key));
  const included = new Set(direct);
  // 筛选仅强调实际命中，父节点用于保留定位路径。
  for (const key of direct) {
    let parent = lookup.get(key)?.parentKey;
    while (parent && !included.has(parent)) {
      included.add(parent);
      parent = lookup.get(parent)?.parentKey;
    }
  }
  const children = new Map<string | null, CapabilityNode[]>();
  for (const node of nodes) {
    if (filtering && !included.has(node.key)) continue;
    const list = children.get(node.parentKey) || [];
    list.push(node);
    children.set(node.parentKey, list);
  }
  useEffect(() => {
    if (!selected) return;
    const parents = new Map(nodes.map((node) => [node.key, node.parentKey]));
    if (!parents.has(selected)) return;
    setOpened((previous) => {
      const next = new Set(previous);
      let ancestor = parents.get(selected);
      while (ancestor) {
        next.add(ancestor);
        ancestor = parents.get(ancestor);
      }
      return next;
    });
    const frame = requestAnimationFrame(() => {
      const target = !restoreFocus && atOrBelowBreakpoint("compact") ? "capability-active-preview" : "cap-" + selected;
      if (restoreFocus) document.getElementById(target)?.querySelector<HTMLButtonElement>("button.tree-node-select")?.focus({ preventScroll: true });
      document.getElementById(target)?.scrollIntoView({ block: "nearest" });
    });
    return () => cancelAnimationFrame(frame);
  }, [nodes, selected, restoreFocus]);
  function toggle(key: string) {
    setOpened((previous) => {
      const next = new Set(previous);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });
  }
  function renderBranch(parent: string | null, level: number) {
    return (children.get(parent) || []).map((node) => {
      const open = filtering || opened.has(node.key);
      const matches = filtering && direct.has(node.key);
      const text = node.label;
      const index = query ? text.toLowerCase().indexOf(query.trim().toLowerCase()) : -1;
      return (
        <li key={node.key}>
          <div className={"capability-tree-row" + (selected === node.key ? " is-active" : "")} id={"cap-" + node.key} style={{ "--tree-depth": level } as React.CSSProperties}>
            {node.hasChildren ? (
              <button className="branch-control" aria-label={(open ? "折叠 " : "展开 ") + text} aria-expanded={open} onClick={() => toggle(node.key)} disabled={filtering}>
                {open ? "▾" : "▸"}
              </button>
            ) : <span className="branch-control"><Icon name={node.ref ? "branch" : "book"} size={13} /></span>}
            <button className="tree-node-select" aria-pressed={selected === node.key}
              onClick={() => {
                if (node.hasChildren && !open) toggle(node.key);
                change({ capability: node.key, node: null });
              }}>
              <span>{node.level && <small aria-hidden="true">{node.level} </small>}{index >= 0 ? <>{text.slice(0, index)}<mark>{text.slice(index, index + query.trim().length)}</mark>{text.slice(index + query.trim().length)}</> : text}</span>
              {node.nodeKind === CAPABILITY_NODE_KIND.planned && <small>待建设</small>}
              {matches && index < 0 && <small>匹配</small>}
            </button>
          </div>
          {open && children.has(node.key) && <ul>{renderBranch(node.key, level + 1)}</ul>}
        </li>
      );
    });
  }
  return (
    <div className="capability-workspace">
      <section className="capability-directory" aria-label="能力目录">
        <div className="capability-tools">
          <Input allowClear placeholder="节点名称、说明或标识" aria-label="搜索能力节点" value={query}
            prefix={<Icon name="search" size={15} />} onChange={(e) => change({ nq: e.target.value || null }, true)} />
          <Select aria-label="能力知识状态" value={status} virtual={false} onChange={(value) => change({ status: value === CAPABILITY_FILTER.all ? null : value }, true)}
            options={[{ value: CAPABILITY_FILTER.all, label: "全部节点" }, { value: CAPABILITY_FILTER.readable, label: "可阅读" }, { value: CAPABILITY_FILTER.planned, label: "待建设" }]} />
          <div className="tree-commands">
            <button className="text-button" disabled={filtering} onClick={() => setOpened(new Set(nodes.map((node) => node.key)))}>全部展开</button>
            <button className="text-button" disabled={filtering} onClick={() => setOpened(new Set())}>全部折叠</button>
            {filtering && <span>{direct.size} 个匹配{pending ? " · 加载中" : ""}</span>}
            {retry && <button className="text-button" onClick={retry}>重试加载</button>}
          </div>
        </div>
        <ul className="capability-branches">{renderBranch(null, 0)}</ul>
        {!children.get(null)?.length && <Feedback message={pending ? "正在加载能力节点" : "没有匹配的能力节点"} />}
      </section>
      <div className="capability-preview">
        {pick ? renderPreview(pick) : selected && !pending ? <Feedback message="所选能力在此发行中不可阅读。" /> : (
          <section className="capability-intro">
            <div className="workspace-symbol"><Icon name="branch" size={25} /></div>
            <h2>查看一项业务能力</h2><p>选择目录节点，阅读业务边界、关联场景、功能和规则。</p>
            <dl>
              <div><dt>可读能力</dt><dd>{nodes.filter((node) => node.ref).length}</dd></div>
              <div><dt>待建设能力</dt><dd>{nodes.filter((node) => node.nodeKind === CAPABILITY_NODE_KIND.planned).length}</dd></div>
            </dl>
            {pending && <p role="status">正在加载剩余节点</p>}
            {!pending && <p className="muted">目录节点与业务模块分别组织。同一模块可已有知识，下属能力仍处于待建设状态。</p>}
          </section>
        )}
      </div>
    </div>
  );
}

function CapabilityPreview({ node, release }: { node: CapabilityNode; release?: number }) {
  return (
    <section className="capability-content" id="capability-active-preview" aria-label="能力预览">
      <div className="preview-heading">
        <div><span className="quiet-label">{node.nodeKind === CAPABILITY_NODE_KIND.group ? "业务领域" : "能力详情"}</span><h2>{node.label}</h2></div>
        {node.level && <span className="level">{node.level}</span>}
      </div>
      {node.definition && <p>{node.definition}</p>}
      {node.ref ? <CapabilityDetail reference={node.ref} release={release} hasDefinition={!!node.definition} /> : (
        <div className="preview-section">
          {node.nodeKind === CAPABILITY_NODE_KIND.planned ? <><Status value={CAPABILITY_NODE_KIND.planned} /><p>{node.gap || "此目录节点尚无可读能力卡片。"}</p></> :
            node.domain && <Link className="button" to={"/domains/" + node.domain + (release ? "?release=" + release : "")}>查看领域百科</Link>}
        </div>
      )}
    </section>
  );
}

function detailPath(reference: Ref, release?: number) {
  return "/knowledge/" + encodeURIComponent(reference.id) + "/versions/" + reference.version + (release ? "?release=" + release : "");
}

function CapabilityDetail({ reference, release, hasDefinition }: { reference: Ref; release?: number; hasDefinition: boolean }) {
  const state = useRead<Detail>(detailPath(reference, release));
  return (
    <Load state={state}>
      {(detail) => (
        <>
          {!hasDefinition && <p>{detail.summary.summary}</p>}
          <div className="preview-section"><h3>适用范围</h3><p>{detail.scope}</p></div>
          <RelatedKnowledge detail={detail} />
          <details className="preview-section">
            <summary>来源与知识状态</summary>
            <p><Status value={detail.summary.channel === "EXPLORE" ? "CANDIDATE" : detail.summary.lifecycle} /> <Status value={detail.summary.evidenceStatus} /></p>
            <p>{new Set(detail.claims.flatMap((claim) => claim.evidence.map((entry) => entry.sourceKey))).size} 项可访问来源 · 发行 {detail.release.sequence}</p>
          </details>
          <div className="capability-footer"><KnowledgeLink reference={reference} release={release}>查看完整知识 <Icon name="arrow" size={15} /></KnowledgeLink></div>
        </>
      )}
    </Load>
  );
}

function RelatedKnowledge({ detail }: { detail: FlowRelationDetail }) {
  const groups = new Map<string, { ref: Ref; title: string }[]>();
  const current = exact(detail.summary.ref);
  const types: Record<string, string> = {
    HAS_SCENARIO: "业务场景", REALIZED_BY: "系统功能", REQUIRES: "上下游依赖",
    CONTAINS: "业务能力", GOVERNS: "业务规则", DESIGNED_AS: "页面设计", IMPLEMENTED_BY: "实现参考",
    REFERENCES: "参考知识", VARIANT_OF: "继承来源", VALIDATED_BY: "验收场景",
  };
  for (const edge of detail.relations) {
    const outgoing = exact(edge.source) === current;
    const ref = outgoing ? edge.target : edge.source;
    const title = outgoing ? edge.targetTitle : edge.sourceTitle;
    const label = edge.type === "HAS_SCENARIO" && !outgoing ? "所属能力" : types[edge.type] || "其他关系";
    const entries = groups.get(label) || [];
    if (!entries.some((entry) => exact(entry.ref) === exact(ref))) entries.push({ ref, title });
    groups.set(label, entries);
  }
  return groups.size ? (
    <div className="preview-section related-preview">
      <h3>关联知识</h3>
      {[...groups].map(([label, entries]) => (
        <details key={label} open={groups.size === 1}>
          <summary>{label} <small>{entries.length}</small></summary>
          <ul>{entries.map((entry) => <li key={exact(entry.ref)}><KnowledgeLink reference={entry.ref} release={detail.release.sequence}>{entry.title}</KnowledgeLink></li>)}</ul>
        </details>
      ))}
    </div>
  ) : null;
}

export function FlowExplorer({ data, params, change }: { data: MapResult; params: URLSearchParams; change: SetMapContext }) {
  const kind = params.get("kind") || ALL_FLOW_KINDS;
  const priorities = (flow: Summary) => data.flowViews?.[exact(flow.ref)]?.primary ? 1 : 0;
  const matches = data.flows.filter((flow) => kind === ALL_FLOW_KINDS || data.flowViews?.[exact(flow.ref)]?.kind === kind)
    .sort((left, right) => priorities(right) - priorities(left));
  const picked = matches.find((flow) => exact(flow.ref) === params.get("flow"))
    || matches.find((flow) => data.flowViews?.[exact(flow.ref)]?.primary) || matches[0];
  if (!data.flows.length) return <Feedback message="此发行的专题暂无可读流程知识" />;
  const filterOptions = Object.entries(FLOW_KINDS).filter(([value]) => data.flows.some((flow) => data.flowViews?.[exact(flow.ref)]?.kind === value));
  return (
    <div className="flow-workspace">
      <section className="flow-directory" aria-label="流程目录">
        <div className="flow-directory-title">
          <h2>流程目录</h2>
          <Select aria-label="筛选流程类别" value={kind} onChange={(value) => change({ kind: value === ALL_FLOW_KINDS ? null : value, flow: null, step: null, diagram: null })}
            options={[{ value: ALL_FLOW_KINDS, label: "全部链路" }, ...filterOptions.map(([value, label]) => ({ value, label }))]} />
        </div>
        {matches.map((flow) => (
          <button className="flow-directory-item" aria-pressed={picked?.ref.id === flow.ref.id} key={exact(flow.ref)}
            onClick={() => change({ flow: exact(flow.ref), step: null, diagram: null })}>
            <Icon name="branch" size={16} /><span>{flow.title}</span>
            {data.flowViews?.[exact(flow.ref)] && <small>{FLOW_KINDS[data.flowViews[exact(flow.ref)]!.kind]}</small>}
          </button>
        ))}
      </section>
      {picked && <FlowDetail key={exact(picked.ref)} item={picked} release={data.release?.sequence}
        selectedIndex={Number(params.get("step") || 0)} setStep={(index) => change({ step: String(index) }, true)}
        display={params.get("diagram")} setDisplay={(value) => change({ diagram: value === "sequence" ? null : value }, true)} />}
      {!picked && <Feedback message="此类别暂无流程知识" />}
    </div>
  );
}

function FlowDetail({ item, release, selectedIndex, setStep, display, setDisplay }: {
  item: Summary; release?: number; selectedIndex: number; setStep: (index: number) => void;
  display: string | null; setDisplay: (value: string) => void;
}) {
  const state = useRead<Detail>(detailPath(item.ref, release));
  return <Load state={state}>{(detail) => (
    <FlowArticle detail={detail} spec={detail.flowView} selectedIndex={selectedIndex}
      setStep={setStep} display={display} setDisplay={setDisplay} />
  )}</Load>;
}

export function FlowArticle({ detail, spec, selectedIndex, setStep, display, setDisplay, embedded = false }: {
  detail: FlowArticleDetail;
  spec?: FlowPresentation;
  selectedIndex: number;
  setStep: (index: number) => void;
  display: string | null;
  setDisplay: (view: string) => void;
  embedded?: boolean;
}) {
  const item = detail.summary;
  const release = detail.release.sequence;
  const panel = useRef<HTMLElement>(null);
  const rail = useRef<HTMLOListElement>(null);
  function selectFlowStep(index: number) {
    setStep(index);
    if (atOrBelowBreakpoint("compact")) panel.current?.scrollIntoView({ block: "nearest" });
  }
  const original = sectionText(detail, "steps");
  const separator = spec?.separator === "SEMICOLON" ? /[；;]/ : /→/;
  const parts = original.split(separator).map((part) => part.trim()).filter(Boolean);
  const annotated = spec && parts.length === spec.steps.length ? spec : undefined;
  const steps = parts.length > 1 && (!spec || annotated) ? parts.map((text, index) => ({
    text, label: annotated?.steps[index]?.label || text, lane: annotated?.steps[index]?.lane,
  })) : [];
  const exceptionText = sectionText(detail, "branches");
  const exceptions = exceptionText.split(/[；;]/).map((part) => part.trim()).filter(Boolean);
  const idx = Number.isInteger(selectedIndex) && steps[selectedIndex] ? selectedIndex : 0;
  const active = steps[idx];
  const branchesFor = (index: number) => annotated?.branches
    .filter((branch) => branch.step === index && exceptions[branch.clause])
    .map((branch) => exceptions[branch.clause]!) || [];
  const lanes = [...new Set(steps.flatMap((step) => step.lane ? [step.lane] : []))];
  const transitions = annotated?.transitions?.filter((edge) => original.includes(edge.evidence) || exceptionText.includes(edge.evidence)) || [];
  const options = [
    { label: "流程图", value: "sequence" },
    ...(steps.length > 1 ? [{ label: "横向流程", value: "horizontal" }] : []),
    ...(lanes.length > 1 ? [{ label: "跨系统泳道", value: "lanes" }] : []),
    ...(transitions.length ? [{ label: "状态流转", value: "states" }] : []),
    { label: "原文", value: "source" },
  ];
  const view = options.some((option) => option.value === display) ? display! : "sequence";
  useEffect(() => {
    if (view !== "horizontal" || !rail.current) return;
    const selection = rail.current.querySelector("button[aria-pressed=true]");
    if (!selection) return;
    const bounds = rail.current.getBoundingClientRect();
    const selected = selection.getBoundingClientRect();
    if (selected.right > bounds.right) rail.current.scrollLeft += selected.right - bounds.right + 4;
    else if (selected.left < bounds.left) rail.current.scrollLeft += selected.left - bounds.left - 4;
  }, [view, idx]);
  const relatedRefs = new Set(annotated?.steps[idx]?.related || []);
  const guide = annotated?.steps[idx]?.guide;
  for (const link of guide?.links ?? []) relatedRefs.delete(link.ref);
  const related = detail.relations.map((edge) => exact(edge.source) === exact(item.ref)
    ? { ref: edge.target, title: edge.targetTitle }
    : { ref: edge.source, title: edge.sourceTitle }).filter((entry) => relatedRefs.has(exact(entry.ref)));
  return (
    <article className={embedded ? "flow-article flow-article-embedded" : "flow-article"}>
      {!embedded && <header>
        {annotated && <span className="quiet-label">{FLOW_KINDS[annotated.kind]}</span>}
        <h2>{item.title}</h2><p>{sectionText(detail, "startEnd") || item.summary}</p>
      </header>}
      <div className="flow-controls">
        <Segmented aria-label="流程呈现方式" options={options} value={view} onChange={(value) => setDisplay(String(value))} />
        {!embedded && <KnowledgeLink reference={item.ref} release={release}>查看知识卡片 <Icon name="arrow" size={14} /></KnowledgeLink>}
      </div>
      {(view === "source" || !steps.length) ? (
        <section className="flow-source">
          {!steps.length && <p className="flow-data-gap">当前缺少可确认的结构化步骤，保留流程原文。</p>}
          <h3>执行步骤</h3><p>{original || "此知识暂无执行步骤。"}</p>
          {exceptionText && <><h3>异常与补偿</h3><p>{exceptionText}</p></>}
        </section>
      ) : view === "states" && transitions.length ? (
        <section className="state-graph" aria-label="状态流转图">
          <h3>可确认的状态流转</h3>
          {transitions.map((edge) => <div key={JSON.stringify([edge.from, edge.to, edge.evidence])} className="state-transition">
            <strong>{edge.from}</strong><span>{edge.evidence}<Icon name="arrow" size={16} /></span><strong>{edge.to}</strong>
          </div>)}
          <p>只显示此流程正文可确认的状态和触发条件。</p>
        </section>
      ) : (
        <>
          <div className={"flow-graph-panel" + (view === "lanes" ? " is-swimlane" : view === "horizontal" ? " is-horizontal" : "")
              + (guide ? " has-guide" : "")}>
            {view === "lanes" && lanes.length > 1 ? (
              <div className="lane-scroll" tabIndex={0} aria-label="跨系统泳道，可横向滚动">
                <div className="lane-grid" style={{ "--lanes": lanes.length } as React.CSSProperties}>
                  {lanes.map((lane) => <strong key={lane} className="lane-title">{lane}</strong>)}
                  <svg aria-hidden="true" className="lane-connectors" viewBox={`0 0 ${lanes.length * 120} ${steps.length * 62}`} preserveAspectRatio="none">
                    {steps.slice(0, -1).map((step, index) => {
                      const x1 = lanes.indexOf(step.lane!) * 120 + 60;
                      const x2 = lanes.indexOf(steps[index + 1]!.lane!) * 120 + 60;
                      const y = 31 + 62 * index;
                      return <path key={index} d={`M${x1} ${y + 18} V${y + 31} H${x2} V${y + 43} m-4 -5 l4 5 l4 -5`} />;
                    })}
                  </svg>
                  {steps.map((step, index) => (
                    <div className="lane-row" key={index}>
                      {lanes.map((lane) => <div key={lane}>{step.lane === lane && (
                        <button onClick={() => selectFlowStep(index)} aria-pressed={idx === index}><small>{index + 1}</small>{step.label}</button>
                      )}</div>)}
                    </div>
                  ))}
                </div>
              </div>
            ) : (
              <ol ref={rail} className="flow-sequence" aria-label="业务流程步骤">
                {steps.map((step, index) => (
                  <li key={index}>
                    <button aria-pressed={idx === index} onClick={() => selectFlowStep(index)}>
                      <span className="flow-index">{String(index + 1).padStart(2, "0")}</span>
                      <span><strong>{step.label}</strong>{step.lane && <small>{step.lane}</small>}</span>
                      <Icon name="chevron" size={15} />
                    </button>
                    {branchesFor(index).map((branch) => <button key={branch} className="flow-branch" onClick={() => selectFlowStep(index)}><Icon name="branch" size={15} />{branch}</button>)}
                  </li>
                ))}
              </ol>
            )}
            {active && <section ref={panel} className="flow-step-detail" aria-label="当前步骤详情">
              <span className="quiet-label">步骤 {idx + 1}{active.lane && " · " + active.lane}</span>
              <h3>{active.label}</h3>
              {guide ? <StepGuide guide={guide} release={release} /> : <p>{active.text}</p>}
              {branchesFor(idx).map((branch) => <p className="flow-branch-text" key={branch}>{branch}</p>)}
              {related.length > 0 && <ul>{related.map((entry) => <li key={exact(entry.ref)}>
                <KnowledgeLink reference={entry.ref} release={release}>{entry.title}</KnowledgeLink></li>)}</ul>}
              {guide && <div className="step-guide-navigation">
                <button className="button small" disabled={idx === 0} onClick={() => selectFlowStep(idx - 1)}>上一步</button>
                <button className="button small" disabled={idx === steps.length - 1} onClick={() => selectFlowStep(idx + 1)}>下一步</button>
              </div>}
            </section>}
          </div>
          <details className="preview-section"><summary>流程说明与异常原文</summary>
            <p>连线展示卡片中的步骤顺序。并行、事件条件及状态迁移需要独立结构化依据。</p>
            {exceptionText && <p>{exceptionText}</p>}
          </details>
        </>
      )}
      {!embedded && <RelatedKnowledge detail={detail} />}
    </article>
  );
}
