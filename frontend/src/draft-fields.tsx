import { useState } from "react";
import { Alert, Button, Form, Input, Select, Space } from "antd";
import { useMutation } from "@tanstack/react-query";
import type { AuthoredBlock, AuthoredImage } from "./contracts";
import { TYPE } from "./explore";
import { AuthoredSections, BLOCK_LABEL, RichText } from "./authored-content";
import { TEMPLATES } from "./knowledge-reader";
import "./styles/workspaces.css";

export interface DraftBase { id: string; version: number; release: number }
export interface Content {
  title: string; summary: string; scope: string; type: string; topic: string; domain: string;
  fields: Record<string, string>;
  blocks?: AuthoredBlock[];
}
export type DraftImage = AuthoredImage;
export type ReviewStatus = "SUBMITTED" | "APPROVED" | "REJECTED" | "RELEASED" | "WITHDRAWN";
export const REVIEW_STATUS: Record<ReviewStatus, string> = {
  SUBMITTED: "待审核", APPROVED: "已通过，待发行", REJECTED: "已退回", RELEASED: "已探索发行", WITHDRAWN: "已撤回",
};

export interface DraftTopic {
  key: string;
  title: string;
  domains: { code: string; title: string }[];
}

const CAPABILITY_TYPE: keyof typeof TYPE = "CAPABILITY";
const TABLE_BLOCK: AuthoredBlock["kind"] = "TABLE";
const typeOptions = Object.entries(TYPE).map(([value, label]) => ({ value, label }));

export function DraftFields({ content, change, topics, fixedType, disabled }: {
  content: Content;
  change: (update: Partial<Content>) => void;
  topics: DraftTopic[];
  fixedType: boolean;
  disabled: boolean;
}) {
  const fields = TEMPLATES[content.type]?.fields || {};
  const domainOptions = topics.find((topic) => topic.key === content.topic)?.domains
    .map((domain) => ({ value: domain.code, label: domain.title })) || [];
  return <fieldset className="workspace-fieldset" disabled={disabled}>
    <label>知识名称<Input value={content.title} maxLength={240} required onChange={(e) => change({ title: e.target.value })} /></label>
    <div className="workspace-columns">
      <div><label htmlFor="draft-type">知识类型</label>
        <Select id="draft-type" value={content.type} options={typeOptions} disabled={fixedType}
          onChange={(type) => change({ type, fields: {} })} /></div>
      <div><label htmlFor="draft-topic">业务专题</label>
        <Select id="draft-topic" showSearch={{ optionFilterProp: "label" }} value={content.topic || undefined} placeholder="选择专题"
          options={topics.map(({ key, title }) => ({ value: key, label: title }))}
          onChange={(topic) => change({ topic, domain: "" })} /></div>
      <div><label htmlFor="draft-domain">所属领域</label>
        <Select id="draft-domain" showSearch={{ optionFilterProp: "label" }} value={content.domain || undefined} placeholder="选择领域" options={domainOptions}
          disabled={!content.topic} onChange={(domain) => change({ domain })} /></div>
    </div>
    <label>摘要<Input.TextArea aria-label="摘要" value={content.summary} rows={2} maxLength={2000} onChange={(e) => change({ summary: e.target.value })} /></label>
    <label>适用范围<Input.TextArea aria-label="适用范围" value={content.scope} rows={2} maxLength={2000} onChange={(e) => change({ scope: e.target.value })} /></label>
    {content.type === CAPABILITY_TYPE && <div><label htmlFor="draft-level">能力层级</label>
      <Select id="draft-level" value={content.fields.level} placeholder="请选择" options={["L1", "L2", "L3"].map((value) => ({ value }))}
        onChange={(level) => change({ fields: { ...content.fields, level } })} /></div>}
    {Object.entries(fields).map(([key, label]) => <label key={key}>{label}
      <Input.TextArea aria-label={label} value={content.fields[key] || ""} rows={3} maxLength={8000}
        onChange={(e) => change({ fields: { ...content.fields, [key]: e.target.value } })} />
    </label>)}
    <BlockEditor blocks={content.blocks || []} onChange={(blocks) => change({ blocks })} />
  </fieldset>;

}

export function DraftPreview({ content, images, imagePath, imageApi, imageQuery }: {
  content: Content; images: DraftImage[]; imagePath: string; imageApi?: string; imageQuery?: string;
}) {
  return <article className="article-section">
    <h2>{content.title || "未填写名称"}</h2>
    <p className="lead">{content.summary}</p>
    {content.scope && <p>{content.scope}</p>}
    <h3>{TEMPLATES[content.type]?.title}</h3>
    {Object.entries(TEMPLATES[content.type]?.fields || {}).filter(([key]) => !!content.fields[key]).map(([key, label]) =>
      <section key={key}><h4>{label}</h4><RichText text={content.fields[key]} /></section>)}
    <AuthoredSections imagePath={imagePath} imageApi={imageApi} imageQuery={imageQuery} content={{ blocks: content.blocks, images }} />
  </article>;
}

