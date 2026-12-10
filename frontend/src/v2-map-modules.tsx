import { useEffect, useRef } from "react";
import { Input, Select, Tabs } from "antd";
import { Link, useLocation, useNavigate } from "react-router";
import { Feedback, Icon } from "./components/presentation";
import type { ModuleOverview } from "./contracts";
import type { SetMapContext } from "./map-workspaces";
import { MenuReference } from "./menu-reference";
import { atOrBelowBreakpoint } from "./styles/theme";
import { SystemPackExport } from "./system-pack";
import { industrySolutionsHref } from "./v2-industry-solutions";
import { ReadResult, useReading } from "./v2-reading-request";
import "./styles/system-workspace.css";
import "./styles/v2-system-visual.css";

const discoveryVisual = import.meta.env.VITE_BIZATLAS_V2_DISCOVERY_UI === "true";

const labels: Record<string, string> = {
  CAPABILITY: "业务能力", SCENARIO: "业务场景", FUNCTION: "系统功能清单", UX_PATTERN: "页面设计参考",
  RULE: "业务规则", FLOW: "业务流程", METRIC: "数据指标", DOMAIN_MODEL: "领域模型", ACCESS_PATTERN: "权限参考",
  TECHNIQUE: "技术参考", CHECK: "验收参考", CASE: "业务案例",
};
const assets = ["CAPABILITY", "SCENARIO", "FUNCTION", "UX_PATTERN"];
const assetAreas: Record<string, { area: string; icon: string }> = {
  CAPABILITY: { area: "capabilities", icon: "branch" },
  SCENARIO: { area: "scenarios", icon: "book" },
  FUNCTION: { area: "product", icon: "list" },
  UX_PATTERN: { area: "product", icon: "layout" },
};
const workspaces = [
  { key: "overview", label: "业务概览", sections: [] },
  { key: "capabilities", label: "业务能力", sections: ["CAPABILITY"] },
  { key: "scenarios", label: "业务场景", sections: ["SCENARIO", "CASE"] },
  { key: "product", label: "功能与设计", sections: ["FUNCTION", "MENU", "UX_PATTERN"] },
  { key: "operations", label: "流程与规则", sections: ["FLOW", "RULE", "METRIC"] },
  { key: "engineering", label: "研发参考", sections: ["DOMAIN_MODEL", "ACCESS_PATTERN", "TECHNIQUE", "CHECK", "DEPENDENCIES"] },
  { key: "gaps", label: "知识缺口", sections: [] },
];
const sectionLabels = { ...labels, MENU: "运营菜单", DEPENDENCIES: "上下游依赖" } as Record<string, string>;

type Reference = { id: string; version: number };
type Card = Reference & { type: string; title: string; summary: string };
type DependencyRef = { sequence: number; knowledgeId: string; version: number };
type Dependency = {
  reference: DependencyRef; source: DependencyRef; target: DependencyRef; sourceTitle: string; targetTitle: string;
  reason: string; strength: "HARD" | "SOFT"; conditions: Record<string, "ANY" | (string | boolean)[]> | null;
};
type Module = {
  key: string; title: string; domain: string; cards: Card[];
  description?: string | null; definition?: string | null; depth?: string | null; availability?: string | null;
  objects?: string[]; lifecycle?: string[]; gaps?: string[]; inapplicable?: Record<string, string>;
  menus?: ModuleOverview["menus"];
};
type Catalog = { title: string; modules: Module[] }[];
type Context = { topic: string; sequence: number; params: URLSearchParams; change: SetMapContext };

const exact = ({ id, version }: Reference) => `${id}@${version}`;
const tileId = (module: Module) => "v2-module-tile-" + module.key;
const knowledgeLink = ({ id, version }: Reference, sequence: number) =>
  `/knowledge/${encodeURIComponent(id)}/${version}?release=${sequence}`;

function ModuleFacts({ module }: { module: Module }) {
  return <span className="module-facts">
    <span>{module.cards.length} 项知识</span>
    <span>{module.cards.filter(({ type }) => type === "FUNCTION").length} 功能</span>
    <span>{module.cards.filter(({ type }) => type === "UX_PATTERN").length} 页面</span>
  </span>;
}

