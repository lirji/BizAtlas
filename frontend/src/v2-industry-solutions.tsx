import { Link } from "react-router";
import { Feedback, Icon, PageHeader } from "./components/presentation";
import { ReadResult, useReading } from "./v2-reading-request";

type Solution = { topic: string; topicTitle: string; key: string; title: string; depth: string; description: string | null };
export type IndustryDirectory = { sequence: number; items: Solution[] };

export function industrySolutionsHref(sequence: number) {
  const params = new URLSearchParams({ view: "solutions", release: String(sequence) });
  return "/map/atlas?" + params;
}

export function industryDirectoryPath(release: string | null) {
  const query = release === null ? "" : "?" + new URLSearchParams({ release });
  return "/maps/industry-solutions" + query;
}

export function IndustrySolutions({ release }: { release: string | null }) {
  const state = useReading<IndustryDirectory>(industryDirectoryPath(release));
  return <ReadResult state={state}>{({ sequence, items }) => <>
    <PageHeader title="行业解决方案" description="按行业查阅核心业务链路、岗位设计、系统依赖与研究包。"
      eyebrow={<Link to={`/map/atlas?release=${sequence}`}>业务地图</Link>}
      actions={<span className="quiet-label">探索发行 {sequence}</span>} />
    {items.length === 0 ? <Feedback message="此发行暂无可浏览的行业解决方案" /> :
      <div className="catalog-tiles" aria-label="行业解决方案列表">
        {items.map((solution) => {
          const params = new URLSearchParams({ module: solution.key, release: String(sequence), origin: "solutions" });
          const planning = new URLSearchParams({ workspace: "reference", release: String(sequence), topic: solution.topic, module: solution.key });
          return <article key={solution.key} className="catalog-tile">
            <span className="module-facts">{solution.topicTitle} · {solution.depth} 走查</span>
            <Link className="catalog-tile-title" to={`/map/${encodeURIComponent(solution.topic)}?${params}`}>
              <strong>{solution.title}</strong><Icon name="chevron" size={15} />
            </Link>
            {solution.description && <p className="module-facts">{solution.description}</p>}
            {import.meta.env.VITE_BIZATLAS_V2_PLANNING === "true" && <Link to={"/plan?" + planning}>用于系统规划</Link>}
          </article>;
        })}
      </div>}
  </>}</ReadResult>;
}
