import { useState } from "react";
import { Alert, Button, Form, Input, Select, Space, Tabs } from "antd";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useBeforeUnload, useLocation, useNavigate, useParams, useSearchParams } from "react-router";
import { ApiProblem, mutateApi, refLink, useRead } from "./api";
import type { Detail, Home, Search } from "./contracts";
import { Feedback, Load, PageHeader, TableScroll } from "./components/presentation";
import { TYPE } from "./explore";
import { TEMPLATES } from "./knowledge-reader";
import "./styles/workspaces.css";

interface DraftBase { id: string; version: number; release: number }
interface Content {
  title: string; summary: string; scope: string; type: string; topic: string; domain: string;
  fields: Record<string, string>;
}
interface DraftImage {
  id: string; caption: string; alt: string; reuse: "ORIGINAL" | "LICENSED";
  sourceUrl?: string; permissionNote: string;
}
interface Draft { id: string; revision: number; base?: DraftBase; content: Content; images: DraftImage[] }

const draftsPath = "/manage/drafts";
const blank: Content = { title: "", summary: "", scope: "", type: "CAPABILITY", topic: "", domain: "", fields: {} };
const typeOptions = Object.entries(TYPE).map(([value, label]) => ({ value, label }));

export default function DraftWorkspace() {
  const { id } = useParams();
  const [params] = useSearchParams();
  const home = useRead<Home>("/home");
  const existing = useRead<Draft>(draftsPath + "/" + id, Boolean(id && id !== "new"));
  const baseId = params.get("from");
  const baseVersion = params.get("version");
  const release = params.get("release");
  const source = useRead<Detail>(`/knowledge/${encodeURIComponent(baseId || "")}/versions/${baseVersion}?release=${release}&representation=RAW`,
    id === "new" && !!baseId && !!baseVersion && !!release);

  if (!id) return <DraftIndex home={home.data} />;
  return <Load state={home}>{(catalog) => {
    if (id !== "new") return <Load state={existing}>{(draft) => <Editor key={draft.id} home={catalog} initial={draft} />}</Load>;
    if (!baseId) return <Editor key="new" home={catalog} />;
    return <Load state={source}>{(detail) => <Editor key={`copy-${baseId}-${release}`} home={catalog} initial={{
      id: "", revision: 0,
      base: { id: detail.summary.ref.id, version: detail.summary.ref.version, release: detail.release.sequence },
      content: {
        title: detail.summary.title, summary: detail.summary.summary, scope: detail.scope, type: detail.summary.type,
        topic: detail.summary.classification.facets.topic?.[0]
          || catalog.domains.find((domain) => domain.code === detail.summary.classification.primaryDomain)?.topicKeys[0] || "",
        domain: detail.summary.classification.primaryDomain,
        fields: Object.fromEntries(detail.sections.filter((section) => section.text != null).map((section) => [section.key, section.text!])),
      },
      images: [],
    }} />}</Load>;
  }}</Load>;
}

function DraftIndex({ home }: { home?: Home }) {
  const list = useRead<{ items: Draft[] }>(draftsPath);
  const [phrase, setPhrase] = useState("");
  const [query, setQuery] = useState("");
  const [type, setType] = useState<string>();
  const search = useRead<Search>("/search?" + new URLSearchParams({ q: query, limit: "15",
    release: String(home?.release?.sequence ?? ""), ...(type ? { type } : {}) }),
    Boolean(home?.release && (query || type)));
  return <div className="workspace-stack">
    <PageHeader title="知识管理" description="起草和维护结构化知识，关联有使用许可的图像。"
      actions={<Link className="primary-button" to="/manage/new">新建草稿</Link>} />
    {home?.release && <div className="context-band">
      <strong>当前探索发行 #{home.release.sequence}</strong>
      <span>{home.topics.length} 个专题 · {home.topics.reduce((sum, item) => sum + item.count, 0)} 张可读知识</span>
    </div>}
    <section className="workspace-panel">
      <h2>我的工作草稿</h2>
      <Load state={list}>{({ items }) => items.length ? <TableScroll label="工作草稿">
        <table className="workspace-table">
          <thead><tr><th scope="col">标题</th><th scope="col">知识类型</th><th scope="col">已保存修订</th></tr></thead>
          <tbody>{items.map((draft) => <tr key={draft.id}><td><Link to={`/manage/${draft.id}`}>{draft.content.title}</Link></td>
            <td>{TYPE[draft.content.type]}</td><td>{draft.revision}</td></tr>)}</tbody>
        </table>
      </TableScroll> : <Feedback message="暂无工作草稿。" />}</Load>
    </section>
    <section className="workspace-panel">
      <h2>从已发行知识起草</h2>
      <form className="workspace-filters" onSubmit={(event) => { event.preventDefault(); setQuery(phrase.trim()); }}>
        <Input aria-label="搜索已发行知识" placeholder="输入知识名称或业务关键词" maxLength={200}
          value={phrase} onChange={(event) => setPhrase(event.target.value)} />
        <Select aria-label="筛选知识类型" placeholder="所有类型" allowClear options={typeOptions} value={type} onChange={setType} />
        <Button htmlType="submit">查询</Button>
      </form>
      {(query || type) && <Load state={search}>{({ items }) => items.length && home?.release ?
        <ul className="workspace-list">{items.map((item) => <li key={item.ref.id}>
          <div><Link to={refLink(item.ref, home.release!.sequence)}>{item.title}</Link><p>{item.summary}</p></div>
          <Link className="button small" to={"/manage/new?" + new URLSearchParams({
            from: item.ref.id, version: String(item.ref.version), release: String(home.release!.sequence),
          })}>起草</Link>
        </li>)}</ul> : <Feedback message="当前筛选没有可读知识。" />}</Load>}
      <Link to="/workbench">查看导入流程原型</Link>
    </section>
  </div>;
}

