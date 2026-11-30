import { useEffect, useRef, useState } from "react";
import { Link, useLocation, useNavigate, useParams, useSearchParams } from "react-router";
import { Input, Segmented, Select, Tabs } from "antd";
import { currentLink, refLink, useRead } from "./api";
import type {
  Detail,
  DesignExample,
  Edge,
  Home,
  MapResult,
  Page,
  Search,
  Summary,
  Section,
  VersionEntry,
} from "./contracts";
import { Breadcrumb, Feedback, Icon, Load, Status } from "./main";
import { CardRows, TYPE } from "./explore";
import { MenuReference } from "./menu-reference";
import { ReadingGuide, readingTitle, TypeReading } from "./knowledge-reader";

const RELATION: Record<string, string> = {
  CONTAINS: "能力层级",
  HAS_SCENARIO: "业务场景",
  REALIZED_BY: "对应功能",
  GOVERNS: "业务规则",
  REQUIRES: "依赖",
  VARIANT_OF: "通用基线",
  IMPLEMENTED_BY: "实现",
  RELATED_TO: "相关知识",
  REFERENCES: "参考与引用",
  SUPERSEDED_BY: "后续替代版本",
  DESIGNED_AS: "页面设计",
  SUPPORTS: "支持",
  CONFLICTS_WITH: "冲突",
  ALTERNATIVE_TO: "替代",
};
const CLAIM: Record<string, string> = {
  DESIGN_ADVICE: "设计建议",
  PLATFORM_PRACTICE: "公开平台观察",
  HYPOTHESIS: "待检验推断",
  BUSINESS_FACT: "业务事实",
  AI_GENERATED: "AI 草稿",
};
const VALUE: Record<string, string> = {
  EXACT: "精确匹配",
  INPUT: "输入框",
  MULTI_SELECT: "多选",
  DATE_RANGE: "日期范围",
  IN: "多值匹配",
  RANGE: "区间",
  TEXT: "文本",
  ENUM: "枚举",
  DATE_TIME: "日期与时间",
  ROW: "行内",
  HEADER: "工具栏",
  BULK: "批量",
  FILTERED: "筛选结果",
  PARTIAL: "允许部分成功",
  CURSOR: "游标分页",
  DESC: "降序",
  ASC: "升序",
};
const DIM: Record<string, string> = {
  domain: "业务领域",
  industry: "行业",
  terminal: "终端",
  role: "角色",
  mode: "业务模式",
};

