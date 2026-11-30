import { useState } from "react";
import { Link, useParams, useSearchParams } from "react-router";
import { Select } from "antd";
import { currentLink, refLink, useRead } from "./api";
import type {
  DomainDetail,
  Home,
  MapNode,
  MapResult,
  ModuleOverview,
  ModuleSummary,
  Page,
  Search,
  Summary,
  Term,
  Topic,
} from "./contracts";
import { Breadcrumb, Feedback, Icon, Load, SearchBox, Status } from "./main";
import { SystemPackExport } from "./system-pack";

export const TYPE: Record<string, string> = {
  CAPABILITY: "业务能力",
  SCENARIO: "业务场景",
  FUNCTION: "功能",
  RULE: "业务规则",
  FLOW: "业务流程",
  UX_PATTERN: "页面设计",
  ACCESS_PATTERN: "权限设计",
  METRIC: "指标",
  DOMAIN_MODEL: "领域模型",
  TEST_SCENARIO: "验证场景",
  TECH_SOLUTION: "技术方案",
  CASE_STUDY: "业务案例",
};
const TOPIC_ICON: Record<string, string> = {
  ecommerce: "shop",
  marketing: "gift",
  discovery: "search",
  "b-end": "window",
  "c-end": "mobile",
  membership: "people",
  commercialization: "chart",
  "open-platform": "code",
};
const QUICK = ["店铺", "商家入驻", "抽奖超时怎么办", "B端订单页面", "SKU"];
const DIMENSIONS: Record<string, string> = {
  domain: "业务领域",
  industry: "行业",
  terminal: "终端",
  role: "角色",
  mode: "业务模式",
  type: "知识类型",
  evidence: "证据状态",
  source: "来源",
};

export function SectionHead({
  title,
  caption,
  link,
  label,
  icon,
}: {
  title: string;
  caption?: string;
  link?: string;
  label?: string;
  icon?: string;
}) {
  return (
    <header className="section-head">
      <div>
        <h2>
          {icon && <Icon name={icon} size={21} />} {title}
        </h2>
        {caption && <p>{caption}</p>}
      </div>
      {link && (
        <Link className="text-link" to={link}>
          {label} <Icon name="arrow" size={16} />
        </Link>
      )}
    </header>
  );
}

function TopicGrid({ topics }: { topics: Topic[] }) {
  return (
    <div className="topic-grid">
      {topics.map((topic) => (
        <Link
          className={
            "topic-tile " + (topic.status === "PLANNED" ? "planned-tile" : "")
          }
          to={"/map/" + topic.key}
          key={topic.key}
        >
          <span className={"topic-icon tone-" + topic.key}>
            <Icon name={TOPIC_ICON[topic.key]} size={22} />
          </span>
          <span className="tile-title">{topic.title}</span>
          <Icon name="arrow" size={15} />
          <span className="tile-meta">
            {topic.status === "PLANNED"
              ? "待建设"
              : "研究候选 · " + topic.count + " 张"}
          </span>
        </Link>
      ))}
    </div>
  );
}

function ConceptGraphic() {
  return (
    <div className="concept" aria-hidden="true">
      <div className="route-line route-a" />
      <div className="route-line route-b" />
      <div className="route-line route-c" />
      <div className="concept-core">
        <Icon name="atlas" size={39} />
        <span>业务知识</span>
      </div>
      <div className="concept-tag tag-a">
        <Icon name="shop" size={17} /> 领域
      </div>
      <div className="concept-tag tag-b">
        <Icon name="branch" size={17} /> 能力
      </div>
      <div className="concept-tag tag-c">
        <Icon name="layout" size={17} /> 页面
      </div>
    </div>
  );
}

