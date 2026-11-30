import { useState } from "react";
import { Alert, Button, Form, Input, Popconfirm, Select, Space, Tabs, Tag } from "antd";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useBeforeUnload, useLocation, useNavigate, useParams, useSearchParams } from "react-router";
import { ApiProblem, mutateApi, refLink, useRead } from "./api";
import type { AuthoredBlock, AuthoredImage, Detail, Home, Search } from "./contracts";
import { Feedback, Load, PageHeader, TableScroll } from "./components/presentation";
import { TYPE } from "./explore";
import { AuthoredSections, BLOCK_LABEL, RichText } from "./authored-content";
import { ContentTaskWorkspace } from "./content-tasks";
import { ImportWorkspace } from "./import-workspace";
import { TEMPLATES } from "./knowledge-reader";
import "./styles/workspaces.css";

interface DraftBase { id: string; version: number; release: number }
interface Content {
  title: string; summary: string; scope: string; type: string; topic: string; domain: string;
  fields: Record<string, string>;
  blocks?: AuthoredBlock[];
}
type DraftImage = AuthoredImage;
type ReviewStatus = "SUBMITTED" | "APPROVED" | "REJECTED" | "RELEASED" | "WITHDRAWN";
type ReviewAction = "APPROVE" | "REJECT" | "RELEASE" | "WITHDRAW";
interface Review {
  id: number; draft: string; revision: number; content: Content; images: DraftImage[];
  status: ReviewStatus; reason?: string; publication?: DraftBase; base?: DraftBase;
}
const REVIEW_STATUS: Record<ReviewStatus, string> = {
  SUBMITTED: "待审核", APPROVED: "已通过，待发行", REJECTED: "已退回", RELEASED: "已探索发行", WITHDRAWN: "已撤回",
};
interface Draft { id: string; revision: number; base?: DraftBase; content: Content; images: DraftImage[] }

const draftsPath = "/manage/drafts";
const reviewsPath = "/manage/reviews";
const blank: Content = { title: "", summary: "", scope: "", type: "CAPABILITY", topic: "", domain: "", fields: {} };
const typeOptions = Object.entries(TYPE).map(([value, label]) => ({ value, label }));

export default function DraftWorkspace() {
  const { id, reviewId } = useParams();
  if (reviewId) return <ReviewPage id={reviewId} />;
  if (id === "import") return <ImportWorkspace />;
  if (id === "tasks") return <ContentTaskWorkspace />;
  return <DraftPage id={id} />;
}

function DraftPage({ id }: { id?: string }) {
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
        blocks: detail.authoredContent?.blocks, fields: Object.fromEntries(detail.sections.filter((section) => section.text != null).map((section) => [section.key, section.text!])),
      },
      images: [],
    }} />}</Load>;
  }}</Load>;
}

