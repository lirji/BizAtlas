import { useEffect, useRef, useState } from "react";
import { Link, useLocation, useSearchParams } from "react-router";
import { Input, Segmented, Select } from "antd";
import { Breadcrumb, Feedback, Icon, PageHeader, TableScroll } from "./components/presentation";
import { type DesignExample, type ModuleOverview } from "./contracts";
import { MenuReference } from "./menu-reference";
import { atOrBelowBreakpoint } from "./styles/theme";
import { ReadResult, useReading } from "./v2-reading-request";
import "./styles/v2-system-visual.css";

const discoveryVisual = import.meta.env.VITE_BIZATLAS_V2_DISCOVERY_UI === "true";
const DESIGN_KIND = { page: "UX_PATTERN", function: "FUNCTION", menu: "MENU" } as const;
const kinds = [
  { label: "页面设计", value: DESIGN_KIND.page },
  { label: "系统功能", value: DESIGN_KIND.function },
  { label: "菜单模板", value: DESIGN_KIND.menu },
];
const purposes = [
  { label: "产品设计参考", value: "DESIGN_REFERENCE" },
  { label: "系统建设", value: "SYSTEM_PLAN" },
  { label: "正式评审", value: "FORMAL_REVIEW" },
  { label: "业务探索", value: "EXPLORATION" },
  { label: "研究参考", value: "RESEARCH" },
];
const catalogErrors = {
  400: "请核对设计参考用途、筛选条件和发行链接。",
  404: "此用途下未找到可访问的发行，可切换用途或返回当前发行。",
};
const editableParams = ["kind", "domain", "q", "purpose"];

type Card = { id: string; version: number; title: string; summary: string };
type Module = { key: string; title: string; topic: string };
type Catalog = {
  sequence: number;
  purpose: string;
  domains: { code: string; title: string }[];
  items: Card[];
  total: number;
  nextCursor: string | null;
  groups: { key: string; title: string; modules: Module[] }[];
  selected: Module | null;
  menus: ModuleOverview["menus"];
};
type DetailPreview = { sections: Record<string, string>; designExample?: DesignExample };

const exactKey = (card: Card) => `${card.id}@${card.version}`;
const contextQuery = (catalog: Catalog) => new URLSearchParams({ release: String(catalog.sequence), purpose: catalog.purpose });
const readHref = (card: Pick<Card, "id" | "version">, catalog: Catalog) =>
  `/knowledge/${encodeURIComponent(card.id)}/${card.version}?${contextQuery(catalog)}`;