export function HomePage() {
  const state = useRead<Home>("/home");
  const map = useRead<MapResult>("/maps/ecommerce?limit=50");
  return (
    <>
      <section className="hero">
        <div className="hero-copy">
          <span className="eyebrow">
            <span className="signal" /> 业务知识百科
          </span>
          <h1>
            读懂业务，
            <br className="hero-break" />
            设计更好的系统。
          </h1>
          <p>从领域、能力和场景出发，查找可信的业务设计参考。</p>
          <SearchBox />
          <div className="quick">
            <span>常用查询</span>
            {QUICK.map((text) => (
              <Link key={text} to={"/search?q=" + encodeURIComponent(text)}>
                {text}
              </Link>
            ))}
          </div>
        </div>
        <ConceptGraphic />
      </section>
      <Load state={state}>
        {(data) => (
          <>
            <section className="home-section">
              <SectionHead
                title="业务专题"
                caption="按业务任务探索，了解各专题的知识积累与建设缺口。"
                link="/map"
                label="浏览地图"
              />
              <TopicGrid topics={data.topics} />
            </section>
            <section className="home-section">
              <SectionHead
                title="电商业务地图"
                caption="查看供给、交易、履约与售后的能力分布。"
                link="/map/ecommerce"
                label="打开电商地图"
              />
              <Load state={map}>
                {(result) => (
                  <div className="home-map">
                    {result.nodes
                      .filter((n) => n.level === "L0")
                      .map((n) => (
                        <Link to={"/domains/" + n.domain} key={n.key}>
                          <span className="map-dot" data-state={n.status} />
                          <div>
                            <strong>{n.label}</strong>
                            <small>{n.definition}</small>
                          </div>
                          <Icon name="chevron" size={14} />
                        </Link>
                      ))}
                  </div>
                )}
              </Load>
            </section>
            <section className="home-section">
              <SectionHead
                title="产品设计参考"
                caption="从真实知识卡片查看字段、筛选、业务权限和通用模式。"
                link="/design"
                label="全部页面设计"
              />
              <div className="design-grid">
                {data.featured
                  .filter((x) => x.type === "UX_PATTERN")
                  .slice(0, 3)
                  .map((x) => (
                    <DesignTile item={x} key={x.ref.id} />
                  ))}
              </div>
            </section>
          </>
        )}
      </Load>
    </>
  );
}

export function DesignTile({ item }: { item: Summary }) {
  return (
    <Link className="design-tile" to={currentLink(item.ref.id)}>
      <div className="miniature" aria-hidden="true">
        <div className="mini-rail">
          <i />
          <i />
          <i />
          <i />
        </div>
        <div className="mini-body">
          <span>{item.title}</span>
          <div className="mini-filters">
            <i />
            <i />
            <i />
          </div>
          <div className="mini-table">
            {[1, 2, 3, 4].map((row) => (
              <div key={row}>
                <i />
                <i />
                <i />
                <i />
              </div>
            ))}
          </div>
        </div>
      </div>
      <div className="design-tile-caption">
        <div>
          <strong>{item.title}</strong>
          <p>{item.summary}</p>
        </div>
        <Icon name="arrow" size={17} />
      </div>
    </Link>
  );
}

export function CardRows({
  items,
  tone,
  release,
}: {
  items: Summary[];
  tone?: string;
  release?: number;
}) {
  if (!items.length) return <Feedback message="当前范围暂无可读知识" />;
  return (
    <div className="knowledge-rows">
      {items.map((item) => (
        <Link
          className="knowledge-row"
          to={release ? refLink(item.ref, release) : currentLink(item.ref.id)}
          key={item.ref.id}
        >
          <span className="row-icon">
            <Icon
              name={
                item.type === "UX_PATTERN"
                  ? "layout"
                  : item.type === "CAPABILITY"
                    ? "branch"
                    : "book"
              }
              size={19}
            />
          </span>
          <span>
            <strong>{item.title}</strong>
            <small>{item.summary}</small>
          </span>
          <span className="row-meta">
            <span>{TYPE[item.type] || item.type}</span>
            {tone && (
              <Status
                value={
                  item.lifecycle === "PUBLISHED" ? "PUBLISHED" : "CANDIDATE"
                }
              />
            )}
          </span>
          <Icon name="chevron" size={16} />
        </Link>
      ))}
    </div>
  );
}