export function DesignIndex() {
  const [params, setParams] = useSearchParams();
  const kind = params.get("kind") || "UX_PATTERN";
  const q = params.get("q") || "";
  const domain = params.get("domain") || "";
  const release = params.get("release");
  const [draft, setDraft] = useState(q);
  useEffect(() => setDraft(q), [q]);
  const nav = useLocation();
  const pending = useRef(params);
  useEffect(() => { pending.current = params; }, [params]);
  function update(changes: Record<string, string | null>) {
    // 切换视图后立刻搜索时保留最新选择，避免第二次导航覆盖尚未提交的视图切换。
    const next = new URLSearchParams(pending.current);
    if (["kind", "domain", "q"].some((key) => key in changes)) {
      next.delete("cursor");
      next.delete("preview");
    }
    for (const [key, value] of Object.entries(changes)) {
      if (value) next.set(key, value);
      else next.delete(key);
    }
    pending.current = next;
    setParams(next, { state: { preserveScroll: "preview" in changes } });
  }
  const search = new URLSearchParams({ type: kind === "MENU" ? "UX_PATTERN" : kind, limit: "24" });
  for (const key of ["q", "domain", "cursor", "release"]) {
    const value = params.get(key);
    if (value) search.set(key, value);
  }
  const read = useRead<Search>("/search?" + search, kind !== "MENU");
  const home = useRead<Home>("/home" + (release ? "?release=" + encodeURIComponent(release) : ""));
  const currentRelease = home.data?.release?.sequence;
  return (
    <>
      <Breadcrumb current="产品设计" />
      <div className="page-header">
        <div><h1>产品设计中心</h1><p>按业务系统查功能、终端菜单和可复用的页面结构。</p></div>
      </div>
      <div className="design-toolbar">
        <Segmented aria-label="设计知识类型" value={kind} options={[
          { label: "页面设计", value: "UX_PATTERN" }, { label: "系统功能", value: "FUNCTION" }, { label: "菜单模板", value: "MENU" },
        ]} onChange={(value) => update({ kind: String(value) })} />
        {kind !== "MENU" && (
          <form onSubmit={(event) => { event.preventDefault(); update({ q: draft.trim() || null }); }}>
            <Input aria-label="搜索设计知识" allowClear prefix={<Icon name="search" size={16} />} placeholder="标题、字段或操作"
              value={draft} onChange={(event) => { setDraft(event.target.value); if (!event.target.value) update({ q: null }); }} />
            <Select aria-label="筛选设计领域" value={domain} onChange={(value) => update({ domain: value || null })}
              options={[{ label: "全部领域", value: "" }, ...(home.data?.domains || []).map((entry) => ({ label: entry.title, value: entry.code }))]} />
            <button className="button" type="submit">搜索</button>
          </form>
        )}
      </div>
      {kind === "MENU" ? <DesignMenus selected={params.get("module")} release={currentRelease} choose={(value) => update({ module: value })} /> : (
        <Load state={read}>
          {(data) => (
            <>
              <div className="design-results-heading"><h2>{kind === "FUNCTION" ? "功能清单" : "页面设计"}</h2><span>{data.total} 项</span></div>
              {!data.items.length && <Feedback message="没有符合条件的设计知识" />}
              {kind === "UX_PATTERN" ? <DesignCatalog items={data.items} selection={params.get("preview")} release={currentRelease}
                onSelection={(preview) => update({ preview })} /> : <CardRows items={data.items} release={currentRelease} />}
              <div className="pagination">
                {params.has("cursor") && <Link to={{ pathname: nav.pathname, search: "?" + new URLSearchParams([...params].filter(([key]) => key !== "cursor")) }} className="button">返回第一页</Link>}
                {data.nextCursor && <button className="button" onClick={() => update({ cursor: data.nextCursor })}>下一页 <Icon name="arrow" size={15} /></button>}
              </div>
            </>
          )}
        </Load>
      )}
    </>
  );
}

function DesignCatalog({ items, selection, release, onSelection }: {
  items: Summary[]; selection: string | null; release?: number; onSelection: (value: string | null) => void;
}) {
  const ref = (item: Summary) => item.ref.id + "@" + item.ref.version;
  const selected = items.find((item) => ref(item) === selection);
  return (
    <div className={"design-catalog" + (selected ? " has-preview" : "")}>
      <div className="design-catalog-results">
        {items.map((item) => (
          <button type="button" key={ref(item)} aria-pressed={item === selected} onClick={() => onSelection(item === selected ? null : ref(item))}>
            <span className="entry-icon"><Icon name="layout" size={18} /></span>
            <span><strong>{item.title}</strong><small>{item.summary}</small></span>
            <Icon name="chevron" size={14} />
          </button>
        ))}
      </div>
      {selected && <DesignQuickView key={ref(selected)} item={selected} release={release} close={() => onSelection(null)} />}
    </div>
  );
}