function Editor({ home, initial }: { home: Home; initial?: Draft }) {
  const location = useLocation();
  const [id] = useState(() => initial?.id || crypto.randomUUID());
  const [revision, setRevision] = useState(initial?.revision || 0);
  const [content, setContent] = useState(initial?.content || blank);
  const [images, setImages] = useState(initial?.images || []);
  const [dirty, setDirty] = useState(false);
  const [status, setStatus] = useState(() => location.state?.savedRevision
    ? `草稿已保存 · 修订 ${location.state.savedRevision}` : "");
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const path = draftsPath + "/" + id;
  const save = useMutation({
    mutationFn: () => mutateApi<Draft>(path, "PUT", { revision, base: initial?.base, content }),
    onSuccess: (draft) => {
      setRevision(draft.revision);
      setImages(draft.images);
      setDirty(false);
      setStatus(`草稿已保存 · 修订 ${draft.revision}`);
      queryClient.setQueryData([path], draft);
      void queryClient.invalidateQueries({ queryKey: [draftsPath], exact: true });
      if (!initial?.id) navigate(`/manage/${id}`, { replace: true, state: { savedRevision: draft.revision } });
    },
  });
  useBeforeUnload((event) => { if (dirty) { event.preventDefault(); event.returnValue = ""; } });
  function change(update: Partial<Content>) {
    setDirty(true);
    setStatus("");
    setContent((previous) => ({ ...previous, ...update }));
  }

  const fields = TEMPLATES[content.type]?.fields || {};
  const domainOptions = home.domains.filter((domain) => domain.topicKeys.includes(content.topic))
    .map((domain) => ({ value: domain.code, label: domain.title }));
  const editing = <fieldset className="workspace-fieldset" disabled={save.isPending}>
    <label>知识名称<Input value={content.title} maxLength={240} required onChange={(e) => change({ title: e.target.value })} /></label>
    <div className="workspace-columns">
      <div><label htmlFor="draft-type">知识类型</label>
        <Select id="draft-type" value={content.type} options={typeOptions} disabled={Boolean(initial?.base) || revision > 0}
          onChange={(type) => change({ type, fields: {} })} /></div>
      <div><label htmlFor="draft-topic">业务专题</label>
        <Select id="draft-topic" value={content.topic || undefined} placeholder="选择专题"
          options={home.topics.map(({ key, title }) => ({ value: key, label: title }))}
          onChange={(topic) => change({ topic, domain: "" })} /></div>
      <div><label htmlFor="draft-domain">所属领域</label>
        <Select id="draft-domain" value={content.domain || undefined} placeholder="选择领域" options={domainOptions}
          disabled={!content.topic} onChange={(domain) => change({ domain })} /></div>
    </div>
    <label>摘要<Input.TextArea aria-label="摘要" value={content.summary} rows={2} maxLength={2000} onChange={(e) => change({ summary: e.target.value })} /></label>
    <label>适用范围<Input.TextArea aria-label="适用范围" value={content.scope} rows={2} maxLength={2000} onChange={(e) => change({ scope: e.target.value })} /></label>
    {content.type === "CAPABILITY" && <div><label htmlFor="draft-level">能力层级</label>
      <Select id="draft-level" value={content.fields.level} placeholder="请选择" options={["L1", "L2", "L3"].map((value) => ({ value }))}
        onChange={(level) => change({ fields: { ...content.fields, level } })} /></div>}
    {Object.entries(fields).map(([key, label]) => <label key={key}>{label}
      <Input.TextArea aria-label={label} value={content.fields[key] || ""} rows={3} maxLength={8000}
        onChange={(e) => change({ fields: { ...content.fields, [key]: e.target.value } })} />
    </label>)}
  </fieldset>;

  return <div className="workspace-stack">
    <PageHeader title={initial?.revision ? "编辑知识草稿" : "起草知识"} eyebrow="工作草稿"
      actions={<Space wrap>
        <Button onClick={() => { if (!dirty || window.confirm("本次修改尚未保存，返回草稿列表？")) navigate("/manage"); }}>返回列表</Button>
        <Button type="primary" loading={save.isPending} disabled={!content.title.trim() || !content.domain}
          onClick={() => save.mutate()}>保存草稿</Button>
      </Space>} />
    {initial?.base && <Link to={refLink(initial.base, initial.base.release)}>查看原知识 · 发行 #{initial.base.release}</Link>}
    {status && <Alert type="success" showIcon title={status} />}
    {save.error && <Alert type="error" showIcon title={save.error.message}
      description={save.error instanceof ApiProblem && save.error.code === "DRAFT_REVISION_CONFLICT" && revision > 0 ?
        <Link to={`/manage/${id}`} target="_blank">在新标签页核对已保存版本</Link> : undefined} />}
    <section className="workspace-panel">
      <Tabs items={[
        { key: "edit", label: "编辑内容", children: editing },
        { key: "preview", label: "阅读预览", children: <article className="article-section">
          <h2>{content.title || "未填写名称"}</h2>
          <p className="lead">{content.summary}</p>
          {content.scope && <p>{content.scope}</p>}
          <h3>{TEMPLATES[content.type]?.title}</h3>
          {Object.entries(fields).filter(([key]) => !!content.fields[key]).map(([key, label]) => <section key={key}>
            <h4>{label}</h4><p className="workspace-lines">{content.fields[key]}</p>
          </section>)}
          <ImageReferences id={id} images={images} />
        </article> },
        { key: "images", label: "图片资源", children: revision > 0 ?
          <><ImageUpload id={id} onSaved={(image) => {
            setImages((existing) => [...existing.filter(({ id }) => id !== image.id), image]);
            void queryClient.invalidateQueries({ queryKey: [path], exact: true });
          }} /><ImageReferences id={id} images={images} /></> :
          <Feedback message="保存草稿后可以上传并关联 PNG。" /> },
      ]} />
    </section>
  </div>;
}

function ImageReferences({ id, images }: { id: string; images: DraftImage[] }) {
  return images.map((image) => <figure className="reader-illustration" key={image.id}>
    <figcaption>{image.caption} · {image.reuse === "ORIGINAL" ? "原创" : "已获许可"}</figcaption>
    <img loading="lazy" src={`/api/v1${draftsPath}/${id}/images/${image.id}`} alt={image.alt} />
    <p>{image.permissionNote}</p>
    {image.sourceUrl && <a href={image.sourceUrl} target="_blank" rel="noreferrer">查看图片来源</a>}
  </figure>);
}

function ImageUpload({ id, onSaved }: { id: string; onSaved: (image: DraftImage) => void }) {
  const [file, setFile] = useState<File>();
  const [asset, setAsset] = useState(() => crypto.randomUUID());
  const [form] = Form.useForm();
  const reuse = Form.useWatch("reuse", form);
  const upload = useMutation({
    mutationFn: (values: Record<string, string>) => {
      const data = new FormData();
      data.set("file", file!);
      for (const [key, value] of Object.entries(values)) if (value) data.set(key, value);
      return mutateApi<DraftImage>(`${draftsPath}/${id}/images/${asset}`, "PUT", data);
    },
    onSuccess: (image) => { onSaved(image); form.resetFields(); setFile(undefined); setAsset(crypto.randomUUID()); },
  });
  return <Form form={form} layout="vertical" initialValues={{ reuse: "ORIGINAL" }} onFinish={(values) => upload.mutate(values)}>
    <label>PNG 图片<input key={asset} type="file" accept="image/png"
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
