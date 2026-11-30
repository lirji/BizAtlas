import { useState } from "react";
import { Link, useParams, useSearchParams } from "react-router";
import { Input, Select } from "antd";
import { currentLink, refLink, useRead } from "./api";
import type {
  DomainDetail,
  Home,
  MapResult,
  Page,
  Search,
  Summary,
  Term,
  Topic,
} from "./contracts";
import { Breadcrumb, Feedback, Icon, Load, SearchBox, Status } from "./main";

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
  CHECK: "验证场景",
  TECHNIQUE: "技术方案",
  CASE: "业务案例",
};
export const TOPIC_ICON: Record<string, string> = {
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

export function TopicGrid({ topics }: { topics: Topic[] }) {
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

const STARTING_POINTS = [
  { name: "查业务系统", icon: "box", to: "/map?view=systems", detail: "系统职责、功能清单及上下游" },
  { name: "看业务链路", icon: "branch", to: "/map/ecommerce?view=flow", detail: "交易正向、逆向及系统协作" },
  { name: "找产品设计", icon: "layout", to: "/design", detail: "功能、菜单与页面结构" },
];

function HomeEntrances() {
  return (
    <nav className="home-entrances" aria-label="按任务探索">
      {STARTING_POINTS.map((entry) => (
        <Link to={entry.to} key={entry.name}>
          <span className="entry-icon"><Icon name={entry.icon} size={19} /></span>
          <span><strong>{entry.name}</strong><small>{entry.detail}</small></span>
          <Icon name="arrow" size={15} />
        </Link>
      ))}
    </nav>
  );
}

export function HomePage() {
  const state = useRead<Home>("/home");
  const map = useRead<MapResult>("/maps/ecommerce?limit=50");
  return (
    <>
      <section className="hero home-hero">
        <div className="hero-copy">
          <span className="eyebrow">
            <span className="signal" /> 业务知识百科
          </span>
          <h1>从业务理解到系统设计</h1>
          <p>查业务能力、流程与产品设计，找到可复用的知识和精确引用。</p>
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
        <HomeEntrances />
      </section>
      <Load state={state}>
        {(data) => (
          <>
            <section className="home-section">
              <SectionHead
                title="业务专题"
                caption={data.release ? "探索发行 " + data.release.sequence + " · " + data.topics.length + " 个专题" : undefined}
                link="/map"
                label="浏览地图"
              />
              <TopicGrid topics={data.topics} />
            </section>
            <section className="home-section">
              <SectionHead
                title="电商业务地图"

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

export function DesignTile({ item, release }: { item: Summary; release?: number }) {
  return (
    <Link className="design-tile" to={release ? refLink(item.ref, release) : currentLink(item.ref.id)}>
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

export function Library() {
  const [params, setParams] = useSearchParams();
  const q = params.get("q") || "";
  const release = params.get("release");
  const state = useRead<Home>("/home" + (release ? "?release=" + encodeURIComponent(release) : ""));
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
      <div className="library-filters">
        <Input allowClear aria-label="搜索百科领域" placeholder="搜索领域名称、定义或标识" prefix={<Icon name="search" size={16} />}
          value={q} onChange={(event) => setParams((previous) => {
            const next = new URLSearchParams(previous);
            const value = event.target.value;
            if (value) next.set("q", value);
            else next.delete("q");
            return next;
          }, { replace: true, state: { preserveScroll: true } })} />
      </div>
      <Load state={state}>
        {(data) => {
          const domains = data.domains.filter((domain) => [domain.title, domain.definition, domain.code].some((value) => value.toLowerCase().includes(q.trim().toLowerCase())));
          if (!domains.length) return <Feedback message="没有匹配的业务领域" />;
          return <div className="directory library-directory">
            {domains.map((domain) => (
              <Link to={"/domains/" + domain.code + (release ? "?release=" + encodeURIComponent(release) : "")} key={domain.code}>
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
          </div>;
        }}
      </Load>
    </>
  );
}

export function DomainPage() {
  const { code } = useParams();
  const [params, setParams] = useSearchParams();
  const release = params.get("release");
  const state = useRead<DomainDetail>(
    "/domains/" + encodeURIComponent(code ?? "") + (release ? "?release=" + encodeURIComponent(release) : ""),
  );
  const filter = params.get("type") || "";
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
                  onChange={(value) => setParams((previous) => {
                    const next = new URLSearchParams(previous);
                    if (value) next.set("type", value);
                    else next.delete("type");
                    return next;
                  })}
                  options={[...new Set(knowledge.items.map((x) => x.type))].map(
                    (type) => ({ value: type, label: TYPE[type] || type }),
                  )}
                  style={{ minWidth: 136 }}
                />
              </div>
              <CardRows
                release={release ? Number(release) : undefined}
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
  const [history, setHistory] = useState<{ query: string; cursors: string[] }>({ query, cursors: [] });
  const previous = history.query === query ? history.cursors : [];
  const setPrevious = (cursors: string[]) => setHistory({ query, cursors });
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
      <SearchBox initial={query} context={params} />
      <Load state={read}>
        {(data) => (
          <div className="search-layout">
            <aside className="sidebar-panel facets">
              <div className="search-filter-heading"><h2>筛选</h2>
                {Object.keys(DIMENSIONS).some((dim) => params.has(dim)) && <button className="text-button" onClick={() => {
                  const next = new URLSearchParams(params);
                  Object.keys(DIMENSIONS).forEach((dim) => next.delete(dim));
                  next.delete("cursor");
                  setPrevious([]);
                  set(next);
                }}>清除筛选</button>}
              </div>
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
              {params.has("release") && <p className="muted search-release">已固定探索发行 {params.get("release")}</p>}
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
                <CardRows items={data.items} tone="candidate" release={Number(params.get("release")) || undefined} />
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