export function V2MapModules({ groups, topic, sequence, params, change }: Context & { groups: Catalog }) {
  const navigate = useNavigate();
  const fromSolutions = params.get("origin") === "solutions";
  const backLabel = fromSolutions ? "返回行业解决方案" : "返回模块列表";
  const moduleKey = params.get("module");
  const modules = groups.flatMap((group) => group.modules);
  const selected = modules.find((module) => module.key === moduleKey);
  const query = params.get("mq") || "";
  const category = params.get("group") || "";
  const normalized = query.trim().toLowerCase();
  const visible = groups.filter((group) => !category || category === group.title)
    .map((group) => ({ ...group, modules: group.modules.filter((module) =>
      [module.title, module.key, module.description, module.definition].some((entry) => entry?.toLowerCase().includes(normalized))) }))
    .filter((group) => group.modules.length);
  const preview = visible.flatMap((group) => group.modules).find((module) => module.key === params.get("preview"));
  const back = () => {
    if (fromSolutions) navigate(industrySolutionsHref(sequence));
    else change({ module: null, area: null, section: null, asset: null, release: String(sequence), preview: selected?.key || null });
  };

  if (moduleKey) return selected
    ? <ModuleWorkspace key={selected.key + "@" + sequence} module={selected} topic={topic} sequence={sequence}
      params={params} change={change} back={back} backLabel={backLabel} />
    : <Feedback message="此发行未找到可读取的系统模块。"><button type="button" className="button" onClick={back}>{backLabel}</button></Feedback>;

  return <div className="v2-reading-stack">
    <div className="catalog-toolbar">
      <div><h2>业务模块</h2><p>{modules.length} 个模块 · {groups.length} 个分组</p></div>
      <div className="catalog-filters">
        <Input allowClear aria-label="搜索业务模块" prefix={<Icon name="search" size={16} />}
          placeholder="模块名称、简介或标识" value={query}
          onChange={(event) => change({ mq: event.target.value || null, preview: null }, true)} />
        <Select aria-label="筛选模块分组" value={category}
          options={[{ value: "", label: "全部分组" }, ...groups.map(({ title }) => ({ value: title, label: title }))]}
          onChange={(value) => change({ group: value || null, preview: null }, true)} />
      </div>
    </div>
    <div className={"catalog-grid-layout" + (preview ? " has-preview" : "")}>
      <div className="catalog-groups">
        {visible.map((group) => <section key={group.title} className="catalog-group">
          <div className="catalog-group-title"><h3>{group.title}</h3><span>{group.modules.length} 个模块</span></div>
          <div className="catalog-tiles">{group.modules.map((module) => <button type="button" className="catalog-tile"
            key={module.key} id={tileId(module)} aria-pressed={module === preview}
            onClick={() => change({ preview: module === preview ? null : module.key, release: String(sequence) })}>
            <span className="catalog-tile-title"><strong>{module.title}</strong><Icon name="chevron" size={15} /></span>
            {(module.description || module.definition) && <span className="catalog-tile-description">{module.description || module.definition}</span>}
            <ModuleFacts module={module} />
            {module.depth && <span className="depth-mark">{module.depth} 走查</span>}
            {module.availability === "PLANNED" && <span className="module-note">待建设</span>}
            {module.availability === "NO_READABLE_REFERENCE" && <span className="module-note">此发行无可读引用</span>}
          </button>)}</div>
        </section>)}
        {!visible.length && <Feedback message={groups.length ? "没有匹配的业务模块" : "此专题暂无可读取的系统模块。"}>
          {groups.length > 0 && <button type="button" className="button" onClick={() => change({ mq: null, group: null }, true)}>清除筛选</button>}
        </Feedback>}
      </div>
      {preview && <ModuleQuickView key={preview.key} module={preview} sequence={sequence} params={params}
        close={() => { document.getElementById(tileId(preview))?.focus(); change({ preview: null }); }} />}
    </div>
  </div>;
}

function ModuleQuickView({ module, sequence, params, close }: {
  module: Module; sequence: number; params: URLSearchParams; close: () => void;
}) {
  const location = useLocation();
  const panel = useRef<HTMLElement>(null);
  useEffect(() => {
    if (atOrBelowBreakpoint("module")) panel.current?.scrollIntoView({ block: "start" });
  }, []);
  const detail = new URLSearchParams(params);
  detail.set("release", String(sequence));
  detail.set("module", module.key);
  detail.delete("preview");
  detail.delete("area");
  detail.delete("section");
  detail.delete("asset");
  return <aside ref={panel} className="module-quick" aria-label="模块快速预览">
    <div className="preview-heading"><h2>{module.title}</h2>
      <button type="button" className="icon-button" aria-label="关闭模块预览" onClick={close}>×</button></div>
    {(module.definition || module.description) && <p>{module.definition || module.description}</p>}
    <ModuleFacts module={module} />
    <p className="preview-release">探索发行 {sequence}</p>
    {!!module.lifecycle?.length && <section className="preview-section"><h3>生命周期</h3><p>{module.lifecycle.join(" → ")}</p></section>}
    {!!module.gaps?.length && <details className="preview-section"><summary>{module.gaps.length} 项知识缺口</summary>
      <ul>{module.gaps.map((gap) => <li key={gap}>{gap}</li>)}</ul></details>}
    <Link className="button primary" to={{ search: "?" + detail }} state={{ fromMap: location.pathname + location.search }}>
      打开模块总览 <Icon name="arrow" size={15} />
    </Link>
  </aside>;
}

