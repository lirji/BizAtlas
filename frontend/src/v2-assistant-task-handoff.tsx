import { Link } from "react-router";

interface SavedAnswer {
  status: string;
  evidence?: unknown[];
  knowledge?: unknown[];
  findings?: { kind?: string; text: string }[];
}

const governance = import.meta.env.VITE_BIZATLAS_V2_GOVERNANCE === "true";

/** 只交接已保存回合的指针。任务入口会按作者身份重新校验来源。 */
export function V2AssistantTaskHandoff({ session, turn, answer }: { session: string; turn: string; answer?: SavedAnswer | null }) {
  if (!governance || !answer) return null;
  const insufficient = answer.status === "INSUFFICIENT_EVIDENCE" && Array.isArray(answer.evidence) && answer.evidence.length === 0;
  const legacy = Array.isArray(answer.knowledge) && !Array.isArray(answer.evidence);
  const noMatch = legacy && answer.status === "NO_MATCH" && answer.knowledge?.length === 0;
  const stored = legacy && Array.isArray(answer.findings) ? answer.findings : [];
  const indexes = insufficient || noMatch ? [0] :
    stored.flatMap((finding, index) => finding?.kind === "GAP" && typeof finding.text === "string" && finding.text.trim() ? [index] : []);
  if (!indexes.length) return null;
  return <ul className="v2-reading-list">{indexes.map((index) => <li key={index}>
    <Link to={"/manage/tasks?" + new URLSearchParams({ session, turn, finding: String(index) })}>
      {insufficient || noMatch ? "为待查证问题创建任务" : indexes.length > 1 ? `为缺口 ${index + 1} 创建任务` : "为知识缺口创建任务"}
    </Link>
  </li>)}</ul>;
}