export function MapPage() {
  const { topic = "atlas" } = useParams();
  const state = useRead<Home>("/home");
  const [params, setParams] = useSearchParams();
  const cursor = params.get("cursor");
  const nodeKey = params.get("node");
  const moduleKey = params.get("module");
  const pinnedRelease = params.get("release");
  const mode = params.get("view") || (nodeKey ? "tree" : "panorama");
  const read = useRead<MapResult>(
    "/maps/" +
      topic +
      "?limit=50" +
      (nodeKey ? "&parentKey=" + encodeURIComponent(nodeKey) : "") +
      (cursor ? "&cursor=" + encodeURIComponent(cursor) : "") +
      (moduleKey ? "&module=" + encodeURIComponent(moduleKey) : "") +
      (pinnedRelease ? "&release=" + encodeURIComponent(pinnedRelease) : ""),
  );
  return (
    <>
      <Breadcrumb current="业务地图" />
      <div className="page-header">
        <div>
          <h1>业务全景地图</h1>
          <p>沿业务领域下钻，从能力到场景与规则。</p>
        </div>
        <div className="map-key">
          <Status value="CANDIDATE" />
          <Status value="PLANNED" />
        </div>
      </div>
      <Load state={state}>
        {(home) => {
          const selected = home.topics.find((t) => t.key === topic);
          return (
            <div className="map-layout">
              <aside className="sidebar-panel">
                <h2>专题导航</h2>
                <Link
                  className={topic === "atlas" ? "is-selected" : ""}
                  to="/map"
                >
                  <Icon name="globe" size={16} /> 全部专题
                </Link>
                {home.topics.map((t) => (
                  <Link
                    key={t.key}
                    className={topic === t.key ? "is-selected" : ""}
                    to={"/map/" + t.key}
                  >
                    <Icon name={TOPIC_ICON[t.key]} size={16} />
                    {t.title}
                  </Link>
                ))}
              </aside>
              <div>
                {topic === "atlas" ? (
                  <>
                    <nav
                      className="segmented map-view-tabs"
                      aria-label="地图入口"
                    >
                      <Link
                        to="/map"
                        className={mode !== "systems" ? "chosen" : ""}
                      >
                        业务专题
                      </Link>
                      <Link
                        to="/map?view=systems"
                        className={mode === "systems" ? "chosen" : ""}
                      >
                        业务系统
                      </Link>
                    </nav>
                    {mode === "systems" ? (
                      <Load state={read}>
                        {(data) => (
                          <SystemDirectory
                            groups={data.moduleGroups}
                            release={data.release?.sequence}
                          />
                        )}
                      </Load>
                    ) : (
                      <TopicGrid topics={home.topics} />
                    )}
                  </>
                ) : (
                  <>
                    <section className="subheader">
                      <h2>{selected?.title || topic}</h2>
                      <p>{selected?.definition}</p>
                      {selected?.gap && (
                        <div className="gap-note">
                          <Icon name="branch" size={17} />
                          <div>
                            <strong>建设缺口</strong>
                            <p>{selected.gap}</p>
                          </div>
                        </div>
                      )}
                    </section>
                    <Load state={read}>
                      {(data) => (
                        <>
                          <div
                            className="segmented map-view-tabs"
                            role="group"
                            aria-label="地图视图"
                          >
                            {[
                              ["panorama", "全景地图"],
                              ["tree", "能力树"],
                              ["flow", "业务流程"],
                            ].map(([key, label]) => (
                              <button
                                key={key}
                                className={mode === key ? "chosen" : ""}
                                aria-pressed={mode === key}
                                onClick={() => setParams({ view: key })}
                              >
                                {label}
                              </button>
                            ))}
                          </div>
                          {mode === "panorama" &&
                            (data.module ? (
                              <ModuleArticle
                                module={data.module}
                                release={data.release?.sequence}
                                topic={topic}
                                back={() =>
                                  setParams(
                                    pinnedRelease
                                      ? { release: pinnedRelease }
                                      : {},
                                  )
                                }
                              />
                            ) : (
                              <div className="module-map">
                                {data.moduleGroups?.map((group) => (
                                  <section key={group.title}>
                                    <h3>{group.title}</h3>
                                    <div className="module-tiles">
                                      {group.modules.map((module) => (
                                        <button
                                          key={module.key}
                                          onClick={() =>
                                            setParams({ module: module.key })
                                          }
                                          className="module-tile"
                                        >
                                          <ModuleTileContent module={module} />
                                        </button>
                                      ))}
                                    </div>
                                  </section>
                                ))}
                                {!data.moduleGroups?.length && (
                                  <Feedback message="此发行的目录可从能力树查看" />
                                )}
                              </div>
                            ))}
                          {mode === "flow" &&
                            (data.flows?.length ? (
                              <CardRows
                                items={data.flows}
                                release={data.release?.sequence}
                              />
                            ) : (
                              <Feedback message="此专题的流程知识待建设" />
                            ))}
                          {mode === "tree" && (
                            <>
                              {(nodeKey || cursor) && (
                                <button
                                  className="button"
                                  onClick={() => setParams({ view: "tree" })}
                                >
                                  返回完整地图
                                </button>
                              )}
                              <div className="map-tree">
                                {data.nodes.length ? (
                                  <MapNodes
                                    nodes={data.nodes}
                                    release={data.release?.sequence}
                                    down={(k) =>
                                      setParams({ view: "tree", node: k })
                                    }
                                  />
                                ) : (
                                  <Feedback message="此节点下暂无知识" />
                                )}
                              </div>
                              {data.nextCursor && (
                                <button
                                  className="button"
                                  onClick={() =>
                                    setParams((p) => {
                                      const next = new URLSearchParams(p);
                                      next.set("cursor", data.nextCursor!);
                                      return next;
                                    })
                                  }
                                >
                                  继续查看
                                </button>
                              )}
                            </>
                          )}
                        </>
                      )}
                    </Load>
                  </>
                )}
              </div>
            </div>
          );
        }}
      </Load>
    </>
  );
}