function DesignQuickView({ item, release, close }: { item: Summary; release?: number; close: () => void }) {
  const path = "/knowledge/" + encodeURIComponent(item.ref.id) + "/versions/" + item.ref.version + (release ? "?release=" + release : "");
  const read = useRead<Detail>(path);
  const preview = useRef<HTMLElement>(null);
  useEffect(() => {
    if (window.matchMedia("(max-width: 720px)").matches) preview.current?.scrollIntoView({ block: "start" });
  }, [item.ref.id, item.ref.version]);
  return (
    <aside ref={preview} className="design-quick" aria-label="页面字段与交互预览">
      <div className="preview-heading"><div><span className="quiet-label">页面设计</span><h2>{item.title}</h2></div>
        <button type="button" className="icon-button" aria-label="关闭页面预览" onClick={close}>×</button>
      </div>
      <Load state={read}>
        {(detail) => {
          const design = detail.designExample;
          const groups = [
            ["展示字段", design?.fields?.map((field) => field.label)],
            ["筛选条件", design?.filters?.map((field) => field.label)],
            ["页面操作", design?.actions?.map((action) => action.label)],
          ] as const;
          return (
            <>
              {groups.some(([, values]) => values?.length) ? groups.map(([label, values]) => values?.length ?
                <section className="quick-design-group" key={label}><h3>{label}</h3><ul>{values.map((value, index) => <li key={value + index}>{value}</li>)}</ul></section> : null
              ) : <div className="quick-design-group">
                <p>此版本暂无结构化页面样例。</p>
                {detail.sections.filter((section) => ["task", "elements", "actions"].includes(section.key) && section.text).map((section) =>
                  <details key={section.key}><summary>{section.label}</summary><p>{section.text}</p></details>)}
              </div>}
              <Link className="button primary" to={refLink(item.ref, detail.release.sequence)}>查看完整页面规范 <Icon name="arrow" size={15} /></Link>
            </>
          );
        }}
      </Load>
    </aside>
  );
}

function DesignMenus({ selected, release, choose }: { selected: string | null; release?: number; choose: (value: string) => void }) {
  const suffix = release ? "&release=" + release : "";
  const directory = useRead<MapResult>("/maps/atlas?limit=50" + suffix);
  const ref = selected || "";
  const topic = ref.split(".")[1] || "atlas";
  const detail = useRead<MapResult>("/maps/" + topic + "?module=" + encodeURIComponent(ref) + suffix, !!selected);
  return (
    <Load state={directory}>
      {(data) => (
        <section className="design-menu-browser">
          <label><strong>业务系统</strong>
            <Select showSearch optionFilterProp="label" aria-label="选择业务系统" placeholder="搜索或选择一个业务系统" value={selected ?? undefined}
              onChange={choose} options={data.moduleGroups.map((group) => ({
                label: group.title, options: group.modules.map((module) => ({ value: module.key, label: module.title })),
              }))} />
          </label>
          {selected ? <Load state={detail}>{(result) => result.module && (
            <>
              <div className="design-results-heading"><h2>{result.module.title}</h2><Link to={"/map/" + topic + "?module=" + encodeURIComponent(ref) + suffix + "#module-menus"}>查看系统总览 <Icon name="arrow" size={14} /></Link></div>
              {result.module.menus.length > 0 ? <MenuReference menus={result.module.menus} release={result.release?.sequence} /> : <Feedback message="该系统在此发行暂无可读菜单模板" />}
            </>
          )}</Load> : <Feedback message="选择业务系统后查看不同终端和角色的菜单模板。" />}
        </section>
      )}
    </Load>
  );
}

