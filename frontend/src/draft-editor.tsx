import { useState } from "react";
import { Alert, Button, Input, Popconfirm, Select, Space, Tabs, Tag } from "antd";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useBeforeUnload, useLocation, useNavigate, useParams, useSearchParams } from "react-router";
import { ApiProblem, mutateApi, refLink, useRead } from "./api";
import type { Detail, Home, Search } from "./contracts";
import { Feedback, Load, PageHeader, TableScroll } from "./components/presentation";
import { TYPE } from "./explore";
import { AuthoredSections } from "./authored-content";
import { ContentTaskWorkspace } from "./content-tasks";
import { ImportWorkspace } from "./import-workspace";
import { DraftFields, DraftPreview, ImageUpload, REVIEW_STATUS, type Content, type DraftBase, type DraftImage, type ReviewStatus } from "./draft-fields";
import "./styles/workspaces.css";

type ReviewAction = "APPROVE" | "REJECT" | "RELEASE" | "WITHDRAW";
interface Review {
  id: number; draft: string; revision: number; content: Content; images: DraftImage[];
  status: ReviewStatus; reason?: string; publication?: DraftBase; base?: DraftBase;
}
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

  const editing = <DraftFields content={content} change={change} disabled={save.isPending}
    fixedType={Boolean(initial?.base) || revision > 0} topics={home.topics.map((topic) => ({
      ...topic, domains: home.domains.filter((domain) => domain.topicKeys.includes(topic.key)),
    }))} />;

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
          <><ImageUpload send={(asset, data) => mutateApi<DraftImage>(`${path}/images/${asset}`, "PUT", data)} onSaved={(image) => {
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