function ModuleTileContent({ module }: { module: ModuleSummary }) {
  return (
    <>
      <span className="map-dot" data-state={module.status} />
      <strong>{module.title}</strong>
      <small>{module.count ? module.count + " 张可读知识" : "待建设"}</small>
      <Icon name="chevron" size={14} />
    </>
  );
}

function SystemDirectory({
  groups,
  release,
}: {
  groups: MapResult["moduleGroups"];
  release?: number;
}) {
  if (!groups.length) return <Feedback message="此发行没有业务系统目录" />;
  return (
    <div className="module-map">
      <h2>业务系统库</h2>
      {groups.map((group) => (
        <section key={group.title}>
          <h3>{group.title}</h3>
          <div className="module-tiles">
            {group.modules.map((module) => (
              <Link
                className="module-tile"
                key={module.key}
                to={
                  "/map/" +
                  module.key.split(".")[1] +
                  "?module=" +
                  encodeURIComponent(module.key) +
                  (release ? "&release=" + release : "")
                }
              >
                <ModuleTileContent module={module} />
              </Link>
            ))}
          </div>
        </section>
      ))}
    </div>
  );
}

const moduleSections = [
  ["CAPABILITY", "业务能力"],
  ["SCENARIO", "业务场景"],
  ["FUNCTION", "系统功能清单"],
  ["UX_PATTERN", "页面设计参考"],
  ["RULE", "业务规则"],
  ["FLOW", "业务流程"],
  ["METRIC", "数据指标"],
  ["DOMAIN_MODEL", "领域模型"],
  ["ACCESS_PATTERN", "权限参考"],
  ["TECHNIQUE", "技术参考"],
  ["CHECK", "验证参考"],
  ["CASE", "案例"],
];