export function DetailPage() {
  const { id = "", version } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const [copied, setCopied] = useState("");
  const [search, set] = useSearchParams();
  const release = search.get("release");
  useEffect(() => setCopied(""), [id, version, release]);
  const representation = search.get("representation");
  const params = new URLSearchParams();
  if (release && version) params.set("release", release);
  if (representation && version) params.set("representation", representation);
  const base = "/knowledge/" + encodeURIComponent(id);
  const state = useRead<Detail>(
    base + (version ? "/versions/" + version : "") + "?" + params,
  );
  const home = useRead<Home>("/home" + (release ? "?release=" + encodeURIComponent(release) : ""));
  function setRepresentation(mode: string) {
    set((p) => {
      const next = new URLSearchParams(p);
      if (mode === "RAW") next.set("representation", mode);
      else next.delete("representation");
      return next;
    });
  }
  return (
    <Load state={state}>
      {(detail) => {
        const item = detail.summary;
        const ux = item.type === "UX_PATTERN";
        const domain = home.data?.domains.find(
          (d) => d.code === item.classification.primaryDomain,
        );
        const toc = [
          { id: "overview", label: "知识概览" },
          ...(detail.reading ? [
            { id: "reading", label: "一分钟读懂" }, { id: "audiences", label: "按角色阅读" },
            { id: "example", label: "模拟案例" },
          ] : []),
          ...(ux && detail.designExample
            ? [{ id: "preview", label: "页面结构预览" }]
            : []),
          { id: "content", label: readingTitle(item.type) },
          ...(detail.reading ? [{ id: "reading-gaps", label: "待核验与知识缺口" }] : []),
          { id: "relations", label: "关联知识" },
          { id: "evidence", label: "证据与来源" },
          { id: "versions", label: "版本历史" },
        ];
        return (
          <>
            <Breadcrumb
              current={item.title}
              parents={[
                {
                  to: ux ? "/design" : "/library",
                  label: ux ? "产品设计" : "业务百科",
                },
                ...(!ux && domain
                  ? [{ to: "/domains/" + domain.code, label: domain.title }]
                  : []),
              ]}
            />
            {location.state?.fromMap && <button className="button small reading-back" onClick={() => navigate(-1)}>返回地图工作区</button>}
            <div className="read-layout">
              <article className="knowledge-article">
                <header className="article-header" id="overview">
                  <div className="article-type">
                    <Icon name={ux ? "layout" : "branch"} size={20} />{" "}
                    {TYPE[item.type] || item.type}{" "}
                    {item.capabilityLevel && (
                      <span>{item.capabilityLevel}</span>
                    )}
                  </div>
                  <h1>{item.title}</h1>
                  {!detail.reading && <p className="lead">{item.summary}</p>}
                  <div className="reading-actions">
                    <button type="button" className="button small" onClick={async () => {
                      const href = new URL(refLink(item.ref, detail.release.sequence), window.location.origin).href;
                      try {
                        await navigator.clipboard.writeText(item.ref.id + "@" + item.ref.version + " · 发行 " + detail.release.sequence + "\n" + href);
                        setCopied("已复制精确引用");
                      } catch {
                        setCopied(href);
                      }
                    }}>复制精确引用</button>
                    {!version && <Link className="text-link" to={refLink(item.ref, detail.release.sequence)}>固定此版本</Link>}
                    {copied && <span role="status">{copied}</span>}
                  </div>

                </header>
                <details className="mobile-article-toc">
                  <summary>在此页面</summary>
                  <nav aria-label="知识章节">
                    {toc.map((entry) => <a href={"#" + entry.id} key={entry.id}>{entry.label}</a>)}
                  </nav>
                </details>
                <div className="context-band">
                  <div>
                    <strong>适用范围</strong>
                    <p>{detail.scope}</p>
                  </div>
                  <Status value={detail.applicability} />
                </div>
                {detail.reading && <ReadingGuide key={item.ref.id + "@" + item.ref.version + ":" + detail.release.sequence} reading={detail.reading} />}
                {detail.viewStatus === "INCOMPLETE" && (
                  <div className="gap-note" role="status">
                    当前仅显示可解析和获准读取的内容。
                  </div>
                )}
                {detail.designExample && (
                  <DesignPreview
                    key={item.ref.id}
                    sample={detail.designExample}
                    title={item.title}
                  />
                )}
                <section id="content" className="article-section">
                  <h2>{readingTitle(item.type)}</h2>
                  <TypeReading key={item.ref.id + "@" + item.ref.version} detail={detail} renderSection={(section) => (
                    <KnowledgeSection key={section.key} section={section} release={detail.release.sequence} />
                  )} />
                  {version && <details className="preview-section" open={detail.representation === "RAW" || undefined}>
                    <summary>开发者视图</summary>
                      <div className="segmented" aria-label="正文查看方式">
                        <button
                          className={
                            detail.representation === "RESOLVED" ? "chosen" : ""
                          }
                          onClick={() => setRepresentation("RESOLVED")}
                        >
                          解析投影
                        </button>
                        <button
                          className={
                            detail.representation === "RAW" ? "chosen" : ""
                          }
                          onClick={() => setRepresentation("RAW")}
                        >
                          原始字段
                        </button>
                      </div>
                  </details>}
                </section>
                {detail.reading && <section id="reading-gaps" className="article-section">
                  <h2>待核验与知识缺口</h2>
                  <ul>{detail.reading.gaps.map((gap) => <li key={gap}>{gap}</li>)}</ul>
                </section>}
                <section id="relations" className="article-section">
                  <h2>关联知识</h2>
                  <RelationGroups detail={detail} />
                </section>
                <section id="evidence" className="article-section">
                  <h2>证据与来源</h2>
                  <div className="chips">
                    {item.channel === "EXPLORE" && <Status value="CANDIDATE" />}
                    <Status value={item.lifecycle} />
                    <Status value={item.evidenceStatus} />
                    <span>卡片 v{item.ref.version}</span>
                    <span>
                      发行 #{detail.release.sequence} ·{" "}
                      {detail.release.selection === "PINNED"
                        ? "已固定"
                        : "当前"}
                    </span>
                  </div>
                <div className="classification">
                  {Object.entries(item.classification.facets)
                    .filter(([key]) => DIM[key])
                    .map(([key, values]) => (
                      <div key={key}>
                        <span>{DIM[key]}</span>
                        {values.map((v) =>
                          key === "domain" ? (
                            <Link key={v} to={"/domains/" + v}>
                              {home.data?.domains.find((d) => d.code === v)
                                ?.title || translate(v)}
                            </Link>
                          ) : (
                            <strong key={v}>{translate(v)}</strong>
                          ),
                        )}
                      </div>
                    ))}
                </div>
                  <p className="muted">
                    申报等级来自作者记录。有效证据等级随核验流程更新。
                  </p>
                  <div className="claim-list">
                    {detail.claims.map((claim) => (
                      <div className="claim" key={claim.key}>
                        <div className="chips">
                          <span>{CLAIM[claim.kind] || claim.kind}</span>
                          <span>申报 {claim.declaredLevel}</span>
                          <Status value={claim.effectiveLevel} />
                        </div>
                        <p>{claim.text}</p>
                        {claim.evidence.map((e) => (
                          <div
                            className="evidence"
                            key={e.sourceKey + e.locator}
                          >
                            <Icon name="book" size={16} />
                            <div>
                              {e.publicUrl &&
                              /^https?:\/\//.test(e.publicUrl) ? (
                                <a
                                  href={e.publicUrl}
                                  target="_blank"
                                  rel="noreferrer"
                                >
                                  {e.label} ↗
                                </a>
                              ) : (
                                e.label
                              )}
                              <small>{e.locator}</small>
                            </div>
                          </div>
                        ))}
                      </div>
                    ))}
                  </div>
                </section>
                <section id="versions" className="article-section">
                  <h2>版本历史</h2>
                  <Versions detail={detail} />
                </section>
              </article>
              <aside className="article-toc">
                <h2>在此页面</h2>
                {toc.map((t) => (
                  <a href={"#" + t.id} key={t.id}>
                    {t.label}
                  </a>
                ))}
                <div className="toc-note">
                  <Icon name="lock" size={15} />
                  <p>按当前账号权限读取。历史发行保留精确版本。</p>
                </div>
              </aside>
            </div>
          </>
        );
      }}
    </Load>
  );
}