function DraftIndex({ home }: { home?: Home }) {
  const queue = useRead<Review[]>(reviewsPath);
  const list = useRead<{ items: Draft[] }>(draftsPath);
  const [phrase, setPhrase] = useState("");
  const [query, setQuery] = useState("");
  const [type, setType] = useState<string>();
  const [topic, setTopic] = useState<string>();
  const [domain, setDomain] = useState<string>();
  const [after, setAfter] = useState<string>();
  const filters = query || type || topic || domain;
  const search = useRead<Search>("/search?" + new URLSearchParams({ q: query, limit: "15",
    release: String(home?.release?.sequence ?? ""), ...(type ? { type } : {}),
    ...(domain ? { domain } : {}), ...(topic ? { topic } : {}), ...(after ? { cursor: after } : {}) }),
    Boolean(home?.release && filters));
  return <div className="workspace-stack">
    <PageHeader title="知识管理" description="起草和维护结构化知识，关联有使用许可的图像。"
      actions={<Space wrap><Link to="/manage/tasks">建设与质量任务</Link>
        <Link className="primary-button" to="/manage/new">新建草稿</Link></Space>} />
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
      <h2>审核与探索发行</h2>
      <Load state={queue}>{(items) => <ReviewList items={items} empty="当前没有待审核或待发行的知识。" />}</Load>
    </section>
    <section className="workspace-panel">
      <h2>从已发行知识起草</h2>
      <form className="workspace-filters" onSubmit={(event) => { event.preventDefault(); setQuery(phrase.trim()); setAfter(undefined); }}>
        <Input aria-label="搜索已发行知识" placeholder="输入知识名称或业务关键词" maxLength={200}
          value={phrase} onChange={(event) => setPhrase(event.target.value)} />
        <Select aria-label="筛选知识类型" placeholder="所有类型" allowClear options={typeOptions} value={type}
          onChange={(value) => { setType(value); setAfter(undefined); }} />
        <Select aria-label="筛选业务专题" placeholder="所有专题" allowClear
          value={topic} options={home?.topics.map(({ key, title }) => ({ value: key, label: title }))}
          onChange={(value) => { setTopic(value); setDomain(undefined); setAfter(undefined); }} />
        <Select aria-label="筛选所属领域" placeholder="所有领域" allowClear value={domain}
          options={home?.domains.filter(({ topicKeys }) => !topic || topicKeys.includes(topic))
            .map(({ code, title }) => ({ value: code, label: title }))}
          onChange={(value) => { setDomain(value); setAfter(undefined); }} />
        <Button htmlType="submit">查询</Button>
      </form>
      {filters && <Load state={search}>{({ items, nextCursor }) => items.length && home?.release ?
        <><ul className="workspace-list">{items.map((item) => <li key={item.ref.id}>
          <div><Link to={refLink(item.ref, home.release!.sequence)}>{item.title}</Link><p>{item.summary}</p></div>
          <Link className="button small" to={"/manage/new?" + new URLSearchParams({
            from: item.ref.id, version: String(item.ref.version), release: String(home.release!.sequence),
          })}>起草</Link>
        </li>)}</ul>
        <Space wrap>
          {after && <Button onClick={() => setAfter(undefined)}>返回第一页</Button>}
          {nextCursor && <Button onClick={() => setAfter(nextCursor)}>下一页</Button>}
        </Space></> : <Feedback message="当前筛选没有可读知识。" />}</Load>}
      <Link to="/manage/import">批量导入 Markdown 或 JSON</Link>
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
  const history = useRead<Review[]>(path + "/reviews", revision > 0);
  const submit = useMutation({
    mutationFn: () => mutateApi<Review>(path + "/reviews", "POST", { revision, images: images.map((image) => image.id) }),
    onSuccess: (review) => {
      void queryClient.invalidateQueries({ queryKey: [reviewsPath] });
      void queryClient.invalidateQueries({ queryKey: [path + "/reviews"] });
      navigate(`/manage/review/${review.id}`, { state: { draft: id } });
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
    <BlockEditor blocks={content.blocks || []} onChange={(blocks) => change({ blocks })} />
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
        { key: "preview", label: "阅读预览", children: <>
          <DraftPreview content={content} imagePath={`${path}/images`} images={images} />
          {submit.error && <Alert type="error" showIcon title={submit.error.message} />}
          <Space wrap>
            <Button type="primary" loading={submit.isPending} disabled={dirty || revision === 0 || save.isPending}
              onClick={() => submit.mutate()}>提交审核</Button>
            {dirty && <span>保存当前修改后再送审。</span>}
          </Space>
        </> },
        { key: "images", label: "图片资源", children: revision > 0 ?
          <><ImageUpload id={id} onSaved={(image) => {
            setImages((existing) => [...existing.filter(({ id }) => id !== image.id), image]);
            void queryClient.invalidateQueries({ queryKey: [path], exact: true });
          }} /><AuthoredSections imagePath={`${path}/images`} content={{ images }} /></> :
          <Feedback message="保存草稿后可以上传并关联 PNG。" /> },
      ]} />
    </section>
    {revision > 0 && <section className="workspace-panel">
      <h2>审阅与发行记录</h2>
      <Load state={history}>{(items) => <ReviewList items={items} empty="尚未提交审核。" />}</Load>
    </section>}
  </div>;
}

function DraftPreview({ content, images, imagePath }: { content: Content; images: DraftImage[]; imagePath: string }) {
  return <article className="article-section">
    <h2>{content.title || "未填写名称"}</h2>
    <p className="lead">{content.summary}</p>
    {content.scope && <p>{content.scope}</p>}
    <h3>{TEMPLATES[content.type]?.title}</h3>
    {Object.entries(TEMPLATES[content.type]?.fields || {}).filter(([key]) => !!content.fields[key]).map(([key, label]) =>
      <section key={key}><h4>{label}</h4><RichText text={content.fields[key]} /></section>)}
    <AuthoredSections imagePath={imagePath} content={{ blocks: content.blocks, images }} />
  </article>;
}

function BlockEditor({ blocks, onChange }: { blocks: AuthoredBlock[]; onChange: (blocks: AuthoredBlock[]) => void }) {
  const [kind, setKind] = useState<AuthoredBlock["kind"]>("TABLE");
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
        kind, title: "", columns: kind === "TABLE" ? ["", ""] : ["内容"], rows: [kind === "TABLE" ? ["", ""] : [""]],
      }])}>添加区块</Button>
    </Space>
    {blocks.map((block, index) => <fieldset className="authored-block-editor" key={index}>
      <legend>{BLOCK_LABEL[block.kind]}</legend>
      <label>区块标题<Input aria-label={`区块 ${index + 1} 标题`} value={block.title} maxLength={120}
        onChange={(event) => update(index, { ...block, title: event.target.value })} /></label>
      {block.kind === "TABLE" && <>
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

function ReviewList({ items, empty }: { items: Review[]; empty: string }) {
  return items.length ? <TableScroll label="审阅记录"><table className="workspace-table">
    <thead><tr><th scope="col">知识</th><th scope="col">审阅修订</th><th scope="col">状态</th></tr></thead>
    <tbody>{items.map((review) => <tr key={review.id}>
      <td><Link to={`/manage/review/${review.id}`}>{review.content.title}</Link></td>
      <td>{review.revision}</td><td>{REVIEW_STATUS[review.status]}</td>
    </tr>)}</tbody>
  </table></TableScroll> : <Feedback message={empty} />;
}

function ReviewPage({ id }: { id: string }) {
  const current = useRead<Review>(`${reviewsPath}/${id}`);
  return <Load state={current}>{(review) => <ReviewDetail key={id} review={review} />}</Load>;
}

function ReviewDetail({ review }: { review: Review }) {
  const queryClient = useQueryClient();
  const location = useLocation();
  const [reason, setReason] = useState("");
  const decision = useMutation({
    mutationFn: (action: ReviewAction) => mutateApi<Review>(`${reviewsPath}/${review.id}/decision`, "POST", { action, reason }),
    onSuccess: (result) => {
      setReason("");
      queryClient.setQueryData([`${reviewsPath}/${review.id}`], result);
      void queryClient.invalidateQueries({ predicate: ({ queryKey }) =>
        typeof queryKey[0] === "string" && (queryKey[0] === reviewsPath || queryKey[0] === `${draftsPath}/${review.draft}/reviews`
          || queryKey[0] === "/home" || /^\/(knowledge|search|maps|domains)(\/|\?|$)/.test(queryKey[0])) });
    },
  });
  const pending = review.status === "SUBMITTED" || review.status === "APPROVED";
  const source = review.base;
  const disabled = !reason.trim() || decision.isPending;
  return <div className="workspace-stack">
    <PageHeader title="审核与探索发行" eyebrow={`草稿修订 ${review.revision}`} actions={
      <Space wrap><Link to="/manage">返回知识管理</Link>
        {location.state?.draft === review.draft && <Link to={`/manage/${review.draft}`}>返回工作草稿</Link>}</Space>} />
    <div className="context-band">
      <Tag>{REVIEW_STATUS[review.status]}</Tag>
      {review.reason && <span>{review.reason}</span>}
      {review.publication && review.status === "RELEASED" &&
        <Link to={refLink(review.publication, review.publication.release)}>查看使用端详情 · 发行 #{review.publication.release}</Link>}
    </div>
    {source && <p><Link to={refLink(source, source.release)}>查看送审基线</Link>
      {!source.id.startsWith("editor.") && " · 从文件发行起草的候选将按独立知识登记"}</p>}
    <section className="workspace-panel">
      <DraftPreview content={review.content} images={review.images} imagePath={`${reviewsPath}/${review.id}/images`} />
    </section>
    {(pending || review.status === "RELEASED") && <section className="workspace-panel">
      <h2>{pending ? "审核决定" : "撤回探索知识"}</h2>
      <label>决定依据<Input.TextArea aria-label="决定依据" rows={3} maxLength={1000} value={reason}
        disabled={decision.isPending} onChange={(event) => setReason(event.target.value)} /></label>
      {decision.error && <Alert type="error" showIcon title={decision.error.message} />}
      <Space wrap>
        {review.status === "SUBMITTED" && <Button type="primary" disabled={disabled} onClick={() => decision.mutate("APPROVE")}>审核通过</Button>}
        {pending && <Button disabled={disabled} onClick={() => decision.mutate("REJECT")}>退回修改</Button>}
        {review.status === "APPROVED" && <Popconfirm title="发行到知识使用端？" description="此候选及送审插图将对知识空间成员可见。"
          okText="探索发行" cancelText="取消" onConfirm={() => decision.mutateAsync("RELEASE").catch(() => undefined)}>
          <Button type="primary" disabled={disabled}>探索发行</Button>
        </Popconfirm>}
        {review.status === "RELEASED" && <Popconfirm title="撤回此精确版本？" description="历史链接与插图也将停止展示。"
          okText="撤回" cancelText="取消" onConfirm={() => decision.mutateAsync("WITHDRAW").catch(() => undefined)}>
          <Button danger disabled={disabled}>撤回知识版本</Button>
        </Popconfirm>}
      </Space>
    </section>}
  </div>;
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