function ModuleArticle({
  module,
  release,
  topic,
  back,
}: {
  module: ModuleOverview;
  release?: number;
  topic: string;
  back: () => void;
}) {
  return (
    <article className="module-overview">
      <button className="button small" onClick={back}>
        返回全景地图
      </button>
      <header className="module-heading">
        <div>
          <span className="eyebrow">业务模块</span>
          <h2>{module.title}</h2>
          {module.definition && <p>{module.definition}</p>}
        </div>
        <Status value={module.status} />
      </header>
      {release && module.knowledge.length > 0 && (
        <SystemPackExport key={module.key + "@" + release} module={module} topic={topic} release={release} labels={moduleSections} />
      )}
      {module.knowledge.length > 0 && (
        <nav className="module-metrics" aria-label="模块内容">
          {moduleSections.slice(0, 4).map(([type, name]) =>
            module.counts[type] ? (
              <a key={type} href={"#module-" + type}>
                <strong>{module.counts[type]}</strong>
                <span>{name}</span>
              </a>
            ) : (
              <div key={type}>
                <strong>0</strong>
                <span>{name}</span>
              </div>
            ),
          )}
        </nav>
      )}
      {module.knowledge.length > 0 && (
        <nav className="module-chapters" aria-label="系统章节">
          {moduleSections
            .slice(4)
            .filter(([type]) => module.counts[type])
            .map(([type, label]) => (
              <a key={type} href={"#module-" + type}>
                {label}
              </a>
            ))}
          {module.menus.length > 0 && <a href="#module-menus">运营菜单</a>}
          {module.dependencies.length > 0 && (
            <a href="#module-dependencies">上下游依赖</a>
          )}
          {module.gaps.length > 0 && <a href="#module-gaps">知识缺口</a>}
        </nav>
      )}
      {module.objects.length > 0 && (
        <section className="article-section">
          <h2>业务对象及角色</h2>
          <ul>
            {module.objects.map((o) => (
              <li key={o}>{o}</li>
            ))}
          </ul>
        </section>
      )}
      {module.lifecycle.length > 0 && (
        <section className="article-section">
          <h2>业务生命周期</h2>
          <ol className="module-lifecycle">
            {module.lifecycle.map((step) => (
              <li key={step}>{step}</li>
            ))}
          </ol>
        </section>
      )}
      {module.menus.length > 0 && (
        <section id="module-menus" className="article-section">
          <h2>系统菜单参考</h2>
          <div className="module-menus">
            {module.menus.map((menu) => (
              <div key={menu.terminal + menu.role}>
                <h3>{menu.role}</h3>
                {menu.entries.map((entry) => (
                  <Link
                    key={entry.path.join("/")}
                    to={refLink(entry.ref, release)}
                  >
                    {entry.path.join(" / ")}
                    <Icon name="chevron" size={14} />
                  </Link>
                ))}
              </div>
            ))}
          </div>
        </section>
      )}
      {module.gaps.length > 0 && (
        <section id="module-gaps" className="article-section">
          <h2>当前知识缺口</h2>
          <ul>
            {module.gaps.map((g) => (
              <li key={g}>{g}</li>
            ))}
          </ul>
        </section>
      )}
      {!module.knowledge.length && (
        <Feedback message="该模块仍待建设">
          <Link to={"/domains/" + module.domain}>查看所属领域</Link>
        </Feedback>
      )}
      {module.dependencies.length > 0 && (
        <section id="module-dependencies" className="article-section">
          <h2>上下游依赖</h2>
          <div className="module-menus">
            {module.dependencies.map((dep) => (
              <div key={dep.source.id + dep.target.id}>
                <Link to={refLink(dep.source, release)}>{dep.sourceTitle}</Link>
                <Icon name="arrow" size={15} />
                <Link to={refLink(dep.target, release)}>{dep.targetTitle}</Link>
                <small>
                  {dep.strength === "HARD" ? "必要依赖" : "参考依赖"} ·{" "}
                  {dep.reason}
                </small>
              </div>
            ))}
          </div>
        </section>
      )}
      {moduleSections
        .filter(([type]) => module.counts[type])
        .map(([type, label]) => (
          <section id={"module-" + type} className="article-section" key={type}>
            <h2>{label}</h2>
            <CardRows
              items={module.knowledge.filter((c) => c.type === type)}
              release={release}
            />
          </section>
        ))}
    </article>
  );
}