export function PublishedDesignIndex() {
  const location = useLocation();
  const [params, setParams] = useSearchParams();
  const kind = params.get("kind") || DESIGN_KIND.page;
  const purpose = params.get("purpose") || purposes[0]!.value;
  const q = params.get("q") || "";
  const domain = params.get("domain") || "";
  const selected = params.get("preview");
  const [draft, setDraft] = useState(q);
  const pending = useRef(params);
  useEffect(() => setDraft(q), [q]);
  useEffect(() => { pending.current = params; }, [params]);

  const request = new URLSearchParams({ kind, purpose });
  const queryKeys = kind === DESIGN_KIND.menu ? ["release", "module"] : ["release", "q", "domain", "cursor"];
  for (const key of queryKeys) {
    const value = params.get(key);
    if (value) request.set(key, value);
  }
  const state = useReading<Catalog>(`/design?${request}`);
  const current = state.isSuccess && !state.isFetching ? state.data : undefined;

  function update(changes: Record<string, string | null>) {
    // URL 同时保存筛选、用途及发行，返回目录时可以恢复最近一次选择。
    const next = new URLSearchParams(pending.current);
    if (editableParams.some((key) => key in changes)) {
      next.delete("cursor");
      next.delete("preview");
    }
    if ("purpose" in changes) {
      next.delete("release");
      next.delete("module");
    } else if (current && !next.has("release") && !("release" in changes)) {
      next.set("release", String(current.sequence));
    }
    for (const [key, value] of Object.entries(changes)) {
      if (value) next.set(key, value);
      else next.delete(key);
    }
    pending.current = next;
    setParams(next, { state: { preserveScroll: "preview" in changes } });
  }

  const origin = { fromDesign: location.pathname + location.search };
  return <div className={discoveryVisual ? "v2-design-visual" : undefined}>
    <Breadcrumb current="产品设计" />
    <PageHeader title="产品设计中心" description="按业务系统查功能、终端菜单和可复用的页面结构。" />
    <div className="design-toolbar v2-design-toolbar">
      <div className="v2-design-kinds">
        <Segmented aria-label="设计知识类型" value={kind} options={kinds} onChange={(value) => update({ kind: value })} />
        <Select aria-label="设计参考用途" value={purpose} options={purposes} onChange={(value) => update({ purpose: value })} />
      </div>
      {kind !== DESIGN_KIND.menu && <form onSubmit={(event) => { event.preventDefault(); update({ q: draft.trim() || null }); }}>
        <Input aria-label="搜索设计知识" allowClear prefix={<Icon name="search" size={16} />} placeholder="标题、字段或操作"
          maxLength={200} value={draft} onChange={(event) => { setDraft(event.target.value); if (!event.target.value) update({ q: null }); }} />
        <Select aria-label="筛选设计领域" value={domain} onChange={(value) => update({ domain: value || null })}
          options={[{ label: "全部领域", value: "" }, ...(current?.domains || []).map(({ code, title }) => ({ label: title, value: code }))]} />
        <button className="button" type="submit">搜索</button>
      </form>}
      {discoveryVisual && kind !== DESIGN_KIND.menu && (q || domain) && <button className="button v2-design-reset" type="button"
        onClick={() => { setDraft(""); update({ q: null, domain: null }); }}>清除筛选</button>}
    </div>
    {state.error?.status === 404 && params.has("release") && <div className="pagination">
      <button className="button" onClick={() => update({ release: null, cursor: null, preview: null })}>回到此用途当前发行</button>
    </div>}
    <ReadResult state={state} errors={catalogErrors}>{(catalog) => <>
      {kind === DESIGN_KIND.menu ? <DesignDirectory catalog={catalog} selected={params.get("module")} origin={origin}
        choose={(module) => update({ module })} /> : <>
        <div className="design-results-heading v2-design-results-heading">
          <h2>{kind === DESIGN_KIND.function ? "功能清单" : "页面设计"}</h2><span>发行 {catalog.sequence} · {catalog.total} 项</span>
        </div>
        {!catalog.items.length && <Feedback message="没有符合条件的设计知识" />}
        {kind === DESIGN_KIND.function ? discoveryVisual ? <FunctionCatalog catalog={catalog} origin={origin} />
          : <ul className="v2-reading-list">{catalog.items.map((item) =>
            <li key={exactKey(item)}><Link to={readHref(item, catalog)} state={origin}>{item.title}</Link><p>{item.summary}</p></li>)}</ul>
          : <DesignCatalog catalog={catalog} selection={selected} origin={origin} select={(preview) => update({ preview })} />}
        <div className="pagination">
          {params.has("cursor") && <button className="button" onClick={() => update({ cursor: null, preview: null })}>返回第一页</button>}
          {catalog.nextCursor && <button className="button" onClick={() => update({ cursor: catalog.nextCursor, preview: null })}>
            下一页 <Icon name="arrow" size={15} />
          </button>}
        </div>
      </>}
    </>}</ReadResult>
  </div>;
}

function FunctionCatalog({ catalog, origin }: { catalog: Catalog; origin: { fromDesign: string } }) {
  if (!catalog.items.length) return null;
  return <div className="v2-design-function">
    <TableScroll label="功能清单">
      <table className="workspace-table">
        <thead><tr><th scope="col">功能</th><th scope="col">用途与说明</th><th scope="col">版本</th></tr></thead>
        <tbody>{catalog.items.map((item) => <tr key={exactKey(item)}>
          <th scope="row"><Link to={readHref(item, catalog)} state={origin}>{item.title}</Link></th>
          <td>{item.summary || "—"}</td><td>v{item.version}</td>
        </tr>)}</tbody>
      </table>
    </TableScroll>
  </div>;
}

