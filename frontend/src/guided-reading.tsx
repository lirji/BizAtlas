import { useEffect, useState } from "react";
import { Segmented } from "antd";
import { Link, useLocation, useSearchParams } from "react-router";
import type { FlowStepGuide, LearningLink, ModuleGuide } from "./contracts";
import { refLink } from "./api";
import { Icon } from "./components/presentation";

function LearningLinks({ links, release }: { links: LearningLink[]; release?: number }) {
  const location = useLocation();
  const readingPurpose = new URLSearchParams(location.search).get("purpose");
  return <ul className="learning-links">
    {links.map(({ ref, title, purpose }) => {
      const [id, version] = ref.split("@");
      const target = refLink({ id: id!, version: Number(version) }, release);
      const href = readingPurpose ? target + (release ? "&" : "?") + "purpose=" + encodeURIComponent(readingPurpose) : target;
      return <li key={ref}>
        <span>{purpose}</span>
        <Link to={href}
          state={{ ...location.state, fromMap: location.pathname + location.search }}>
          {title}<Icon name="arrow" size={14} />
        </Link>
      </li>;
    })}
  </ul>;
}

export function StepGuide({ guide, release }: { guide: FlowStepGuide; release: number }) {
  return <div className="step-guide">
    <p className="learning-intro">{guide.why}</p>
    <dl className="learning-details">
      <div><dt>参与角色与系统</dt><dd>{guide.responsibility}</dd></div>
      <div><dt>前置条件与输入</dt><dd>{guide.inputs}</dd></div>
      <div><dt>运营及系统操作</dt><dd>{guide.operation}</dd></div>
      <div><dt>业务规则</dt><dd>{guide.rule}</dd></div>
      <div><dt>业务处理结果</dt><dd>{guide.output}</dd></div>
    </dl>
    <div className="learning-recovery"><strong>异常与补偿</strong><p>{guide.recovery}</p></div>
    <div className="learning-example"><strong>模拟案例</strong><p>{guide.example}</p></div>
    <h4>从这里继续查阅</h4>
    <LearningLinks links={guide.links} release={release} />
  </div>;
}

const audienceOptions = [
  { label: "全部章节", value: "all" },
  { label: "学业务", value: "business" },
  { label: "做产品", value: "product" },
  { label: "建系统", value: "engineering" },
];

export function ModuleHandbook({ guides, release }: { guides: ModuleGuide[]; release?: number }) {
  const [params, setParams] = useSearchParams();
  const location = useLocation();
  const guide = guides.find(({ key }) => key === params.get("guide")) ?? guides[0]!;
  return (
    <section className="module-handbook" aria-label="业务手册">
      {guides.length > 1 && <nav className="handbook-choices" aria-label="专题阅读">
        {guides.map(({ key, title }) => (
          <button key={key} type="button" aria-pressed={key === guide.key} onClick={() => {
            const next = new URLSearchParams(params);
            next.set("guide", key);
            setParams(next, { replace: true, state: { ...location.state, preserveScroll: true } });
          }}>{title}</button>
        ))}
      </nav>}
      <GuideChapters key={guide.key} guide={guide} release={release} />
    </section>
  );
}

function GuideChapters({ guide, release }: { guide: ModuleGuide; release?: number }) {
  const [audience, setAudience] = useState("all");
  const chapters = guide.chapters.filter((chapter) => audience === "all" || chapter.audience === audience);
  const [position, setPosition] = useState<string | undefined>(chapters[0]?.key);
  const anchor = (key: string) => `guide-${guide.key}-${key}`;
  useEffect(() => {
    if (!("IntersectionObserver" in window)) return;
    const observer = new IntersectionObserver((entries) => {
      const visible = entries.find((entry) => entry.isIntersecting);
      const key = visible?.target.getAttribute("data-chapter");
      if (key) setPosition(key);
    }, { rootMargin: "-25% 0px -60% 0px" });
    for (const chapter of guide.chapters) {
      const element = document.getElementById(`guide-${guide.key}-${chapter.key}`);
      if (element) observer.observe(element);
    }
    return () => observer.disconnect();
  }, [guide, audience]);
  return <>
    <div className="handbook-header">
      <h3>{guide.title}</h3>
      <Segmented aria-label="手册阅读任务" value={audience} options={audienceOptions.filter(({ value }) =>
        value === "all" || guide.chapters.some((chapter) => chapter.audience === value))}
        onChange={(value) => {
          setAudience(value);
          setPosition(guide.chapters.find((chapter) => value === "all" || chapter.audience === value)?.key);
        }} />
    </div>
    <nav className="handbook-chapters" aria-label="手册章节">
      {chapters.map((chapter) => (
        <a key={chapter.key} href={"#" + anchor(chapter.key)} aria-current={chapter.key === position ? "location" : undefined}
          onClick={() => setPosition(chapter.key)}>{chapter.title}</a>
      ))}
    </nav>
    {chapters.map((chapter) => (
      <section key={chapter.key} id={anchor(chapter.key)} data-chapter={chapter.key} className="handbook-chapter">
        <h4>{chapter.title}</h4>
        {chapter.paragraphs.map((paragraph) => <p key={paragraph}>{paragraph}</p>)}
        {chapter.example && <div className="learning-example"><strong>模拟案例</strong><p>{chapter.example}</p></div>}
        <LearningLinks links={chapter.links} release={release} />
      </section>
    ))}
  </>;
}