function ModuleWorkspace({ module, topic, sequence, params, change, back, backLabel }: Context & {
  module: Module; back: () => void; backLabel: string;
}) {
  const location = useLocation();
  const groups = Map.groupBy(module.cards, ({ type }) => type);
  const counts = Object.fromEntries([...groups].map(([type, entries]) => [type, entries.length]));
  const legacyKey = location.hash === "#module-menus" ? "MENU" :
    location.hash === "#module-dependencies" ? "DEPENDENCIES" : location.hash.slice("#module-".length);
  const workspace = workspaces.find(({ key }) => key === params.get("area"))
    || workspaces.find(({ sections }) => sections.includes(legacyKey))
    || (location.hash === "#module-gaps" ? workspaces.find(({ key }) => key === "gaps") : undefined)
    || workspaces[0]!;
  const requested = params.get("section") || legacyKey;
  const section = workspace.sections.find((key) => key === requested) || workspace.sections.find((key) => counts[key]) || workspace.sections[0];
  const origin = { fromReading: location.pathname + location.search + location.hash };
  const move = (area: string, nextSection: string | null = null) =>
    change({ area, section: nextSection, asset: null, release: String(sequence) });
  const domain = "/domains/" + encodeURIComponent(module.domain) + "?release=" + sequence;
  const menuQuery = new URLSearchParams({ kind: "MENU", module: module.key, release: String(sequence), purpose: "DESIGN_REFERENCE" });

  function content(key: string) {
    if (key === "MENU") return module.menus?.length
      ? <MenuReference menus={module.menus} release={sequence} linkState={origin} />
      : <Link to={"/design?" + menuQuery} state={origin}>在产品设计参考中查看运营菜单</Link>;
    if (key === "DEPENDENCIES") return <ModuleDependencies module={module} topic={topic} sequence={sequence} origin={origin} />;
    const cards = groups.get(key) || [];
    if (!cards.length) return <Feedback message={module.inapplicable?.[key] || "此发行暂无此分类的可读知识。"} />;
    const item = cards.find((card) => exact(card) === params.get("asset"));
    return <div className="system-selected-stack">
      <div className="v2-system-card-picker">
        {discoveryVisual && <div><h3>{sectionLabels[key]}</h3><p>{cards.length} 项可读知识</p></div>}
        <Select aria-label={sectionLabels[key]} value={item ? exact(item) : undefined}
          placeholder="选择知识预览" allowClear options={cards.map((card) => ({ value: exact(card), label: card.title + " · v" + card.version }))}
          onChange={(asset) => change({ area: workspace.key, section: key, asset: asset || null, release: String(sequence) })} />
      </div>
      {item && <section className="preview-section" aria-label="知识预览">
        <h3>{item.title}</h3><p>{item.summary}</p>
        <Link to={knowledgeLink(item, sequence)} state={origin}>查看完整知识 <Icon name="arrow" size={15} /></Link>
      </section>}
      <ul className="v2-reading-list v2-system-card-list">{cards.map((card) => <li key={exact(card)}>
        <div><Link to={knowledgeLink(card, sequence)} state={origin}>{card.title}</Link>
          <small>{discoveryVisual ? "v" + card.version : exact(card)}</small></div>
        {card.summary && <p>{card.summary}</p>}
      </li>)}</ul>
    </div>;
  }

  function panel() {
    if (workspace.key === "overview") return <section className="system-panel">
      <div className="system-panel-head"><h3>业务概览</h3><Link to={domain} state={origin}>查看所属领域 <Icon name="arrow" size={15} /></Link></div>
      {(module.definition || module.description) && <p className="v2-system-definition">{module.definition || module.description}</p>}
      {!!module.objects?.length && <section className="system-overview-section"><h3>业务对象</h3>
        <ul className="v2-system-objects">{module.objects.map((entry) => <li key={entry}>{entry}</li>)}</ul>
      </section>}
      {!!module.lifecycle?.length && <section className="system-overview-section"><h3>生命周期</h3>
        <ol className="system-lifecycle">{module.lifecycle.map((entry, index) => <li key={entry}><span>{index + 1}</span>{entry}</li>)}</ol>
      </section>}
    </section>;
    if (workspace.key === "gaps") return <section className="system-panel">
      <h3>知识缺口</h3>
      {module.gaps?.length ? <ul className="system-gap-list">{module.gaps.map((gap) => <li key={gap}>{gap}</li>)}</ul>
        : <p>此发行未登记模块缺口。</p>}
      {Object.entries(module.inapplicable || {}).filter(([key]) => !counts[key]).map(([key, reason]) => <p key={key}>{sectionLabels[key] || key} · {reason}</p>)}
    </section>;
    return <section className="system-panel">
      {workspace.sections.length === 1 && section ? content(section) : <Tabs className="system-subtabs" size="small" activeKey={section}
        onChange={(key) => move(workspace.key, key)}
        items={workspace.sections.map((key) => ({ key, label: sectionLabels[key], children: key === section ? content(key) : undefined }))} />}
    </section>;
  }

  return <article className={"system-workspace" + (discoveryVisual ? " v2-system-visual" : "")}>
    <header className="system-masthead">
      <div className="system-masthead-main"><div>
        <button type="button" className="system-back" onClick={back}><Icon name="chevron" size={15} /> {backLabel}</button>
        <h2 className="v2-system-title">{module.title}</h2>
        {discoveryVisual && module.description && module.definition && module.description.trim() !== module.definition.trim()
          && <p className="system-summary">{module.description}</p>}
      </div>
        {module.cards.length > 0 && <div className="system-actions">
          <SystemPackExport module={{ key: module.key, title: module.title, counts, menus: module.menus }}
            topic={topic} release={sequence} labels={Object.entries(labels)} transport="v2" />
        </div>}
      </div>
      <div className="system-meta">
        <span>探索发行 {sequence}</span>
        {module.depth && <span className="depth-mark">{module.depth} · 限定范围走查</span>}
        {discoveryVisual && module.availability === "PLANNED" && <span className="module-note">待建设</span>}
        {discoveryVisual && module.availability === "NO_READABLE_REFERENCE" && <span className="module-note">此发行无可读引用</span>}
      </div>
    </header>
    <section className="system-assets" aria-label="知识资产概览">
      <div className="system-asset-title"><h3>知识资产</h3><span>{module.cards.length} 项可读知识</span></div>
      <dl>{assets.map((key) => <div key={key}>
        <dt>{discoveryVisual && <Icon name={assetAreas[key].icon} size={17} />}{labels[key]}</dt>
        <dd>{discoveryVisual && counts[key] ? <button type="button" className="v2-system-asset-link"
          aria-label={`${labels[key]}，${counts[key]} 项`} onClick={() => move(assetAreas[key].area, key)}>
          {counts[key]} <Icon name="arrow" size={15} />
        </button> : counts[key] || 0}</dd>
      </div>)}</dl>
    </section>
    <Tabs className="system-tabs" activeKey={workspace.key} onChange={(key) => move(key)}
      items={workspaces.map(({ key, label }) => ({ key, label, children: key === workspace.key ? panel() : undefined }))} />
  </article>;
}

