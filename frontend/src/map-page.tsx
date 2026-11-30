import { Link, useLocation, useNavigate, useParams, useSearchParams } from "react-router";
import { useRead, refLink } from "./api";
import type { Home, MapResult, ModuleOverview } from "./contracts";
import { Breadcrumb, Feedback, Icon, Load, Status } from "./components/presentation";
import { CardRows, TopicGrid, TOPIC_ICON } from "./explore";
import { MenuReference } from "./menu-reference";
import { CapabilityExplorer, FlowExplorer, ModuleCatalog } from "./map-workspaces";
import type { SetMapContext } from "./map-workspaces";
import { SystemPackExport } from "./system-pack";
import { ModuleHandbook } from "./guided-reading";

const MAP_MODES = [
  ["panorama", "全景地图", "atlas"],
  ["tree", "能力树", "branch"],
  ["flow", "业务流程", "box"],
];

export function MapPage() {
  const { topic = "atlas" } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const release = params.get("release");
  const moduleKey = params.get("module");
  const mode = params.get("view") || (params.has("node") ? "tree" : "panorama");
  const change: SetMapContext = (patch, replace = false) => {
    setParams((previous) => {
      const next = new URLSearchParams(previous);
      for (const [key, value] of Object.entries(patch)) {
        if (value === null) next.delete(key);
        else next.set(key, value);
      }
      return next;
    }, { replace, state: { ...location.state, preserveScroll: !("view" in patch) } });
  };
  const home = useRead<Home>("/home" + (release ? "?release=" + encodeURIComponent(release) : ""));
  const request = new URLSearchParams({ limit: "50" });
  if (release) request.set("release", release);
  if (moduleKey && mode === "panorama" && topic !== "atlas") request.set("module", moduleKey);
  const read = useRead<MapResult>("/maps/" + topic + "?" + request);
  const suffix = release ? "?release=" + encodeURIComponent(release) : "";
  const selected = home.data?.topics.find((item) => item.key === topic);

  return (
    <>
      <Breadcrumb current={selected?.title || "业务地图"} parents={topic === "atlas" ? [] : [{ label: "业务地图", to: "/map" + suffix }]} />
      <Load state={home}>
        {(data) => (
          <div className="map-layout map-workspace-layout">
            <aside className="sidebar-panel topic-directory">
              <h2>专题导航</h2>
              <Link className={topic === "atlas" && mode !== "systems" ? "is-selected" : ""} to={"/map" + suffix}>
                <Icon name="globe" size={16} /> 全部专题
              </Link>
              <Link className={topic === "atlas" && mode === "systems" ? "is-selected" : ""} to={"/map?view=systems" + (release ? "&release=" + encodeURIComponent(release) : "")}>
                <Icon name="box" size={16} /> 业务系统
              </Link>
              <div className="topic-directory-divider" />
              {data.topics.map((item) => (
                <Link key={item.key} className={topic === item.key ? "is-selected" : ""} aria-current={topic === item.key ? "page" : undefined} to={"/map/" + item.key + suffix}>
                  <Icon name={TOPIC_ICON[item.key]} size={16} />{item.title}
                </Link>
              ))}
            </aside>
            <div className="map-workspace-main">
              <header className="workspace-heading">
                <div>
                  <h1>{selected?.title || "业务地图"}</h1>
                  <p>{selected?.definition || "从业务专题和系统找到能力、业务流程与产品设计参考。"}</p>
                </div>
                {data.release && (
                  <details className="workspace-status">
                    <summary>探索发行 {data.release.sequence}</summary>
                    <p>{data.release.selection === "PINNED" ? "当前页面已固定此发行。" : "正在浏览当前探索发行。"}</p>
                    {selected?.gap && <><strong>建设缺口</strong><p>{selected.gap}</p></>}
                    <span>研究知识的证据状态在卡片内查看。</span>
                  </details>
                )}
              </header>
              {topic === "atlas" && mode !== "systems" && <TopicGrid topics={data.topics} suffix={suffix} />}
              {topic !== "atlas" && (
                <div className="map-workspace-tabs" role="group" aria-label="地图视图">
                  {MAP_MODES.map(([key, label, icon]) => (
                    <button key={key} aria-pressed={mode === key} onClick={() => change({ view: key })}>
                      <Icon name={icon} size={17} />{label}
                    </button>
                  ))}
                </div>
              )}
              {(topic !== "atlas" || mode === "systems") && (
                <Load state={read}>
                  {(result) => (
                    <>
                      {(mode === "systems" || mode === "panorama") && (result.module ? (
                        <ModuleArticle module={result.module} release={result.release?.sequence} topic={topic}
                          back={() => location.state?.fromMap ? navigate(-1) : change({ module: null, guide: null })} />
                      ) : <ModuleCatalog data={result} params={params} change={change} topic={topic} selected={params.get("preview")} />)}
                      {mode === "tree" && <CapabilityExplorer key={topic + result.release?.sequence} data={result} params={params} change={change} topic={topic} />}
                      {mode === "flow" && <FlowExplorer key={topic + result.release?.sequence} data={result} params={params} change={change} />}
                    </>
                  )}
                </Load>
              )}
            </div>
          </div>
        )}
      </Load>
    </>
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
  const suggested = [
    { label: "了解系统如何运转", types: ["FLOW", "CAPABILITY"] },
    { label: "查找功能与页面设计", types: ["UX_PATTERN", "FUNCTION"] },
    { label: "核对规则与验收条件", types: ["CHECK", "RULE", "METRIC"] },
  ].flatMap(({ label, types }) => {
    const card = types.map((type) => module.knowledge.find((item) => item.type === type)).find(Boolean);
    return card ? [{ label, card }] : [];
  });
  return (
    <article className="module-overview">
      <button className="button small" onClick={back}>
        返回全景地图
      </button>
      <header className="module-heading">
        <div>
          <span className="eyebrow">业务系统</span>
          <h2>{module.title}</h2>
          {(module.definition || module.description) && <p>{module.definition || module.description}</p>}
        </div>
        {module.depth && <span className="depth-mark">{module.depth} · 限定范围走查</span>}
        {!module.count && module.availability === "PLANNED" && <Status value={module.status} />}
      </header>
      {module.guides?.length ? <ModuleHandbook guides={module.guides} release={release} /> : suggested.length > 0 && (
        <nav className="module-reading-path" aria-label="系统阅读路径">
          {suggested.map(({ label, card }) => (
            <Link key={label} to={refLink(card.ref, release)}>
              <small>{label}</small><strong>{card.title}</strong><Icon name="arrow" size={15} />
              <p>{card.summary}</p>
            </Link>
          ))}
        </nav>
      )}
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
          <MenuReference menus={module.menus} release={release} />
        </section>
      )}
      {module.gaps.length > 0 && (
        <details id="module-gaps" className="article-section module-gap">
          <summary>当前知识缺口 · {module.gaps.length} 项</summary>
          <ul>
            {module.gaps.map((g) => (
              <li key={g}>{g}</li>
            ))}
          </ul>
        </details>
      )}
      {!module.knowledge.length && (
        <Feedback message={module.availability === "NO_READABLE_REFERENCE" ? "当前发行无可读模块引用" : "该模块仍待建设"}>
          <Link to={"/domains/" + module.domain}>查看所属领域</Link>
        </Feedback>
      )}
      {module.dependencies.length > 0 && (
        <section id="module-dependencies" className="article-section">
          <h2>上下游依赖</h2>
          <SystemDependencies module={module} release={release} />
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