function MapNodes({
  nodes,
  down,
  parent = null,
  release,
}: {
  nodes: MapNode[];
  down: (key: string) => void;
  parent?: string | null;
  release?: number;
}) {
  const roots = nodes.filter(
    (n) =>
      n.parentKey === parent ||
      (parent === null && !nodes.some((x) => x.key === n.parentKey)),
  );
  return (
    <ul>
      {roots.map((node) => (
        <li key={node.key}>
          <div className={"map-row map-level-" + (node.level || "L0")}>
            <span className="map-dot" data-state={node.status} />
            <div className="map-main">
              {node.ref ? (
                <Link to={refLink(node.ref, release)}>{node.label}</Link>
              ) : node.nodeKind === "GROUP" && node.domain ? (
                <Link to={"/domains/" + node.domain}>{node.label}</Link>
              ) : (
                <strong>{node.label}</strong>
              )}
              {node.definition && <small>{node.definition}</small>}
            </div>
            {node.level && <span className="level">{node.level}</span>}
            {node.status === "PLANNED" && <Status value="PLANNED" />}
            {node.hasChildren &&
              !nodes.some((n) => n.parentKey === node.key) && (
                <button className="button small" onClick={() => down(node.key)}>
                  查看子节点
                </button>
              )}
          </div>
          {nodes.some((n) => n.parentKey === node.key) && (
            <MapNodes
              nodes={nodes}
              down={down}
              parent={node.key}
              release={release}
            />
          )}
        </li>
      ))}
    </ul>
  );
}

export function Library() {
  const state = useRead<Home>("/home");
  return (
    <>
      <Breadcrumb current="业务百科" />
      <div className="page-header">
        <div>
          <h1>业务百科</h1>
          <p>按领域查阅业务能力、场景、规则及设计参考。</p>
        </div>
        <div className="module-chapters">
          <Link className="button" to="/map?view=systems">
            业务系统库 <Icon name="arrow" size={16} />
          </Link>
          <Link className="button" to="/terms">
            业务术语 <Icon name="arrow" size={16} />
          </Link>
        </div>
      </div>
      <Load state={state}>
        {(data) => (
          <div className="directory">
            {data.domains.map((domain) => (
              <Link to={"/domains/" + domain.code} key={domain.code}>
                <div>
                  <h2>{domain.title}</h2>
                  <p>{domain.definition}</p>
                </div>
                {domain.count > 0 ? (
                  <span>{domain.count} 张知识</span>
                ) : (
                  <Status value="PLANNED" />
                )}
                <Icon name="chevron" size={16} />
              </Link>
            ))}
          </div>
        )}
      </Load>
    </>
  );
}