function translate(value: string) {
  const names: Record<string, string> = {
    "industry.retail": "零售",
    "terminal.ops": "运营后台",
    "terminal.merchant": "商家端",
    "terminal.consumer": "消费者端",
    "terminal.service": "服务端",
    "terminal.api": "开放接口",
    "role.reviewer": "审核人员",
    "role.operator": "运营人员",
    "role.consumer": "消费者",
    "role.merchant": "商家",
    "role.integration": "集成人员",
    "mode.marketplace": "多商家平台",
    "mode.retail": "自营零售",
    "mode.advertising": "广告",
    "mode.commission": "佣金",
    "mode.subscription": "订阅",
    "industry.local-services": "本地生活",
    "industry.manufacturing": "制造业",
    "industry.healthcare": "医疗健康",
  };
  return names[value] || value;
}

function KnowledgeSection({
  section,
  release,
}: {
  section: Section;
  release: number;
}) {
  return (
    <div className="knowledge-section">
      <div>
        <h3>{section.label}</h3>
        {section.provenance.kind !== "OWN" && (
          <Link
            className="field-source"
            to={refLink(
              section.provenance.base || section.provenance.ref,
              release,
            )}
          >
            <Icon name="branch" size={14} />
            {section.provenance.kind === "INHERITED"
              ? "继承自"
              : "覆盖基线"}{" "}
            {section.provenance.base?.id || section.provenance.ref.id}
          </Link>
        )}
      </div>
      {section.format === "STRUCTURED" ? (
        <StructuredValue value={section.value} />
      ) : (
        <p>{section.text}</p>
      )}
    </div>
  );
}

