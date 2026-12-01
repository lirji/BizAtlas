import { useMemo } from "react";
import { Select, Tabs } from "antd";
import { Link } from "react-router";
import { refLink, useRead } from "./api";
import { Feedback, Icon, Load, Status, TableScroll } from "./components/presentation";
import type { Detail, MapNode, ModuleOverview, Summary } from "./contracts";
import { CardRows } from "./explore";
import { ModuleHandbook } from "./guided-reading";
import { DesignPreview, KnowledgeSection } from "./knowledge";
import { ReadingGuide, TypeReading } from "./knowledge-reader";
import { MenuReference } from "./menu-reference";
import { SystemPackExport } from "./system-pack";
import "./styles/system-workspace.css";

const sections = {
  CAPABILITY: "业务能力", SCENARIO: "业务场景", FUNCTION: "系统功能清单", UX_PATTERN: "页面设计参考",
  RULE: "业务规则", FLOW: "业务流程", METRIC: "数据指标", DOMAIN_MODEL: "领域模型", ACCESS_PATTERN: "权限参考",
  TECHNIQUE: "技术参考", CHECK: "验收参考", CASE: "业务案例",
};
type Kind = keyof typeof sections;
const keyAssets: Kind[] = ["CAPABILITY", "SCENARIO", "FUNCTION", "UX_PATTERN"];
const groups = [
  ["overview", "业务概览"], ["capabilities", "业务能力"], ["scenarios", "业务场景"],
  ["product", "功能与设计"], ["operations", "流程与规则"], ["engineering", "研发参考"], ["gaps", "知识缺口"],
] as const;
type Area = typeof groups[number][0];
const nestedGroups = {
  product: [["FUNCTION", sections.FUNCTION], ["MENU", "运营菜单"], ["UX_PATTERN", sections.UX_PATTERN]],
  operations: [["FLOW", sections.FLOW], ["RULE", sections.RULE], ["METRIC", sections.METRIC]],
  engineering: [["DOMAIN_MODEL", sections.DOMAIN_MODEL], ["ACCESS_PATTERN", sections.ACCESS_PATTERN],
    ["TECHNIQUE", sections.TECHNIQUE], ["CHECK", sections.CHECK], ["DEPENDENCIES", "上下游依赖"]],
} as const;
const oldSections: Record<string, [Area, string?]> = {
  "#module-CAPABILITY": ["capabilities"], "#module-SCENARIO": ["scenarios"], "#module-CASE": ["scenarios"],
  "#module-FUNCTION": ["product", "FUNCTION"], "#module-menus": ["product", "MENU"], "#module-UX_PATTERN": ["product", "UX_PATTERN"],
  "#module-FLOW": ["operations", "FLOW"], "#module-RULE": ["operations", "RULE"], "#module-METRIC": ["operations", "METRIC"],
  "#module-DOMAIN_MODEL": ["engineering", "DOMAIN_MODEL"], "#module-ACCESS_PATTERN": ["engineering", "ACCESS_PATTERN"],
  "#module-TECHNIQUE": ["engineering", "TECHNIQUE"], "#module-CHECK": ["engineering", "CHECK"],
  "#module-dependencies": ["engineering", "DEPENDENCIES"], "#module-gaps": ["gaps"],
};
const assetIcons = { CAPABILITY: "branch", SCENARIO: "book", FUNCTION: "box", UX_PATTERN: "window" };
const itemKey = (item: Summary) => item.ref.id + "@" + item.ref.version;

type Selection = { section: string | null; area: string | null; asset: string | null; hash: string; guideOpen: boolean };
type Move = (area: Area, section?: string | null, asset?: string | null) => void;

