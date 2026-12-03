import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Checkbox, Modal, Radio } from "antd";
import { Link, useLocation } from "react-router";
import { ApiProblem, refLink, researchPackRequest, useRead } from "./api";
import type { Edge, ModuleOverview, Ref, Session, Summary } from "./contracts";

const ISSUE: Record<string, string> = {
  OPTIONAL_UNAVAILABLE: "有成员当前不可读，包将仅放入可披露的内容。",
  REQUIRED_UNAVAILABLE: "必要依赖当前无法确定或不可读。",
  UNKNOWN_CONDITION: "必要依赖的适用条件尚未确定。",
  SOURCE_RESTRICTED: "当前选集含有下载许可受限的来源。",
  SELECTION_EMPTY: "当前选集没有可导出的知识。",
  LIMIT_EXCEEDED: "选集超出单次处理上限，请缩小范围。",
};

interface Preview {
  ready: boolean;
  researchPack?: string;
  members: { summary: Summary; includedAsDependency: boolean }[];
  relations: Edge[];
  issues: string[];
  gaps: string[];
  menus: ModuleOverview["menus"];
  attachments?: { ref: Ref; asset: string; caption: string }[];
}

type PackModule = Pick<ModuleOverview, "key" | "title"> & Partial<Pick<ModuleOverview, "counts" | "menus">>;
type PackTransport = "v1" | "v2";
const PACK_UNAVAILABLE = "知识包暂时无法生成，请稍后重试。";

async function requestV2Pack(endpoint: string, selection: Record<string, unknown>) {
  const response = await fetch("/api/v2/web/session", { cache: "no-store" });
  if (!response.ok) throw new ApiProblem(response.status, "PACK_SESSION_UNAVAILABLE", PACK_UNAVAILABLE);
  const { headerName, csrfToken } = await response.json();
  const result = await fetch(endpoint, {
    method: "POST",
    headers: { "Content-Type": "application/json", [headerName]: csrfToken },
    body: JSON.stringify(selection),
    cache: "no-store",
  });
  if (!result.ok) {
    const problem = await result.json().catch(() => ({}));
    throw new ApiProblem(result.status, problem.code || "PACK_REQUEST_FAILED", problem.detail || PACK_UNAVAILABLE);
  }
  return result;
}