export function DomainPage() {
  const { code } = useParams();
  const state = useRead<DomainDetail>(
    "/domains/" + encodeURIComponent(code ?? ""),
  );
  const [filter, setFilter] = useState("");
  return (
    <Load state={state}>
      {({ domain: d, knowledge, gaps }) => (
        <>
          <Breadcrumb
            current={d.title}
            parents={[{ to: "/library", label: "业务百科" }]}
          />
          <div className="page-header">
            <div>
              <div className="eyebrow">
                <Icon name="globe" size={16} /> L0 业务领域
              </div>
              <h1>{d.title}</h1>
              <p>{d.definition}</p>
            </div>
            <Status value={d.status} />
          </div>
          <div className="domain-content">
            <div>
              <div className="section-head">
                <h2>领域知识</h2>
                <Select
                  aria-label="筛选知识类型"
                  value={filter || undefined}
                  placeholder="全部类型"
                  allowClear
                  onChange={(v) => setFilter(v || "")}
                  options={[...new Set(knowledge.items.map((x) => x.type))].map(
                    (type) => ({ value: type, label: TYPE[type] || type }),
                  )}
                  style={{ minWidth: 136 }}
                />
              </div>
              <CardRows
                items={knowledge.items.filter(
                  (x) => !filter || x.type === filter,
                )}
              />
            </div>
            <aside className="side-info">
              <h2>建设缺口</h2>
              {gaps.length ? (
                <ul>
                  {gaps.map((g, i) => (
                    <li key={i}>{g.title}</li>
                  ))}
                </ul>
              ) : (
                <p>暂无登记的目录缺口。</p>
              )}
              <h2>收录专题</h2>
              <div className="side-links">
                {d.topicKeys.map((t) => (
                  <Link key={t} to={"/map/" + t}>
                    {(
                      {
                        ecommerce: "电商交易",
                        marketing: "营销增长",
                        discovery: "搜索推荐广告",
                        "b-end": "B 端通用能力",
                        "c-end": "C 端应用场景",
                        membership: "用户及会员",
                        commercialization: "商业化运营",
                        "open-platform": "开放平台",
                      } as Record<string, string>
                    )[t] || t}
                    <Icon name="chevron" size={13} />
                  </Link>
                ))}
              </div>
            </aside>
          </div>
        </>
      )}
    </Load>
  );
}

export function SearchPage() {
  const [params, set] = useSearchParams();
  const query = params.get("q") || "";
  const read = useRead<Search>("/search?" + params.toString());
  const [previous, setPrevious] = useState<string[]>([]);
  function filter(dim: string, values: string[]) {
    const next = new URLSearchParams(params);
    next.delete(dim);
    next.delete("cursor");
    values.forEach((v) => next.append(dim, v));
    setPrevious([]);
    set(next);
  }
  function changeCursor(value?: string) {
    const next = new URLSearchParams(params);
    if (value) next.set("cursor", value);
    else next.delete("cursor");
    set(next);
  }
  return (
    <>
      <Breadcrumb current="搜索" />
      <div className="page-header">
        <div>
          <h1>搜索知识</h1>
          <p>按术语、标题或内容查找可读知识。</p>
        </div>
      </div>
      <SearchBox initial={query} />
      <Load state={read}>
        {(data) => (
          <div className="search-layout">
            <aside className="sidebar-panel facets">
              <h2>筛选</h2>
              {Object.keys(DIMENSIONS)
                .filter(
                  (dim) =>
                    data.facets.some((f) => f.dimension === dim) ||
                    params.has(dim),
                )
                .map((dim) => {
                  const facet = data.facets.find((f) => f.dimension === dim);
                  const selected = params.getAll(dim);
                  const options = (facet?.buckets || []).map((b) => ({
                    value: b.code,
                    label:
                      (dim === "type" ? TYPE[b.code] || b.label : b.label) +
                      " · " +
                      b.count,
                  }));
                  selected
                    .filter((v) => !options.some((o) => o.value === v))
                    .forEach((v) =>
                      options.push({ value: v, label: TYPE[v] || v }),
                    );
                  return (
                    <label key={dim}>
                      {DIMENSIONS[dim]}
                      <Select
                        mode="multiple"
                        aria-label={DIMENSIONS[dim]}
                        placeholder="不限"
                        allowClear
                        value={selected}
                        options={options}
                        onChange={(v) => filter(dim, v)}
                      />
                    </label>
                  );
                })}
              {!data.facets.length && <p>暂无可选分面。</p>}
            </aside>
            <div>
              <div className="search-meta">
                <h2>{query ? "“" + query + "”" : "全部知识"}</h2>
                <span>{data.total} 条知识</span>
              </div>
              {data.terms.length > 0 && (
                <div className="term-results">
                  {data.terms.map((t) => (
                    <Link to={"/terms/" + t.code} key={t.code}>
                      <Icon name="book" size={17} />
                      <strong>{t.label}</strong>
                      <span>{t.aliases.join(" · ")}</span>
                      <Icon name="chevron" size={15} />
                    </Link>
                  ))}
                </div>
              )}
              {data.items.length ? (
                <CardRows items={data.items} tone="candidate" />
              ) : (
                <Feedback message={data.gap || "没有符合筛选条件的知识"}>
                  {query.toLowerCase() === "cps" && (
                    <Link to="/map/commercialization">浏览商业化运营</Link>
                  )}
                </Feedback>
              )}
              <div className="pagination">
                {previous.length > 0 && (
                  <button
                    className="button"
                    onClick={() => {
                      changeCursor(previous.at(-1));
                      setPrevious(previous.slice(0, -1));
                    }}
                  >
                    上一页
                  </button>
                )}
                {data.nextCursor && (
                  <button
                    className="button"
                    onClick={() => {
                      setPrevious([...previous, params.get("cursor") || ""]);
                      changeCursor(data.nextCursor || undefined);
                    }}
                  >
                    下一页 <Icon name="arrow" size={15} />
                  </button>
                )}
              </div>
            </div>
          </div>
        )}
      </Load>
    </>
  );
}