export function ModuleWorkspace({ module, topic, release, domain, nodes, selection, move, back }: {
  module: ModuleOverview;
  topic: string;
  release?: number;
  domain?: { title: string; definition: string };
  nodes: MapNode[];
  selection: Selection;
  move: Move;
  back: () => void;
}) {
  const legacy = oldSections[selection.hash];
  const area = groups.find(([value]) => value === selection.area)?.[0] ?? legacy?.[0] ?? "overview";
  const group = area === "product" || area === "operations" || area === "engineering" ? nestedGroups[area] : undefined;
  const count = (key: string) => key === "MENU" ? module.menus.length :
    key === "DEPENDENCIES" ? module.dependencies.length : module.counts[key] || 0;
  const section = group?.find(([key]) => key === (selection.section || legacy?.[1]))?.[0]
    || group?.find(([key]) => count(key) > 0)?.[0] || group?.[0]?.[0];
  const byKind = useMemo(() => Map.groupBy(module.knowledge, ({ type }) => type), [module.knowledge]);
  const items = (kind: Kind) => byKind.get(kind) || [];
  const unavailable = module.availability === "NO_READABLE_REFERENCE";
  const empty = (key: string, label: string) => <EmptySection label={label} unavailable={unavailable}
    reason={module.inapplicable?.[key]} />;
  const title = module.definition || module.description;
  const domainPath = "/domains/" + module.domain + (release ? "?release=" + release : "");

  function subsection(key: string, label: string) {
    if (key === "MENU") return module.menus.length ? <section id="module-menus" className="system-panel">
      <h2>{label}</h2><MenuReference menus={module.menus} release={release} />
    </section> : empty(key, label);
    if (key === "DEPENDENCIES") return module.dependencies.length ? <section id="module-dependencies" className="system-panel">
      <h2>{label}</h2><SystemDependencies module={module} release={release} />
    </section> : empty(key, label);
    const type = key as Kind;
    const entries = items(type);
    if (!entries.length) return empty(type, label);
    if (type === "FUNCTION" || type === "RULE") {
      return <section id={"module-" + type} className="system-panel">
        <h2>{label}</h2>
        <KnowledgeTable items={entries} release={release}
          description={type === "RULE" ? "规则说明" : "业务职责"} />
        {type === "RULE" && <SelectedKnowledge items={entries} release={release} active={selection.asset}
          change={(asset) => move(area, section, asset)} label="规则条件与边界" />}
      </section>;
    }
    return <section id={"module-" + type} className="system-panel">
      <h2>{label}</h2>
      <SelectedKnowledge items={entries} release={release} active={selection.asset}
        change={(asset) => move(area, section, asset)} label={label} />
    </section>;
  }

  function panel() {
    switch (area) {
      case "overview":
        return <Overview module={module} nodes={nodes} release={release} domainPath={domainPath} move={move} guideOpen={selection.guideOpen} />;
      case "capabilities":
        return <section id="module-CAPABILITY" className="system-panel">
          <div className="system-panel-head"><h2>能力地图与清单</h2>
            {items("CAPABILITY").length > 0 && <Link to={"/map/" + topic + "?view=tree" + (release ? "&release=" + release : "")}>打开专题能力树</Link>}
          </div>
          {items("CAPABILITY").length ? <CapabilityList items={items("CAPABILITY")} nodes={nodes} release={release} /> :
            <EmptySection label="业务能力" unavailable={unavailable} />}
        </section>;
      case "scenarios":
        return <div className="system-panel-stack">{(["SCENARIO", "CASE"] as const).map((kind) =>
          items(kind).length ? <section id={"module-" + kind} className="system-panel" key={kind}>
            <h2>{sections[kind]}</h2><CardRows items={items(kind)} release={release} />
          </section> : <EmptySection key={kind} label={sections[kind]} unavailable={unavailable} />)}</div>;
      case "gaps": {
        const columns = { ...sections, MENU: "运营菜单" };
        const missing = (Object.keys(columns) as (keyof typeof columns)[])
          .filter(kind => !count(kind) && !module.inapplicable?.[kind]);
        const inapplicable = Object.entries(module.inapplicable ?? {}).filter(([kind]) => !count(kind));
        return <section id="module-gaps" className="system-panel">
          <h2>知识缺口</h2>
          {module.gaps.length ? <ul className="system-gap-list">{module.gaps.map((gap) => <li key={gap}>{gap}</li>)}</ul> :
            <p className="muted">当前发行没有登记此系统的具体缺口。</p>}
          {missing.length > 0 && <div className="system-missing">
            <h3>{unavailable ? "当前权限下未见的分类" : "当前尚无可读知识的分类"}</h3>
            <p>{missing.map(kind => columns[kind]).join("、")}</p>
          </div>}
          {inapplicable.length > 0 && <div className="system-missing"><h3>不适用的栏目</h3>
            <ul>{inapplicable.map(([kind, reason]) => <li key={kind}>{columns[kind as keyof typeof columns]} · {reason}</li>)}</ul>
          </div>}
          <Link to={domainPath}>查看所属领域与建设节点</Link>
        </section>;
      }
      default:
        return <Tabs className="system-subtabs" size="small" aria-label="知识分类" activeKey={section}
          onChange={(key) => move(area, key)}
          items={group?.map(([key, label]) => ({ key, label: <>{label}<span className="system-tab-count">{count(key)}</span></>,
            children: key === section ? subsection(key, label) : null }))} />;
    }
  }

  return <article className="system-workspace">
    <header className="system-masthead">
      <div className="system-masthead-main">
        <div>
          <button type="button" className="system-back" onClick={back}>
            <Icon name="chevron" size={15} /> 返回全景地图
          </button>
          <h1>{module.title}</h1>
          {title && <p className="system-summary">{title}</p>}
        </div>
        {release && module.knowledge.length > 0 && <div className="system-actions">
          <SystemPackExport key={module.key + "@" + release} module={module} topic={topic} release={release} labels={Object.entries(sections)} />
        </div>}
      </div>
      <div className="system-meta">
        {domain && <span>适用领域 <Link to={domainPath}>{domain.title}</Link></span>}
        {release && <span>探索发行 {release}</span>}
        {module.depth && <span className="depth-mark">{module.depth} · 限定范围走查</span>}
        {!module.count && module.availability === "PLANNED" && <Status value={module.status} />}
      </div>
    </header>
    <section aria-label="知识资产概览" className="system-assets">
      <div className="system-asset-title">
        <h2>知识资产</h2>
        <span>{module.count} 项可读知识</span>
      </div>
      <dl>{keyAssets.map((kind) => <div key={kind}>
        <dt><Icon size={16} name={assetIcons[kind as keyof typeof assetIcons]} />{sections[kind]}</dt>
        <dd>{count(kind)}{count(kind) === 0 && <small>{unavailable ? "暂无可读" : "待建设"}</small>}</dd>
      </div>)}</dl>
    </section>
    <Tabs className="system-tabs" aria-label="系统知识导航" activeKey={area} onChange={(key) => move(key as Area)}
      items={groups.map(([key, label]) => ({ key, label, children: key === area ? panel() : null }))} />
  </article>;
}