export function SystemPackExport({
  module, topic, release, labels, transport = "v1", workspace,
}: {
  module: PackModule;
  topic: string;
  release: number;
  labels: string[][];
  transport?: PackTransport;
  workspace?: string;
}) {
  const location = useLocation();
  const linkState = transport === "v2" ? { fromReading: location.pathname + location.search + location.hash } : undefined;
  const { data: session } = useRead<Session>("/session", transport === "v1");
  const query = new URLSearchParams({ module: module.key, purpose: "RESEARCH" });
  if (workspace) query.set("workspace", workspace);
  const endpoint = transport === "v2"
    ? "/api/v2/web/reading/releases/" + release + "/maps/" + encodeURIComponent(topic) + "/system-pack?" + query
    : "/maps/" + encodeURIComponent(topic) + "/system-pack?" + new URLSearchParams({
      module: module.key, release: String(release), purpose: "RESEARCH", workspace: session?.activeWorkspace || "",
    });
  const available = useQuery({
    queryKey: ["v2-pack-available", endpoint], enabled: transport === "v2", retry: false, gcTime: 0, staleTime: 0,
    queryFn: async ({ signal }) => {
      const response = await fetch(endpoint, { cache: "no-store", signal });
      if ([401, 403, 404].includes(response.status)) return false;
      if (!response.ok) throw new ApiProblem(response.status, "PACK_UNAVAILABLE", PACK_UNAVAILABLE);
      return response.status === 204;
    },
  });
  const choices = [...labels, ["MENU", "运营菜单"]];
  const [selected, select] = useState(choices.map(([code]) => code));
  const [open, setOpen] = useState(false);
  const [preview, setPreview] = useState<Preview>();
  const [feedback, setFeedback] = useState("");
  const [busy, setBusy] = useState(false);
  const [grants, setGrants] = useState<boolean>();
  if (transport === "v2" && available.isError) return <div role="status">
    <p>{PACK_UNAVAILABLE}</p>
    <button type="button" className="button small" onClick={() => available.refetch()}>重试导出检查</button>
  </div>;
  if (transport === "v1" ? !session?.permissions.includes("WORKSPACE_ADMIN") : !available.data) return null;

  async function generate(format: "PREVIEW" | "JSON" | "MARKDOWN") {
    setBusy(true);
    setFeedback("");
    if (format === "PREVIEW") setPreview(undefined);
    try {
      const request = transport === "v2" ? requestV2Pack : researchPackRequest;
      const response = await request(endpoint, { format, sections: selected, grantsOperatingQualification: grants });
      if (format === "PREVIEW") {
        setPreview(await response.json());
        return;
      }
      const url = URL.createObjectURL(await response.blob());
      const download = document.createElement("a");
      download.href = url;
      download.download = module.key + "-r" + release + (format === "JSON" ? ".json" : ".md");
      document.body.append(download);
      download.click();
      download.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      setFeedback("已发起下载");
    } catch (error) {
      setPreview(undefined);
      setFeedback(error instanceof ApiProblem ? error.message : PACK_UNAVAILABLE);
    } finally {
      setBusy(false);
    }
  }

  function change(next: string[]) {
    select(next);
    setPreview(undefined);
    setFeedback("");
  }

  return (
    <>
      <button className="button small" onClick={() => setOpen(true)}>导出系统知识包</button>
      <Modal
        title={module.title + " · 研究知识包"}
        open={open}
        onCancel={() => setOpen(false)}
        footer={null}
        width={760}
      >
        <p className="muted">{workspace && <>工作空间 {workspace} · </>}探索发行 {release} · 研究候选 · 保留每项来源及精确版本</p>
        <fieldset className="pack-options" disabled={busy}>
          <legend>选择知识内容</legend>
          <button type="button" className="button small" onClick={() => change(selected.length === choices.length ? [] : choices.map(([code]) => code))}>
            {selected.length === choices.length ? "取消全选" : "全选"}
          </button>
          <div>
            {choices.map(([code, label]) => (
              <div className="pack-choice" key={code}>
                <Checkbox aria-label={label} checked={selected.includes(code)}
                  onChange={(event) => change(event.target.checked ? [...selected, code] : selected.filter((key) => key !== code))}>{label}</Checkbox>
                {code === "MENU" ? module.menus && <small>{module.menus.length}</small>
                  : module.counts && <small>{module.counts[code] || 0}</small>}
              </div>
            ))}
          </div>
        </fieldset>
        {(module.key === "module.ecommerce.store" || module.key === "module.ecommerce.merchant") && (
          <fieldset className="pack-options" disabled={busy}>
            <legend>本次审核是否授予经营资格</legend>
            <Radio.Group value={grants} onChange={(event) => {
              setGrants(event.target.value);
              setPreview(undefined);
              setFeedback("");
            }} options={[{ value: true, label: "授予经营资格" }, { value: false, label: "仅核对资料" }]} />
          </fieldset>
        )}
        <div className="pack-actions">
          <button className={"button" + (!preview?.ready ? " primary" : "")} disabled={busy || !selected.length} onClick={() => generate("PREVIEW")}>
            {busy ? "处理中" : "预览选集"}
          </button>
          <button className={"button" + (preview?.ready ? " primary" : "")} disabled={busy || !preview?.ready} onClick={() => generate("MARKDOWN")}>下载 Markdown</button>
          <button className="button" disabled={busy || !preview?.ready} onClick={() => generate("JSON")}>下载 JSON</button>
        </div>
        {feedback && <p role="status">{feedback}</p>}
        {preview && (
          <div className="pack-preview">
            {preview.issues.map((issue) => <p key={issue} role="status">{ISSUE[issue] || issue}</p>)}
            {preview.ready && (
              <>
                <h3>选集预览</h3>
                <p>{preview.members.length} 张知识 · {preview.relations.length} 条关系 · {preview.menus.length} 份菜单</p>
                {preview.researchPack && <p className="muted">组合自 {preview.researchPack} 及本模块</p>}
                <details>
                  <summary>在 Codex 中使用</summary>
                  <p>将 Markdown 文件添加到研发任务。请核对能力、功能、菜单和页面，并列出使用的知识版本、缺口及验收场景。</p>
                  <button className="button small" onClick={async () => {
                    const prompt = "用 " + module.key + "-r" + release + ".md 评审" + module.title + "。列出可直接引用的能力、功能、菜单、页面、流程及规则，附精确版本。单独记录组合方案、补充建议、缺口、待核验条件和验收场景。";
                    try {
                      await navigator.clipboard.writeText(prompt);
                      setFeedback("已复制研发提示词");
                    } catch {
                      setFeedback(prompt);
                    }
                  }}>复制研发提示词</button>
                </details>
                <details>
                  <summary>查看知识与补齐的依赖</summary>
                  <ul>
                    {preview.members.map(({ summary, includedAsDependency }) => (
                      <li key={summary.ref.id + "@" + summary.ref.version}>
                        {workspace ? summary.title : <Link to={refLink(summary.ref, release)} state={linkState}>{summary.title}</Link>}{" "}
                        <small>{summary.ref.id}@{summary.ref.version} · {summary.lifecycle === "PUBLISHED" ? "已发布" : "研究候选"}{includedAsDependency ? " · 自动补齐" : ""}</small>
                      </li>
                    ))}
                  </ul>
                </details>
                {!!preview.attachments?.length && <details>
                  <summary>查看可回读附件</summary>
                  <ul>
                    {preview.attachments.map(({ ref, asset, caption }) => (
                      <li key={`${ref.workspace}:${ref.id}@${ref.version}:${asset}`}>
                        <a href={`/api/v2/web/reading/releases/${release}/system-pack/knowledge/${encodeURIComponent(ref.id)}/${ref.version}/images/${encodeURIComponent(asset)}?${new URLSearchParams({ workspace: ref.workspace })}`}>
                          {caption}
                        </a>
                      </li>
                    ))}
                  </ul>
                </details>}
                <details>
                  <summary>查看关系与适用条件</summary>
                  <ul>
                    {preview.relations.map((edge) => (
                      <li key={edge.ref.id + "@" + edge.ref.version}>
                        {edge.sourceTitle} → {edge.targetTitle} · {edge.type}
                        {edge.applicability === "UNKNOWN" ? " · 条件待确认" : ""}
                        <p>{edge.reason}</p>
                        {edge.conditions && (
                          <small>{Object.entries(edge.conditions).map(([key, values]) => key + " " + (values === "ANY" ? "任意" : values.join("、"))).join(" · ")}</small>
                        )}
                      </li>
                    ))}
                  </ul>
                </details>
              </>
            )}
            {preview.gaps.length > 0 && (
              <details>
                <summary>查看知识缺口</summary>
                <ul>{preview.gaps.map((gap) => <li key={gap}>{gap}</li>)}</ul>
              </details>
            )}
          </div>
        )}
      </Modal>
    </>
  );
}