function BlockEditor({ blocks, onChange }: { blocks: AuthoredBlock[]; onChange: (blocks: AuthoredBlock[]) => void }) {
  const [kind, setKind] = useState<AuthoredBlock["kind"]>(TABLE_BLOCK);
  function update(index: number, block: AuthoredBlock) {
    onChange(blocks.map((current, i) => i === index ? block : current));
  }
  function resize(index: number, block: AuthoredBlock, size: number) {
    update(index, { ...block,
      columns: Array.from({ length: size }, (_, i) => block.columns[i] || ""),
      rows: block.rows.map((row) => Array.from({ length: size }, (_, i) => row[i] || "")),
    });
  }
  return <section className="workspace-fieldset" aria-label="扩展内容区块">
    <h3>扩展内容</h3>
    <p>文本支持段落、**加粗**和行内代码。表格、流程、案例和原型说明在阅读预览中显示。</p>
    <Space wrap>
      <Select aria-label="区块类型" value={kind} onChange={setKind}
        options={Object.entries(BLOCK_LABEL).map(([value, label]) => ({ value, label }))} />
      <Button disabled={blocks.length >= 12} onClick={() => onChange([...blocks, {
        kind, title: "", columns: kind === TABLE_BLOCK ? ["", ""] : ["内容"], rows: [kind === TABLE_BLOCK ? ["", ""] : [""]],
      }])}>添加区块</Button>
    </Space>
    {blocks.map((block, index) => <fieldset className="authored-block-editor" key={index}>
      <legend>{BLOCK_LABEL[block.kind]}</legend>
      <label>区块标题<Input aria-label={`区块 ${index + 1} 标题`} value={block.title} maxLength={120}
        onChange={(event) => update(index, { ...block, title: event.target.value })} /></label>
      {block.kind === TABLE_BLOCK && <>
        <Space wrap>
          <Button disabled={block.columns.length >= 6} onClick={() => resize(index, block, block.columns.length + 1)}>增加列</Button>
          <Button disabled={block.columns.length <= 1} onClick={() => resize(index, block, block.columns.length - 1)}>移除最后一列</Button>
        </Space>
        <div className="authored-row">{block.columns.map((value, column) =>
          <Input key={column} aria-label={`第 ${column + 1} 列标题`} value={value} maxLength={80}
            onChange={(event) => update(index, { ...block, columns: block.columns.map((cell, j) => j === column ? event.target.value : cell) })} />)}</div>
      </>}
      {block.rows.map((row, line) => <div className="authored-row" key={line}>
        {row.map((value, column) => <Input.TextArea key={column} aria-label={`第 ${line + 1} 行第 ${column + 1} 列`}
          value={value} maxLength={row.length === 1 ? 2000 : 500} autoSize={{ minRows: 2, maxRows: 6 }}
          onChange={(event) => update(index, { ...block, rows: block.rows.map((cells, j) => j === line ?
            cells.map((cell, k) => k === column ? event.target.value : cell) : cells) })} />)}
        <Button disabled={block.rows.length <= 1} aria-label={`移除第 ${line + 1} 行`}
          onClick={() => update(index, { ...block, rows: block.rows.filter((_, j) => j !== line) })}>移除行</Button>
      </div>)}
      <Space wrap>
        <Button disabled={block.rows.length >= 20} onClick={() => update(index, { ...block, rows: [...block.rows, block.columns.map(() => "")] })}>添加一行</Button>
        <Button onClick={() => onChange(blocks.filter((_, i) => i !== index))}>移除区块</Button>
      </Space>
    </fieldset>)}
  </section>;
}

export function ImageUpload({ send, onSaved, disabled }: {
  send: (asset: string, data: FormData) => Promise<DraftImage>;
  onSaved: (image: DraftImage) => void;
  disabled?: boolean;
}) {
  const [file, setFile] = useState<File>();
  const [asset, setAsset] = useState(() => crypto.randomUUID());
  const [form] = Form.useForm();
  const reuse = Form.useWatch("reuse", form);
  const upload = useMutation({
    mutationFn: (values: Record<string, string>) => {
      const data = new FormData();
      data.set("file", file!);
      for (const [key, value] of Object.entries(values)) if (value) data.set(key, value);
      return send(asset, data);
    },
    onSuccess: (image) => { onSaved(image); form.resetFields(); setFile(undefined); setAsset(crypto.randomUUID()); },
  });
  return <Form form={form} layout="vertical" disabled={disabled || upload.isPending} initialValues={{ reuse: "ORIGINAL" }} onFinish={(values) => { if (file) upload.mutate(values); }}>
    <label>PNG 图片<input key={asset} type="file" accept="image/png" disabled={disabled || upload.isPending}
      onChange={(event) => setFile(event.target.files?.[0])} /></label>
    <Form.Item label="图片名称" name="caption" rules={[{ required: true }]}><Input maxLength={200} /></Form.Item>
    <Form.Item label="业务标注或替代文本" name="alt" rules={[{ required: true }]}><Input maxLength={400} /></Form.Item>
    <Form.Item label="使用许可" name="reuse">
      <Select options={[{ value: "ORIGINAL", label: "原创" }, { value: "LICENSED", label: "已获授权" }]} />
    </Form.Item>
    {reuse === "LICENSED" && <Form.Item label="来源地址" name="sourceUrl" rules={[{ required: true }]}><Input maxLength={512} /></Form.Item>}
    <Form.Item label="许可依据和用途" name="permissionNote" rules={[{ required: true }]}><Input maxLength={400} /></Form.Item>
    {upload.error && <Alert type="error" title={upload.error.message} />}
    {upload.isSuccess && <Alert type="success" title="图片已关联到草稿。" />}
    <Button htmlType="submit" loading={upload.isPending} disabled={!file}>上传并关联</Button>
  </Form>;
}
