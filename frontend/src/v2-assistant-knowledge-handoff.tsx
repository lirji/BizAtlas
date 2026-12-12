import { Button } from "antd";
import { useNavigate } from "react-router";

interface KnowledgeReference {
  knowledgeId: string;
  version: number;
}

export interface AssistantDraft {
  sequence: number;
  question: string;
  reference?: KnowledgeReference;
}

const enabled = import.meta.env.VITE_BIZATLAS_V2_ASSISTANT_HISTORY === "true";
let pendingDraft: { key: string; draft: AssistantDraft } | undefined;

export function AssistantDraftAction({ draft, label = "问 AI", accessibleLabel, onResult = false }: {
  draft: AssistantDraft;
  label?: string;
  accessibleLabel?: string;
  onResult?: boolean;
}) {
  const navigate = useNavigate();
  if (!enabled) return null;
  return <Button type={onResult ? "link" : "default"} aria-label={accessibleLabel}
    className={onResult ? "v2-search-ask" : undefined} onClick={() => {
      const key = crypto.randomUUID();
      // 只把一次性交接标识写到历史记录，问题和引用留在当前页面会话的内存。
      pendingDraft = { key, draft };
      navigate("/assistant", { state: { assistantDraftKey: key } });
    }}>{label}</Button>;
}

export function readAssistantDraft(key: unknown) {
  return pendingDraft && pendingDraft.key === key ? pendingDraft.draft : undefined;
}

export function forgetAssistantDraft(key: unknown) {
  if (pendingDraft?.key === key) pendingDraft = undefined;
}