function StructuredValue({ value }: { value: unknown }) {
  if (Array.isArray(value))
    return (
      <ul>
        {value.map((v, i) => (
          <li key={i}>
            <StructuredValue value={v} />
          </li>
        ))}
      </ul>
    );
  if (value && typeof value === "object")
    return (
      <dl className="key-values">
        {Object.entries(value).map(([k, v]) => (
          <div key={k}>
            <dt>{k}</dt>
            <dd>
              <StructuredValue value={v} />
            </dd>
          </div>
        ))}
      </dl>
    );
  return <>{value === null || value === undefined ? "—" : String(value)}</>;
}

function RelationGroups({ detail }: { detail: Detail }) {
  const ref = detail.summary.ref;
  const groups = Object.groupBy(
    detail.relations,
    (e) => RELATION[e.type] || "其他关联",
  );
  if (!detail.relations.length)
    return (
      <Feedback
        message={
          detail.representation === "RAW"
            ? "原始字段视图仅展示卡片自身的资料"
            : "当前发行暂无其他可读关联"
        }
      />
    );
  return (
    <>
      {Object.entries(groups).map(([label, edges]) => (
        <div className="relation-group" key={label}>
          <h3>{label}</h3>
          {edges?.map((edge) => (
            <RelationRow
              key={edge.ref.id}
              edge={edge}
              detail={detail}
              outbound={edge.source.id === ref.id}
            />
          ))}
        </div>
      ))}
    </>
  );
}

function RelationRow({
  edge,
  detail,
  outbound,
}: {
  edge: Edge;
  detail: Detail;
  outbound: boolean;
}) {
  const other = outbound ? edge.target : edge.source;
  return (
    <div className="relation-row">
      <Icon name="branch" size={17} />
      <div>
        <Link to={refLink(other, detail.release.sequence)}>
          {outbound ? edge.targetTitle : edge.sourceTitle}
          <Icon name="arrow" size={14} />
        </Link>
        <p>{edge.reason}</p>
        {edge.conditions && (
          <small>
            条件 ·{" "}
            {Object.entries(edge.conditions)
              .map(
                ([k, vals]) =>
                  (DIM[k] ||
                    (
                      {
                        grantsOperatingQualification: "授予经营资格",
                        bulkPolicy: "批量策略",
                      } as Record<string, string>
                    )[k] ||
                    k) +
                  " " +
                  (vals === "ANY"
                    ? "不限"
                    : vals
                        .map((v) =>
                          typeof v === "boolean"
                            ? v
                              ? "是"
                              : "否"
                            : translate(v),
                        )
                        .join(" / ")),
              )
              .join(" · ")}
          </small>
        )}
      </div>
      <Status value={edge.applicability} />
    </div>
  );
}