function EmptySection({ label, unavailable, reason }: { label: string; unavailable: boolean; reason?: string }) {
  return <section className="system-panel system-empty">
    <h2>{label}</h2>
    <Feedback message={unavailable ? "此发行当前没有可读的相关资料。" : reason ? "不适用。 " + reason : "此分类待建设。"} />
  </section>;
}

function Overview({ module, nodes, release, domainPath, move, guideOpen }: {
  module: ModuleOverview; nodes: MapNode[]; release?: number; domainPath: string; move: Move; guideOpen: boolean;
}) {
  const examples = [
    { area: "capabilities", title: "查看系统覆盖的能力", type: "CAPABILITY" },
    { area: "operations", title: "梳理业务流程", type: "FLOW" },
    { area: "product", title: "查阅页面和操作设计", type: "UX_PATTERN" },
  ] as const;
  const routes = examples.filter(({ type }) => module.knowledge.some((item) => item.type === type));
  const unavailable = module.availability === "NO_READABLE_REFERENCE";
  const planned = nodes.filter((node) => node.domain === module.domain && node.status === "PLANNED");
  return <div className="system-panel-stack">
    <section className="system-panel">
      <div className="system-panel-head"><h2>业务全景</h2>
        {module.gaps.length > 0 && <button type="button" className="system-text-action" onClick={() => move("gaps")}>查看 {module.gaps.length} 项知识缺口</button>}
      </div>
      {module.objects.length > 0 && <section className="system-overview-section">
        <h3>业务对象及角色</h3>
        <ul className="system-object-list">{module.objects.map((object) => <li key={object}>{object}</li>)}</ul>
      </section>}
      {module.lifecycle.length > 0 && <section className="system-overview-section">
        <h3>业务生命周期</h3>
        <ol className="system-lifecycle">{module.lifecycle.map((step, index) =>
          <li key={step}><span aria-hidden="true">{index + 1}</span>{step}</li>)}</ol>
      </section>}
      {!module.count && <Feedback message={unavailable ? "当前发行无可读模块引用" : "该模块仍待建设"}>
        <Link to={domainPath}>查看所属领域</Link>
      </Feedback>}
      {routes.length > 0 && <div className="system-reading-path">
        {routes.map(({ area, title, type }) => <button type="button" key={area} onClick={() =>
          move(area, area === "capabilities" ? null : type)}>
          <span>{title}</span><Icon name="arrow" size={16} />
        </button>)}
      </div>}
      {!module.gaps.length && planned.length > 0 && <p className="muted">所属领域还有待建设能力，可从所属领域页查看。</p>}
    </section>
    {!!module.guides?.length && <details className="system-panel system-guide" open={guideOpen || undefined}>
      <summary>运营手册与学习指南 <span>{module.guides.length} 份</span></summary>
      <ModuleHandbook guides={module.guides} release={release} />
    </details>}
  </div>;
}