const conditionLabels: Record<string, string> = {
  domain: "业务领域", terminal: "使用端", topic: "业务专题", role: "角色", grantsOperatingQualification: "本次审核授予经营资格",
};

function ModuleDependencies({ module, topic, sequence, origin }: {
  module: Module; topic: string; sequence: number; origin: { fromReading: string };
}) {
  const dependencyPath = `/releases/${sequence}/maps/${encodeURIComponent(topic)}/modules/${encodeURIComponent(module.key)}/dependencies`;
  const state = useReading<Dependency[]>(dependencyPath);
  const members = new Set(module.cards.map(exact));
  const refKey = (ref: DependencyRef) => `${ref.knowledgeId}@${ref.version}`;
  const href = (ref: DependencyRef) => knowledgeLink({ id: ref.knowledgeId, version: ref.version }, ref.sequence);
  return <ReadResult state={state}>{(edges) => {
    if (!edges.length) return <Feedback message="此发行的模块总览暂无可展示的上下游依赖。" />;
    const groups = Map.groupBy(edges, ({ source, target }) => {
      const outgoing = members.has(refKey(source));
      return outgoing && members.has(refKey(target)) ? "模块内协作" : outgoing ? "本模块依赖" : "依赖本模块";
    });
    return <div className="system-panel-stack">{[...groups].map(([label, group]) =>
      <section className="dependency-group" key={label}>
        <h3>{label} <small>{group.length}</small></h3>
        <ul className="v2-reading-list">{group.map(({ reference, source, target, sourceTitle, targetTitle, strength, reason, conditions }) => {
          const criteria = Object.entries(conditions || {}).map(([field, values]) =>
            `${conditionLabels[field] || field} ${values === "ANY" ? "不限" : values.map((value) => typeof value === "boolean" ? value ? "是" : "否" : value).join(" / ")}`);
          return <li key={refKey(reference)}>
            <div>
              <Link to={href(source)} state={origin}>{sourceTitle}</Link>{" "}<Icon name="arrow" size={15} />{" "}
              <Link to={href(target)} state={origin}>{targetTitle}</Link>
            </div>
            <small>{strength === "HARD" ? "必要依赖" : "参考依赖"}{reason && " · " + reason}</small>
            {!!criteria.length && <small>适用条件 · {criteria.join("；")}</small>}
          </li>;
        })}</ul>
      </section>)}</div>;
  }}</ReadResult>;
}