function DesignCatalog({ catalog, selection, origin, select }: {
  catalog: Catalog; selection: string | null; origin: { fromDesign: string }; select: (key: string | null) => void;
}) {
  const selected = catalog.items.find((item) => exactKey(item) === selection);
  const selectedButton = useRef<HTMLButtonElement>(null);
  return <div className={"design-catalog" + (selected ? " has-preview" : "")}>
    <div className="design-catalog-results">{catalog.items.map((item) =>
      <button type="button" key={exactKey(item)} ref={item === selected ? selectedButton : undefined} aria-pressed={item === selected}
        onClick={() => select(item === selected ? null : exactKey(item))}>
        <span className="entry-icon"><Icon name="layout" size={18} /></span>
        <span><strong>{item.title}</strong>{item.summary && <small>{item.summary}</small>}
          {discoveryVisual && <small className="v2-design-version">v{item.version}</small>}</span>
        <Icon name="chevron" size={14} />
      </button>)}</div>
    {selected && <DesignQuickView key={exactKey(selected)} item={selected} catalog={catalog} origin={origin}
      close={() => { selectedButton.current?.focus(); select(null); }} />}
  </div>;
}

function DesignQuickView({ item, catalog, origin, close }: {
  item: Card; catalog: Catalog; origin: { fromDesign: string }; close: () => void;
}) {
  const query = new URLSearchParams({ purpose: catalog.purpose });
  const state = useReading<DetailPreview>(`/releases/${catalog.sequence}/knowledge/${encodeURIComponent(item.id)}/${item.version}?${query}`);
  const preview = useRef<HTMLElement>(null);
  useEffect(() => {
    if (atOrBelowBreakpoint("split")) preview.current?.scrollIntoView({ block: "start" });
  }, []);
  return <aside ref={preview} className="design-quick" aria-label="页面字段与交互预览">
    <div className="preview-heading"><div><span className="quiet-label">页面设计</span><h2>{item.title}</h2></div>
      <button type="button" className="icon-button" aria-label="关闭页面预览" onClick={close}>×</button>
    </div>
    {discoveryVisual && <p className="v2-design-quick-version">发行 {catalog.sequence} · v{item.version}</p>}
    <ReadResult state={state}>{({ designExample, sections }) => {
      const groups = [
        ["展示字段", designExample?.fields?.map((field) => field.label)],
        ["筛选条件", designExample?.filters?.map((field) => field.label)],
        ["页面操作", designExample?.actions?.map((action) => action.label)],
      ] as const;
      const fields = [["任务", sections.task], ["页面要素", sections.elements], ["操作", sections.actions]] as const;
      return <>
        {groups.some(([, values]) => values?.length) ? groups.map(([label, values]) => values?.length &&
          <section className="quick-design-group" key={label}><h3>{label}</h3>
            <ul>{values.map((value, index) => <li key={value + index}>{value}</li>)}</ul>
          </section>) : <div className="quick-design-group">
          <p>此版本暂无结构化页面样例。</p>
          {fields.map(([label, value]) => value && <details key={label}><summary>{label}</summary><p>{value}</p></details>)}
        </div>}
        <Link className="button primary" to={readHref(item, catalog)} state={origin}>查看完整页面规范 <Icon name="arrow" size={15} /></Link>
      </>;
    }}</ReadResult>
  </aside>;
}

function DesignDirectory({ catalog, selected, origin, choose }: {
  catalog: Catalog; selected: string | null; origin: { fromDesign: string }; choose: (key: string) => void;
}) {
  return <section className="design-menu-browser">
    <label><strong>业务系统</strong>
      <Select showSearch optionFilterProp="label" aria-label="选择业务系统" placeholder="搜索或选择一个业务系统" value={selected ?? undefined}
        onChange={choose} options={catalog.groups.map((group) => ({
          label: group.title, options: group.modules.map((module) => ({ value: module.key, label: module.title })),
        }))} />
    </label>
    {catalog.selected ? <>
      <div className="design-results-heading"><h2>{catalog.selected.title}</h2>
        {catalog.purpose !== "SYSTEM_PLAN" && catalog.purpose !== "FORMAL_REVIEW" && <Link to={
          `/map/${encodeURIComponent(catalog.selected.topic)}?${new URLSearchParams({
            module: catalog.selected.key, release: String(catalog.sequence),
          })}#module-menus`}>查看系统总览 <Icon name="arrow" size={14} /></Link>}
      </div>
      {catalog.menus.length ? <MenuReference menus={catalog.menus} linkFor={(ref) => readHref(ref, catalog)} linkState={origin} />
        : <Feedback message="该系统在此发行暂无可读菜单模板" />}
    </> : <Feedback message={selected ? "该系统在此发行不可用，请重新选择业务系统。" : "选择业务系统后查看不同终端和角色的菜单模板。"} />}
  </section>;
}

export default PublishedDesignIndex;