function CapabilityList({ items, nodes, release }: { items: Summary[]; nodes: MapNode[]; release?: number }) {
  const keys = new Set(items.map(itemKey));
  const related = nodes.filter((node) => node.ref && keys.has(node.ref.id + "@" + node.ref.version));
  const parents = new Map(related.map((node) => [node.key, node]));
  const byRef = new Map(related.map((node) => [node.ref!.id, node]));
  return <ul className="system-capabilities">
    {items.map((item) => {
      const parentKey = byRef.get(item.ref.id)?.parentKey;
      const parent = parentKey ? parents.get(parentKey) : undefined;
      return <li key={itemKey(item)}>
        <Icon name={parent ? "branch" : "box"} size={18} />
        <div><Link to={refLink(item.ref, release)}>{item.title}</Link>
          <p>{item.summary}</p>
          {parent && <small>上级能力 {parent.label}</small>}
        </div>
        {item.capabilityLevel && <span className="depth-mark">{item.capabilityLevel}</span>}
      </li>;
    })}
  </ul>;
}

function KnowledgeTable({ items, release, description }: { items: Summary[]; release?: number; description: string }) {
  return <TableScroll label={description + "与知识版本"}>
    <table className="system-knowledge-table">
      <thead><tr><th scope="col">名称</th><th scope="col">{description}</th><th scope="col">版本</th><th scope="col">知识状态</th></tr></thead>
      <tbody>{items.map((item) => <tr key={itemKey(item)}>
        <th scope="row"><Link to={refLink(item.ref, release)}>{item.title}</Link></th>
        <td>{item.summary}</td><td>v{item.ref.version}</td>
        <td>{item.lifecycle === "PUBLISHED" ? "已正式发布" : "探索候选"}</td>
      </tr>)}</tbody>
    </table>
  </TableScroll>;
}

function SelectedKnowledge({ items, release, active, change, label }: {
  items: Summary[]; release?: number; active: string | null; change: (asset: string) => void; label: string;
}) {
  const selected = items.find((item) => itemKey(item) === active) || items[0]!;
  return <div className="system-selected-stack">
    {items.length > 1 && <div className="system-card-picker">
      <label htmlFor="system-content-selection">查看条目</label>
      <Select id="system-content-selection" aria-label={"选择" + label} value={itemKey(selected)}
        showSearch optionFilterProp="label" options={items.map((item) => ({ label: item.title, value: itemKey(item) }))}
        onChange={change} />
    </div>}
    <SelectedDetail key={itemKey(selected)} item={selected} release={release} />
  </div>;
}

function SelectedDetail({ item, release }: { item: Summary; release?: number }) {
  const path = "/knowledge/" + encodeURIComponent(item.ref.id) + "/versions/" + item.ref.version +
    (release ? "?release=" + release : "");
  const detail = useRead<Detail>(path);
  return <article className="system-detail">
    <div className="system-panel-head">
      <h3>{item.title}</h3>
      <Link to={refLink(item.ref, release)}>查看完整知识 <Icon name="arrow" size={14} /></Link>
    </div>
    {item.readingBrief && <p className="system-detail-brief">{item.readingBrief}</p>}
    <Load state={detail}>{(data) => <>
      {data.scope && <p className="system-detail-scope">{data.scope}</p>}
      {!!data.designExample && <DesignPreview sample={data.designExample} title={item.title} release={release} />}
      <TypeReading detail={data} renderSection={(section) => <KnowledgeSection key={section.key} section={section}
        release={data.release.sequence} />} />
      {item.type === "METRIC" && data.reading && <ReadingGuide detail={data} reading={data.reading} />}
    </>}</Load>
  </article>;
}
function SystemDependencies({ module, release }: { module: ModuleOverview; release?: number }) {
  const refKey = (ref: ModuleOverview["knowledge"][number]["ref"]) => ref.id + "@" + ref.version;
  const members = new Set(module.knowledge.map((entry) => refKey(entry.ref)));
  const groups = Map.groupBy(module.dependencies, (edge) => {
    const source = members.has(refKey(edge.source));
    const target = members.has(refKey(edge.target));
    return source && target ? "模块内协作" : source ? "本模块依赖" : "依赖本模块";
  });
  return (
    <div className="dependency-groups">
      {[...groups].map(([label, edges]) => (
        <section key={label} className="dependency-group">
          <h3>{label} <small>{edges.length}</small></h3>
          <ul>{edges.map((edge) => (
            <li key={refKey(edge.source) + refKey(edge.target) + edge.reason}>
              <div className="dependency-path">
                <Link to={refLink(edge.source, release)}>{edge.sourceTitle}</Link>
                <Icon name="arrow" size={15} />
                <Link to={refLink(edge.target, release)}>{edge.targetTitle}</Link>
              </div>
              <small>{edge.strength === "HARD" ? "必要依赖" : "参考依赖"} · {edge.reason}</small>
            </li>
          ))}</ul>
        </section>
      ))}
    </div>
  );
}