function Versions({ detail }: { detail: Detail }) {
  const [compare, setCompare] = useState(false);
  const base = "/knowledge/" + detail.summary.ref.id;
  const state = useRead<Page<VersionEntry>>(base + "/versions");
  return (
    <Load state={state}>
      {(data) => (
        <>
          <div className="version-list">
            {data.items.map((entry) => (
              <div key={entry.ref.version + ":" + entry.release.sequence}>
                <Icon name="branch" size={17} />
                {entry.state === "AVAILABLE" ? (
                  <Link to={refLink(entry.ref, entry.release.sequence)}>
                    卡片 v{entry.ref.version}
                  </Link>
                ) : (
                  <span>卡片 v{entry.ref.version}</span>
                )}
                <span>探索发行 #{entry.release.sequence}</span>
                <Status value={entry.state} />
              </div>
            ))}
          </div>
          <button
            className="button small"
            aria-expanded={compare}
            onClick={() => setCompare(!compare)}
          >
            {compare ? "收起对比" : "对比原始字段"}
          </button>
          {compare && (
            <Compare
              base={base}
              detail={detail}
              entries={data.items.filter((i) => i.state === "AVAILABLE")}
            />
          )}
        </>
      )}
    </Load>
  );
}

function Compare({
  base,
  detail,
  entries,
}: {
  base: string;
  detail: Detail;
  entries: VersionEntry[];
}) {
  const [selected, setSelected] = useState(0);
  const entry = entries[selected];
  if (!entry) return <p>没有可对比的版本。</p>;
  return (
    <div className="compare">
      <label>
        基准版本{" "}
        <select
          value={selected}
          onChange={(e) => setSelected(Number(e.target.value))}
        >
          {entries.map((v, i) => (
            <option key={i} value={i}>
              v{v.ref.version} · 发行 #{v.release.sequence}
            </option>
          ))}
        </select>
      </label>
      <Diff
        base={base}
        path={
          "/versions/" +
          detail.summary.ref.version +
          "/diff?release=" +
          detail.release.sequence +
          "&baseVersion=" +
          entry.ref.version +
          "&baseRelease=" +
          entry.release.sequence
        }
      />
    </div>
  );
}

function Diff({ base, path }: { base: string; path: string }) {
  const state = useRead<{
    changes: {
      path: string;
      kind: string;
      before?: unknown;
      after?: unknown;
    }[];
  }>(base + path);
  return (
    <Load state={state}>
      {(result) =>
        result.changes.length ? (
          <div>
            {result.changes.map((c) => (
              <div key={c.path}>
                {c.path} · {c.kind}
                <StructuredValue value={c.before} />
                <StructuredValue value={c.after} />
              </div>
            ))}
          </div>
        ) : (
          <p>原始字段一致。</p>
        )
      }
    </Load>
  );
}

