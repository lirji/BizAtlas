import { useQuery } from "@tanstack/react-query";
import type { ReactNode } from "react";
import { Link } from "react-router";
import { ApiProblem } from "./api";
import { Feedback } from "./components/presentation";
import type { AuthoredContent } from "./contracts";
import type { Content, DraftBase, DraftTopic } from "./draft-fields";
import { TEMPLATES } from "./knowledge-reader";
import { ReadResult, useReading } from "./v2-reading-request";

const draftCatalog = "/governance/draft-catalog";
const revisionKeys = ["from", "version", "release"] as const;
const knowledgeId = /^[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+$/;
const positiveDecimal = /^[1-9][0-9]{0,9}$/;
const maxVersion = 0xffff_ffff;
const exploration = "EXPLORATION";
const capability = "CAPABILITY";
const capabilityLevels = new Set(["L1", "L2", "L3"]);

type Reference = { knowledgeId: string; version: number; sequence: number };
export type DraftClassification = { topic: string; domain: string };
export type RevisionSeed = { base: DraftBase; content: Content };
type RevisionSource = {
  reference: Reference;
  title: string;
  summary: string;
  scope: string;
  type: string;
  purpose: string;
  sections: Record<string, string>;
  draftClassification?: DraftClassification | null;
  authoredContent?: AuthoredContent | null;
};

export function useV2DraftCatalog(enabled = true, workspaceQuery = "") {
  return useQuery<DraftTopic[], ApiProblem>({
    queryKey: ["v2-governance", draftCatalog + workspaceQuery],
    enabled,
    retry: false,
    gcTime: 0,
    staleTime: 0,
    queryFn: async ({ signal }) => {
      try {
        const response = await fetch("/api/v2/web" + draftCatalog + workspaceQuery, { signal, cache: "no-store", credentials: "same-origin" });
        if (!response.ok) {
          throw new ApiProblem(response.status, "V2_DRAFT_CATALOG_FAILED", response.status === 403
            ? "当前账号没有在此空间起草知识的权限。" : "无法读取当前草稿分类目录。");
        }
        return await response.json();
      } catch (failure) {
        if (signal.aborted || failure instanceof ApiProblem) throw failure;
        throw new ApiProblem(503, "V2_DRAFT_CATALOG_UNAVAILABLE", "当前草稿分类目录暂不可用，请重试。");
      }
    },
  });
}

function inCatalog(topics: DraftTopic[], classification: DraftClassification) {
  return topics.some(({ key, domains }) => key === classification.topic && domains.some(({ code }) => code === classification.domain));
}

export function RevisionEntry({ reference, type, classification }: {
  reference: Reference; type: string; classification?: DraftClassification | null;
}) {
  const supported = Object.hasOwn(TEMPLATES, type);
  const catalog = useV2DraftCatalog(Boolean(classification && supported));
  if (!catalog.isSuccess || catalog.isFetching || !classification) return null;
  if (!inCatalog(catalog.data, classification)) {
    return <span className="quiet-label">原专题或领域当前不可用于起草</span>;
  }
  const params = new URLSearchParams({ from: reference.knowledgeId, version: String(reference.version), release: String(reference.sequence) });
  return <Link className="button" to={`/manage/new?${params}`}>起草修订</Link>;
}

export function hasDraftRevision(params: URLSearchParams) {
  return revisionKeys.some((key) => params.has(key));
}

function revisionNumber(raw: string) {
  const value = Number(raw);
  return positiveDecimal.test(raw) && value <= maxVersion ? value : null;
}

function revisionBase(params: URLSearchParams): DraftBase | null {
  if (revisionKeys.some((key) => params.getAll(key).length !== 1)) return null;
  const id = params.get("from") ?? "";
  const version = revisionNumber(params.get("version") ?? "");
  const release = revisionNumber(params.get("release") ?? "");
  return id && id.length <= 191 && knowledgeId.test(id) && version && release ? { id, version, release } : null;
}

export function originalRevisionLink({ id, version, release }: DraftBase) {
  const query = new URLSearchParams({ release: String(release), representation: "RAW" });
  return `/knowledge/${encodeURIComponent(id)}/${version}?${query}`;
}

export function ReadRevisionSeed({ params, topics, children }: {
  params: URLSearchParams; topics: DraftTopic[]; children: (seed: RevisionSeed) => ReactNode;
}) {
  const base = revisionBase(params);
  if (!base) {
    return <Feedback error message="请用包含精确知识版本和发行号的链接起草修订。">
      <Link to="/manage">返回知识管理</Link>
    </Feedback>;
  }
  return <PinnedRevisionSeed base={base} topics={topics}>{children}</PinnedRevisionSeed>;
}

function PinnedRevisionSeed({ base, topics, children }: {
  base: DraftBase; topics: DraftTopic[]; children: (seed: RevisionSeed) => ReactNode;
}) {
  const query = new URLSearchParams({ purpose: exploration, representation: "RAW" });
  // 失焦或重连不替换正在编辑的初始内容。每次保存仍由生产服务复核权限与基准。
  const source = useReading<RevisionSource>(`/releases/${base.release}/knowledge/${encodeURIComponent(base.id)}/${base.version}?${query}`,
    true, { refetchOnWindowFocus: false, refetchOnReconnect: false });
  return <ReadResult state={source}>{(entry) => {
    const { reference, type, draftClassification: classification } = entry;
    if (entry.purpose !== exploration || reference.sequence !== base.release || reference.knowledgeId !== base.id
        || reference.version !== base.version || !classification || !inCatalog(topics, classification)) {
      return <Feedback error message="此知识版本或原分类当前不可用于起草修订。">
        <Link to={originalRevisionLink(base)}>查看起草基准</Link>
      </Feedback>;
    }
    const template = Object.hasOwn(TEMPLATES, type) ? TEMPLATES[type] : undefined;
    const rawLevel = entry.sections.level;
    if (!template || (type === capability && rawLevel && !capabilityLevels.has(rawLevel))) {
      return <Feedback error message="当前编辑器不支持此知识类型或能力层级。" />;
    }
    const fields = Object.fromEntries(Object.entries(entry.sections).filter(([key]) =>
      Object.hasOwn(template.fields, key) || (type === capability && key === "level")));
    return children({ base, content: {
      ...classification,
      title: entry.title, summary: entry.summary ?? "", scope: entry.scope ?? "", type, fields,
      blocks: entry.authoredContent?.blocks,
    } });
  }}</ReadResult>;
}
