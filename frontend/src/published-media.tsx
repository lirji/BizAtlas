import { AuthoredSections } from "./authored-content";
import type { AuthoredContent } from "./contracts";

type MediaReference = { sequence: number; knowledgeId: string; version: number };
const readingApi = "/api/v2/web/reading";

function exactPath(reference: MediaReference) {
  return `/releases/${reference.sequence}/knowledge/${encodeURIComponent(reference.knowledgeId)}/${reference.version}`;
}

export function PublishedMedia({ reference, purpose, content }: {
  reference: MediaReference; purpose?: string; content?: AuthoredContent | null;
}) {
  if (!content || (!content.blocks?.length && !content.images.length)) return null;
  const query = purpose ? `?${new URLSearchParams({ purpose })}` : "";
  return <AuthoredSections content={content} imageApi={readingApi} imagePath={exactPath(reference) + "/media"}
    imageQuery={query} imageActions />;
}

export function publishedResearchIllustration(reference: MediaReference, assetId: string) {
  return `${readingApi}${exactPath(reference)}/illustrations/${encodeURIComponent(assetId)}`;
}
