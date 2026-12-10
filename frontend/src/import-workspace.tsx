import { useState } from "react";
import { Alert, Button, Checkbox, Select, Space, Tag } from "antd";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { api, ApiProblem, mutateApi } from "./api";
import { Breadcrumb, Feedback, Load, PageHeader, TableScroll } from "./components/presentation";
import { WorkspaceHeading, useWorkspacePage } from "./v2-workspace-ui";

interface Item {
  itemKey: string; state: "READY" | "INVALID" | "DUPLICATE" | "IMPORTED" | "BLOCKED";
  code?: string; pointer?: string; draftId?: string;
}
interface Receipt { batchId: string; revision: number; state: string; previewEtag: string; items: Item[] }
const labels: Record<string, string> = {
  PREVIEW_READY: "预览待确认", RUNNING: "提交未结束", COMPLETED: "已完成", PARTIAL: "部分完成",
  READY: "可创建草稿", INVALID: "校验失败", DUPLICATE: "已存在", IMPORTED: "已创建草稿", BLOCKED: "需先处理",
  DUPLICATE_INPUT_ITEM: "同一批次重复引用", SCHEMA_INVALID: "交换字段不符合协议",
  VERSION_CONFLICT: "同一知识版本的内容与既有导入不同",
  RELATION_REVIEW_REQUIRED: "关系需要人工映射",
  EXISTING_KNOWLEDGE_REVIEW_REQUIRED: "已有知识请从精确版本起草",
  GOVERNANCE_REVIEW_REQUIRED: "来源、分类、条件或历史版本需要单独审核",
  STRUCTURED_FIELD_REVIEW_REQUIRED: "结构化字段需要先映射到编辑器",
  TAXONOMY_TERM_MISSING: "当前发行未收录所选专题或领域",
  EDITOR_FIELD_INVALID: "字段超出编辑器支持的类型或长度",
  IMPORT_PRODUCTION_SIZE: "请选择不超过 512 KiB 的非空文件。",
  IMPORT_PRODUCTION_UTF8: "请将交换文件另存为不带 BOM 的 UTF-8 文本。",
  IMPORT_PRODUCTION_MARKDOWN_FENCE: "Markdown 必须包含一份 JSON 交换围栏。",
  IMPORT_PRODUCTION_JSON: "JSON 格式无法读取，请检查重复字段和围栏内容。",
  IMPORT_PRODUCTION_ENVELOPE: "请检查批次标识、修订号、词表和必填字段。",
  IMPORT_PRODUCTION_TAXONOMY: "请核对交换文件的词表版本与当前发行。",
  IMPORT_PRODUCTION_SELECTION: "请选择当前预览内可以导入的条目。",
  UNSUPPORTED_SCHEMA: "交换协议版本暂未支持。",
  IMPORT_PRODUCTION_PREVIEW_CONFLICT: "批次内容或选择发生冲突，请重新核对回执。",
};
const itemTone: Partial<Record<Item["state"], string>> = {
  READY: "processing", IMPORTED: "success", INVALID: "error", BLOCKED: "warning",
};
const importsPath = "/manage/imports";
const path = (batch: string, revision: string | number) => `${importsPath}/${encodeURIComponent(batch)}/revisions/${revision}`;
const v2Base = "/api/v2/web";
const gatewayPath = (path: string) => v2Base + "/governance" + path.slice("/manage".length);
const v2Query = (path: string) => ["v2-imports", path];
const v1Query = (path: string) => [path];
const importStatus: Record<number, string> = {
  400: "请检查交换文件或重新读取回执。",
  401: "会话已结束，请重新登录。",
  403: "当前账号没有操作该批次的权限。",
  404: "当前账号下没有找到该批次修订。",
  409: labels.IMPORT_PRODUCTION_PREVIEW_CONFLICT,
  413: labels.IMPORT_PRODUCTION_SIZE,
  415: "请使用 JSON 或 Markdown 交换文件。",
  503: "导入服务暂时不可用，请查询回执后重试原操作。",
};

async function v2Response(path: string, init?: RequestInit) {
  let response: Response;
  try {
    response = await fetch(path, { cache: "no-store", credentials: "same-origin", ...init });
  } catch (error) {
    if (init?.signal?.aborted) throw error;
    throw new ApiProblem(503, "IMPORT_UNAVAILABLE", importStatus[503]);
  }
  if (!response.ok) {
    const problem = await response.json().catch(() => ({}));
    throw new ApiProblem(response.status, problem.code || "IMPORT_FAILED", labels[problem.code] || importStatus[response.status] || importStatus[503]);
  }
  return response;
}

