import { useState } from "react";
import { Alert, Button, Checkbox, Space, Tag } from "antd";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { mutateApi, useRead } from "./api";
import { Feedback, Load, PageHeader, TableScroll } from "./components/presentation";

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
};
const importsPath = "/manage/imports";
const path = (batch: string, revision: string | number) => `${importsPath}/${encodeURIComponent(batch)}/revisions/${revision}`;

export function ImportWorkspace() {
  const [params, setParams] = useSearchParams();
  const [file, setFile] = useState<File>();
  const [command, setCommand] = useState(() => crypto.randomUUID());
  const batchId = params.get("batch") || "";
  const revision = params.get("revision") || "";
  const receipt = useRead<Receipt>(path(batchId, revision), !!batchId && !!revision);
  const client = useQueryClient();
  const upload = useMutation({
    mutationFn: () => {
      const body = new FormData();
      body.append("file", file!);
      return mutateApi<Receipt>(importsPath, "POST", body, { "Idempotency-Key": command });
    },
    onSuccess: (result) => {
      client.setQueryData([path(result.batchId, result.revision)], result);
      setParams({ batch: result.batchId, revision: String(result.revision) });
    },
  });
  return <div className="workspace-stack">
    <PageHeader title="批量导入知识" description="先验证交换文件并预览条目。确认后，每条可受理记录进入工作草稿。"
      actions={<Link to="/manage">返回知识管理</Link>} />
    <section className="workspace-panel">
      <h2>上传交换文件</h2>
      <Space wrap>
        <label>Markdown 或 JSON 文件<input type="file" accept=".json,.md,application/json,text/markdown"
          onChange={(event) => { setFile(event.target.files?.[0]); setCommand(crypto.randomUUID()); }} /></label>
        <Button type="primary" disabled={!file} loading={upload.isPending} onClick={() => upload.mutate()}>生成导入预览</Button>
      </Space>
      <p>每批最多 50 条，512 KiB。Markdown 使用标准 JSON 交换围栏。提交结果可用本页地址重新打开。</p>
      {upload.error && <Alert showIcon type="error" title={upload.error.message} />}
    </section>
    {batchId && <Load state={receipt}>{(result) => <ImportReceipt key={batchId + "@" + revision} receipt={result} />}</Load>}
  </div>;
}

function ImportReceipt({ receipt }: { receipt: Receipt }) {
  const [selected, setSelected] = useState(() => receipt.items.filter(({ state }) => state === "READY").map(({ itemKey }) => itemKey));
  const [command] = useState(() => crypto.randomUUID());
  const client = useQueryClient();
  const lookup = path(receipt.batchId, receipt.revision);
  const commit = useMutation({
    mutationFn: (action: "commit" | "resume") => mutateApi<Receipt>(lookup + "/" + action, "POST",
      action === "commit" ? { selected } : {}, { "If-Match": receipt.previewEtag, "Idempotency-Key": command }),
    onSuccess: (result) => {
      client.setQueryData([lookup], result);
      void client.invalidateQueries({ queryKey: ["/manage/drafts"] });
    },
    onError: () => { void client.invalidateQueries({ queryKey: [lookup] }); },
  });
  const selectable = receipt.state === "PREVIEW_READY";
  return <section className="workspace-panel">
    <h2>导入回执</h2>
    <div className="context-band">
      <strong>{receipt.batchId} · 修订 {receipt.revision}</strong><Tag>{labels[receipt.state] || receipt.state}</Tag>
    </div>
    {receipt.items.length ? <TableScroll label="交换文件逐项结果">
      <table className="workspace-table"><thead><tr>
        <th scope="col">条目</th><th scope="col">状态</th><th scope="col">文件位置与结果</th>
      </tr></thead><tbody>{receipt.items.map((item) => <tr key={item.itemKey}>
        <td>{selectable && item.state === "READY" ? <Checkbox checked={selected.includes(item.itemKey)}
          onChange={(event) => setSelected((set) => event.target.checked ? [...set, item.itemKey] : set.filter((key) => key !== item.itemKey))}>
          {item.itemKey}
        </Checkbox> : item.itemKey}</td>
        <td>{labels[item.state]}</td><td>
          {item.code && <span>{labels[item.code] || item.code} </span>}
          {item.pointer && <code>{item.pointer}</code>}
          {item.draftId && <p><Link to={`/manage/${item.draftId}`}>打开工作草稿</Link></p>}
        </td>
      </tr>)}</tbody></table>
    </TableScroll> : <Feedback message="当前批次没有可处理条目。" />}
    {selectable && <Button type="primary" disabled={!selected.length} loading={commit.isPending}
      onClick={() => commit.mutate("commit")}>确认导入 {selected.length} 项</Button>}
    {receipt.state === "RUNNING" && <Button loading={commit.isPending}
      onClick={() => commit.mutate("resume")}>恢复未完成条目</Button>}
    {receipt.state === "PARTIAL" && <p>修复指出的字段后提高交换文件的批次修订号，再上传预览。已成功的相同条目会标为重复。</p>}
    {commit.error && <Alert showIcon type="error" title={commit.error.message} />}
  </section>;
}
