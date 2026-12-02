import { Link, useLocation, useNavigate, useParams, useSearchParams } from "react-router";
import { useRead } from "./api";
import type { Home, MapResult } from "./contracts";
import { Breadcrumb, Feedback, Icon, Load } from "./components/presentation";
import { TopicGrid, TOPIC_ICON } from "./explore";
import { CapabilityExplorer, FlowExplorer, ModuleCatalog } from "./map-workspaces";
import type { SetMapContext } from "./map-workspaces";
import { ModuleWorkspace } from "./module-workspace";

const MAP_MODES = [
  ["panorama", "全景地图", "atlas"],
  ["tree", "能力树", "branch"],
  ["flow", "业务流程", "box"],
];

function IndustrySolutions({ result }: { result: MapResult }) {
  const location = useLocation();
  const solutions = result.moduleGroups.flatMap(({ title, modules }) =>
    modules.filter((module) => module.solution).map((module) => ({ topic: title, module })));

  if (!solutions.length) return <Feedback message="此发行暂无可浏览的行业解决方案" />;

  return <div className="catalog-tiles" aria-label="行业解决方案列表">
    {solutions.map(({ topic, module }) => {
      const params = new URLSearchParams({ module: module.key, release: String(result.release?.sequence ?? result.version) });
      const topicKey = module.key.split(".")[1];
      return <Link className="catalog-tile" key={module.key}
        state={{ fromMap: location.pathname + location.search }} to={"/map/" + topicKey + "?" + params}>
        <span className="module-facts">{topic} · {module.depth} 走查</span>
        <span className="catalog-tile-title"><strong>{module.title}</strong><Icon name="chevron" size={15} /></span>
        {module.description && <p className="module-facts">{module.description}</p>}
      </Link>;
    })}
  </div>;
}

export function MapPage() {
  const { topic = "atlas" } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const release = params.get("release");
  const moduleKey = params.get("module");
  const mode = params.get("view") || (params.has("node") ? "tree" : "panorama");
  const showSolutions = topic === "atlas" && mode === "solutions";
  const showModule = !!moduleKey && mode === "panorama" && topic !== "atlas";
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
  if (showModule) request.set("module", moduleKey!);
  const read = useRead<MapResult>("/maps/" + topic + "?" + request);
  const suffix = release ? "?release=" + encodeURIComponent(release) : "";
  const selected = home.data?.topics.find((item) => item.key === topic);
  const moduleTitle = showModule ? read.data?.module?.title : undefined;
  const parents = topic === "atlas" ? [] : [
    { label: "业务地图", to: "/map" + suffix },
    ...(moduleTitle && selected ? [{ label: selected.title, to: "/map/" + topic + suffix }] : []),
  ];

  return (
    <>
      <Breadcrumb current={moduleTitle || selected?.title || (showSolutions ? "行业解决方案" : "业务地图")}
        parents={showSolutions ? [{ label: "业务地图", to: "/map" + suffix }] : parents} />
      <Load state={home}>
        {(data) => (
          <div className={`map-layout map-workspace-layout${showModule ? " map-system-layout" : ""}`}>
            <aside className="sidebar-panel topic-directory">
              <h2>专题导航</h2>
              <Link className={topic === "atlas" && !showSolutions && mode !== "systems" ? "is-selected" : ""} to={"/map" + suffix}>
                <Icon name="globe" size={16} /> 全部专题
              </Link>
              <Link className={topic === "atlas" && mode === "systems" ? "is-selected" : ""} to={"/map?view=systems" + (release ? "&release=" + encodeURIComponent(release) : "")}>
                <Icon name="box" size={16} /> 业务系统
              </Link>
              <Link className={showSolutions ? "is-selected" : ""} aria-current={showSolutions ? "page" : undefined}
                to={"/map?view=solutions" + (release ? "&release=" + encodeURIComponent(release) : "")}>
                <Icon name="book" size={16} /> 行业解决方案
              </Link>
              <div className="topic-directory-divider" />
              {data.topics.map((item) => (
                <Link key={item.key} className={topic === item.key ? "is-selected" : ""} aria-current={topic === item.key ? "page" : undefined} to={"/map/" + item.key + suffix}>
                  <Icon name={TOPIC_ICON[item.key]} size={16} />{item.title}
                </Link>
              ))}
            </aside>
            <div className="map-workspace-main">
              {!showModule && <header className="workspace-heading">
                <div>
                  <h1>{showSolutions ? "行业解决方案" : selected?.title || "业务地图"}</h1>
                  <p>{showSolutions ? "按行业查阅核心业务链路、岗位设计、系统依赖与研究包。" :
                    selected?.definition || "从业务专题和系统找到能力、业务流程与产品设计参考。"}</p>
                </div>
                {data.release && (
                  <details className="workspace-status">
                    <summary>探索发行 {data.release.sequence}</summary>
                    <p>{data.release.selection === "PINNED" ? "当前页面已固定此发行。" : "正在浏览当前探索发行。"}</p>
                    {selected?.gap && <><strong>建设缺口</strong><p>{selected.gap}</p></>}
                    <span>研究知识的证据状态在卡片内查看。</span>
                  </details>
                )}
              </header>}
              {topic === "atlas" && !showSolutions && mode !== "systems" && <TopicGrid topics={data.topics} suffix={suffix} />}
              {showSolutions && <Load state={read}>{(result) => <IndustrySolutions result={result} />}</Load>}
              {topic !== "atlas" && !showModule && (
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
                        <ModuleWorkspace key={result.module.key + "@" + result.release?.sequence}
                          module={result.module} release={result.release?.sequence} topic={topic} nodes={result.nodes}
                          domain={data.domains.find((item) => item.code === result.module?.domain)}
                          selection={{ area: params.get("systemTab"), section: params.get("systemSection"),
                            asset: params.get("systemAsset"), hash: location.hash, guideOpen: params.has("guide") }}
                          move={(area, section, asset) => change({ systemTab: area === "overview" ? null : area,
                            systemSection: section ?? null, systemAsset: asset ?? null })}
                          back={() => location.state?.fromMap ? navigate(location.state.fromMap)
                            : change({ module: null, guide: null, systemTab: null, systemSection: null, systemAsset: null })} />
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