async function v2Receipt(response: Response): Promise<Receipt> {
  return response.json().catch(() => { throw new ApiProblem(503, "IMPORT_UNAVAILABLE", importStatus[503]); });
}

function v1Mutate(path: string, body: object | FormData, headers: Record<string, string>) {
  return mutateApi<Receipt>(path, "POST", body, headers);
}

async function v2Mutate(path: string, body: object | FormData, headers: Record<string, string>) {
  const { csrfToken, headerName } = await (await v2Response(v2Base + "/session")).json() as { csrfToken: string; headerName: string };
  const data = body instanceof FormData ? body : JSON.stringify(body);
  return v2Receipt(await v2Response(gatewayPath(path), {
    method: "POST",
    headers: { ...headers, [headerName]: csrfToken, ...(typeof data === "string" ? { "Content-Type": "application/json" } : {}) },
    body: data,
  }));
}

async function downloadReceipt(lookup: string, receipt: Receipt) {
  const response = await v2Response(gatewayPath(lookup) + "/export");
  if (!response.headers.get("Content-Type")?.includes("application/json")) {
    throw new ApiProblem(503, "IMPORT_UNAVAILABLE", importStatus[503]);
  }
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement("a");
  link.href = url;
  link.download = `${receipt.batchId}-r${receipt.revision}.json`;
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function ImportWorkspace({ v2 = false }: { v2?: boolean } = {}) {
  const [params, setParams] = useSearchParams();
  const [file, setFile] = useState<File>();
  const [command, setCommand] = useState(() => crypto.randomUUID());
  const batchId = params.get("batch") || "";
  const revision = params.get("revision") || "";
  const lookup = path(batchId, revision);
  const query = v2 ? v2Query : v1Query;
  const mutate = v2 ? v2Mutate : v1Mutate;
  const receipt = useQuery<Receipt, ApiProblem>({
    queryKey: query(lookup),
    queryFn: async ({ signal }) => v2 ? v2Receipt(await v2Response(gatewayPath(lookup), { signal })) : api<Receipt>(lookup),
    retry: false, enabled: !!batchId && !!revision, gcTime: v2 ? 0 : undefined,
  });
  const client = useQueryClient();
  const upload = useMutation({
    mutationFn: () => {
      const body = new FormData();
      body.append("file", file!);
      return mutate(importsPath, body, { "Idempotency-Key": command });
    },
    onSuccess: (result) => {
      client.setQueryData(query(path(result.batchId, result.revision)), result);
      setParams({ batch: result.batchId, revision: String(result.revision) });
    },
  });
  const visibleReceipt = batchId && <Load state={receipt}>{(result) =>
    <ImportReceipt key={batchId + "@" + revision} receipt={result} v2={v2} />}</Load>;
  return <div className={v2 ? "workspace-stack v2-workspace" : "workspace-stack"}>
    {v2 && <Breadcrumb current="批量导入" parents={[{ label: "知识管理", to: "/manage" }]} />}
    <PageHeader title="批量导入知识" description="先验证交换文件并预览条目。确认后，每条可受理记录进入工作草稿。"
      actions={<Link className={v2 ? "button" : undefined} to="/manage">返回知识管理</Link>} />
    {v2 && visibleReceipt}
    <section className="workspace-panel">
      {v2 ? <WorkspaceHeading title={batchId ? "上传新文件" : "上传交换文件"} icon="book"
        description="每批最多 50 条、512 KiB。Markdown 使用标准 JSON 交换围栏。" /> : <h2>上传交换文件</h2>}
      <Space wrap className={v2 ? "workspace-import-upload" : undefined}>
        <label>Markdown 或 JSON 文件<input type="file" accept=".json,.md,application/json,text/markdown"
          onChange={(event) => { setFile(event.target.files?.[0]); setCommand(crypto.randomUUID()); }} /></label>
        <Button type="primary" disabled={!file} loading={upload.isPending} onClick={() => upload.mutate()}>生成导入预览</Button>
      </Space>
      {!v2 && <p>每批最多 50 条，512 KiB。Markdown 使用标准 JSON 交换围栏。提交结果可用本页地址重新打开。</p>}
      {upload.error && <Alert showIcon type="error" title={upload.error.message} />}
    </section>
    {!v2 && visibleReceipt}
  </div>;
}

function ImportReceipt({ receipt, v2 }: { receipt: Receipt; v2: boolean }) {
  const [selected, setSelected] = useState(() => receipt.items.filter(({ state }) => state === "READY").map(({ itemKey }) => itemKey));
  const [command] = useState(() => crypto.randomUUID());
  const client = useQueryClient();
  const lookup = path(receipt.batchId, receipt.revision);
  const query = v2 ? v2Query : v1Query;
  const mutate = v2 ? v2Mutate : v1Mutate;
  const commit = useMutation({
    mutationFn: (action: "commit" | "resume") => mutate(lookup + "/" + action,
      action === "commit" ? { selected } : {}, { "If-Match": receipt.previewEtag, "Idempotency-Key": command }),
    onSuccess: (result) => {
      client.setQueryData(query(lookup), result);
      void client.invalidateQueries({ queryKey: v2 ? ["v2-governance", "/governance/drafts"] : ["/manage/drafts"] });
    },
    onError: () => { void client.invalidateQueries({ queryKey: query(lookup) }); },
  });
  const download = useMutation({ mutationFn: () => downloadReceipt(lookup, receipt) });
  const selectable = receipt.state === "PREVIEW_READY";
  const [state, setState] = useState<Item["state"]>();
  const filtered = receipt.items.filter((item) => !state || item.state === state);
  const { visible, pager, resetPage } = useWorkspacePage(filtered);
  const eligible = receipt.items.filter((item) => item.state === "READY").map((item) => item.itemKey);
  const rows = v2 ? visible : receipt.items;
  const exportButton = v2 && <Button loading={download.isPending} onClick={() => download.mutate()}>下载 JSON 回执</Button>;
  return <section className="workspace-panel">
    {v2 ? <WorkspaceHeading icon="list" title="导入回执" actions={exportButton}
      description="通过当前链接重新打开此批次及修订。" /> : <h2>导入回执</h2>}
    <div className="context-band">
      <strong>{receipt.batchId} · 修订 {receipt.revision}</strong><Tag>{labels[receipt.state] || receipt.state}</Tag>
    </div>
    {v2 && receipt.items.length > 0 && <div className="workspace-filterbar workspace-import-filter">
      <Select<Item["state"]> aria-label="导入条目状态" placeholder="全部状态" allowClear value={state}
        options={[...new Set(receipt.items.map((item) => item.state))].map((value) => ({ value, label: labels[value] }))}
        onChange={(value) => { setState(value); resetPage(); }} />
      {selectable && eligible.length > 0 && <Checkbox checked={eligible.every((key) => selected.includes(key))}
        indeterminate={eligible.some((key) => selected.includes(key)) && !eligible.every((key) => selected.includes(key))}
        disabled={commit.isPending} onChange={(event) => setSelected(event.target.checked ? eligible : [])}>
        选择全部可导入条目
      </Checkbox>}
      <span className="workspace-filter-count" role="status">
        {filtered.length} 项{selectable && ` · 已选 ${selected.length} 项`}
      </span>
    </div>}
    {rows.length ? <TableScroll label="交换文件逐项结果">
      <table className="workspace-table"><thead><tr>
        <th scope="col">条目</th><th scope="col" className={v2 ? "workspace-column-meta" : undefined}>状态</th>
        <th scope="col">文件位置与结果</th>
      </tr></thead><tbody>{rows.map((item) => <tr key={item.itemKey}>
        <td>{selectable && item.state === "READY" ? <Checkbox checked={selected.includes(item.itemKey)}
          disabled={v2 && commit.isPending}
          onChange={(event) => setSelected((set) => event.target.checked ? [...set, item.itemKey] : set.filter((key) => key !== item.itemKey))}>
          {item.itemKey}
        </Checkbox> : item.itemKey}</td>
        <td>{v2 ? <Tag color={itemTone[item.state]}>{labels[item.state]}</Tag> : labels[item.state]}</td><td>
          {item.code && <span>{labels[item.code] || item.code} </span>}
          {item.pointer && <code>{item.pointer}</code>}
          {item.draftId && <p><Link to={`/manage/${item.draftId}`}>打开工作草稿</Link></p>}
        </td>
      </tr>)}</tbody></table>
    </TableScroll> : <Feedback message={receipt.items.length ? "没有符合当前条件的条目。" : "当前批次没有可处理条目。"} />}
    {v2 && pager}
    {(selectable || receipt.state === "RUNNING") && <div className={v2 ? "workspace-actions workspace-import-footer" : undefined}>
      {selectable && <Button type="primary" disabled={!selected.length} loading={commit.isPending}
        onClick={() => commit.mutate("commit")}>确认导入 {selected.length} 项</Button>}
      {receipt.state === "RUNNING" && <Button loading={commit.isPending} onClick={() => commit.mutate("resume")}>恢复未完成条目</Button>}
    </div>}
    {receipt.state === "PARTIAL" && <p>修复指出的字段后提高交换文件的批次修订号，再上传预览。已成功的相同条目会标为重复。</p>}
    {commit.error && <Alert showIcon type="error" title={commit.error.message} />}
    {download.error && <Alert showIcon type="error" title={download.error.message} />}
  </section>;
}