export function TermsPage() {
  const { code } = useParams();
  const [params, set] = useSearchParams();
  const q = params.get("q") || "";
  const [text, setText] = useState(q);
  const list = useRead<Page<Term>>("/terms?" + params.toString());
  return (
    <>
      <Breadcrumb
        current="业务术语"
        parents={[{ label: "业务百科", to: "/library" }]}
      />
      <div className="page-header">
        <div>
          <h1>业务术语</h1>
          <p>查定义、英文缩写、别名及相关业务知识。</p>
        </div>
      </div>
      <form
        className="search-box term-search"
        onSubmit={(e) => {
          e.preventDefault();
          set({ q: text });
        }}
      >
        <Icon name="search" />
        <input
          aria-label="搜索术语"
          value={text}
          onChange={(e) => setText(e.target.value)}
          placeholder="输入 SKU、CTR 或中文术语"
        />
        <button>搜索</button>
      </form>
      <div className="terms-layout">
        <Load state={list}>
          {(data) => (
            <div className="sidebar-panel terminology">
              <h2>词条</h2>
              {data.items.map((t) => (
                <Link
                  className={code === t.code ? "is-selected" : ""}
                  key={t.code}
                  to={"/terms/" + t.code}
                >
                  {t.label}
                </Link>
              ))}
              {!data.items.length && <p>未找到匹配词条。</p>}
            </div>
          )}
        </Load>
        {code ? (
          <TermArticle code={code} />
        ) : (
          <Feedback message="从词条列表选择一个术语" />
        )}
      </div>
    </>
  );
}

function TermArticle({ code }: { code: string }) {
  const state = useRead<Term>("/terms/" + code);
  const home = useRead<Home>("/home");
  const search = useRead<Search>("/search?limit=50");
  return (
    <Load state={state}>
      {(t) => (
        <article className="term-article">
          <span className="eyebrow">术语词典</span>
          <h2>{t.label}</h2>
          <p>{t.definition}</p>
          <div className="chips">
            {t.aliases.map((a) => (
              <span key={a}>{a}</span>
            ))}
          </div>
          {t.domain && (
            <Link className="text-link" to={"/domains/" + t.domain}>
              {home.data?.domains.find((d) => d.code === t.domain)?.title ||
                "所属领域"}{" "}
              <Icon name="arrow" size={15} />
            </Link>
          )}
          <h3>关联知识</h3>
          <div className="side-links">
            {t.related.map((r) => (
              <Link to={currentLink(r.id)} key={r.id}>
                {search.data?.items.find((i) => i.ref.id === r.id)?.title ||
                  r.id}
                <Icon name="chevron" size={15} />
              </Link>
            ))}
          </div>
        </article>
      )}
    </Load>
  );
}