function DesignPreview({
  sample,
  title,
}: {
  sample: DesignExample;
  title: string;
}) {
  const [selectedState, setState] = useState(0);
  const [feedback, setFeedback] = useState("");
  const {
    regions = [],
    fields = [],
    filters = [],
    actions = [],
    form = [],
    metrics = [],
    states = [],
    rules = [],
  } = sample;
  const field = (code: string) =>
    fields.find((f) => f.key === code)?.label || code;
  const name = (value: string) => VALUE[value] || value;
  return (
    <section id="preview" className="article-section ux-preview">
      <div className="section-head">
        <h2>页面结构预览</h2>
        <span className="badge badge-draft">结构化设计样例</span>
      </div>
      <div className="preview-frame">
        <div className="preview-title">
          <Icon name="window" size={20} />
          <strong>{title}</strong>
          <span>
            {title === "订单列表"
              ? "示意控件 · 无业务订单数据"
              : "设计示意 · 候选数据"}
          </span>
        </div>
        <div className="preview-regions">
          {regions.map((r) => (
            <div key={r.key}>
              <strong>{r.label}</strong>
              <small>{r.purpose}</small>
            </div>
          ))}
        </div>
        <div className="preview-filters">
          {filters.map((f) => (
            <label key={f.key}>
              {f.label}
              <div>
                <span>{name(f.componentType)}</span>
                <Icon
                  name={f.componentType === "INPUT" ? "search" : "chevron"}
                  size={14}
                />
              </div>
            </label>
          ))}
        </div>
        <div className="preview-results">
          <strong>{form.length ? "表单操作" : "查询结果"}</strong>
          <div>
            {actions
              .filter((a) => a.position !== "ROW")
              .map((a) => (
                <button
                  className="button small"
                  key={a.key}
                  onClick={() =>
                    setFeedback(
                      a.precondition || a.onSuccess || a.permission || "",
                    )
                  }
                >
                  {a.label}
                </button>
              ))}
          </div>
        </div>
        {feedback && (
          <p className="preview-feedback" role="status">
            {feedback}
          </p>
        )}
        <div className="table-scroll">
          <table>
            <thead>
              <tr>
                {fields.map((f) => (
                  <th key={f.key}>{f.label}</th>
                ))}
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr>
                <td colSpan={fields.length + 1}>
                  {states[selectedState]?.message || "无预览数据"}
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        {sample.pagination && (
          <div className="preview-pagination">
            <span>
              {name(sample.pagination.mode)} · 每页 {sample.pagination.pageSize}{" "}
              条
            </span>
            <span>
              {(sample.sort || [])
                .map((s) => field(s.field) + " " + name(s.order))
                .join(" / ")}
            </span>
          </div>
        )}
      </div>
      <Tabs
        items={[
          {
            key: "fields",
            label: "展示字段",
            children: (
              <div className="table-scroll">
                <table>
                  <thead>
                    <tr>
                      <th>字段</th>
                      <th>类型</th>
                      <th>格式</th>
                    </tr>
                  </thead>
                  <tbody>
                    {fields.map((f) => (
                      <tr key={f.key}>
                        <td>{f.label}</td>
                        <td>{name(f.fieldType)}</td>
                        <td>{f.format || "—"}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ),
          },
          {
            key: "filters",
            label: "查询方式",
            children: (
              <div className="table-scroll">
                <table>
                  <thead>
                    <tr>
                      <th>查询</th>
                      <th>组件</th>
                      <th>匹配</th>
                    </tr>
                  </thead>
                  <tbody>
                    {filters.map((f) => (
                      <tr key={f.key}>
                        <td>{f.label}</td>
                        <td>{name(f.componentType)}</td>
                        <td>{name(f.matchType)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ),
          },
          {
            key: "actions",
            label: "操作与权限",
            children: (
              <>
                <div className="table-scroll">
                  <table>
                    <thead>
                      <tr>
                        <th>操作</th>
                        <th>位置</th>
                        <th>权限与条件</th>
                      </tr>
                    </thead>
                    <tbody>
                      {actions.map((a) => (
                        <tr key={a.key}>
                          <td>{a.label}</td>
                          <td>{name(a.position)}</td>
                          <td>{a.permission || a.precondition}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
                {sample.bulk && (
                  <p>
                    批量范围 {name(sample.bulk.selection)} ·{" "}
                    {name(sample.bulk.failureMode)}
                    {sample.bulk.confirmScope && " · 提交前确认范围"}
                  </p>
                )}
                {rules.map((r) => (
                  <p key={r.ref}>{r.note}</p>
                ))}
              </>
            ),
          },
          {
            key: "states",
            label: "状态演示",
            children: (
              <>
                <div className="preview-state-buttons">
                  {states.map((s, i) => (
                    <button
                      key={s.key}
                      className={
                        "button small " + (selectedState === i ? "chosen" : "")
                      }
                      onClick={() => setState(i)}
                    >
                      {s.label}
                    </button>
                  ))}
                </div>
                <p>
                  {states[selectedState]?.message} ·{" "}
                  {states[selectedState]?.recovery}
                </p>
              </>
            ),
          },
          {
            key: "metrics",
            label: "图表与表单",
            children: (
              <>
                {form.length || metrics.length ? (
                  <StructuredValue value={[...form, ...metrics]} />
                ) : (
                  <p className="muted">该样例的指标、图表与表单待补充。</p>
                )}
              </>
            ),
          },
        ]}
      />
    </section>
  );
}
