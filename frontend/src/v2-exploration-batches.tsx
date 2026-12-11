import { useRef, useState, type ComponentType } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Alert, Button, Checkbox, Input, Popconfirm, Space, Tag } from "antd";
import { Link, useNavigate, useParams } from "react-router";
import { ApiProblem } from "./api";
import { Breadcrumb, Feedback, LoadingState, PageHeader } from "./components/presentation";
import { WorkspaceHeading, WorkspaceMeta } from "./v2-workspace-ui";

const batchPath = "/governance/exploration-batches";
const pagePath = "/manage/exploration-batches";
const preparedType = "ExplorationBatchPrepared.v1";
const publishedType = "ExplorationBatchPublished.v1";
const withdrawnType = "ExplorationBatchWithdrawn.v1";
const components = { catalog: "目录", search: "搜索", graph: "图谱", media: "媒体" } as const;
const statusLabels = { SUBMITTED: "待复核", APPROVED: "复核通过", REJECTED: "已退回" } as const;
const reasonLimit = 500;
const reportLimit = 4000;
const reportEnvelopeLimit = 25000;

type Mode = "ENTERPRISE" | "PERSONAL";
type Batch = {
  id: number;
  baseRelease: number;
  candidateRelease: number;
  sha256: string;
  status: keyof typeof statusLabels;
  deploymentMode?: Mode;
  reviewMode?: Mode | null;
  mayPersonallyReview?: boolean;
  mayPersonallyPublish?: boolean;
};
type Delivery = { type: string; policyEpoch: number; brokerConfirmed: boolean; confirmedComponents: string[] };
type QualityCheck = { manifestSha256: string; report: string; blockingIssues: number };
type Transport = {
  request: <T>(path: string, init?: RequestInit) => Promise<T>;
  requestResponse: (path: string) => Promise<Response>;
  write: <T>(path: string, method: "POST", payload: object, key: string) => Promise<T>;
  Problem: ComponentType<{ failure: Error | null }>;
};
type Command = { action: "decision" | "prepare" | "publish"; body: object };

function usableBatchId(value: string) {
  return /^[1-9][0-9]*$/.test(value) && Number.isSafeInteger(Number(value));
}

function BatchFinder() {
  const navigate = useNavigate();
  const [input, setInput] = useState("");
  const id = input.trim();
  return <section className="workspace-panel">
    <WorkspaceHeading title="按批次编号查找" icon="search" />
    <form className="workspace-filters" onSubmit={(event) => {
      event.preventDefault();
      if (usableBatchId(id)) navigate(`${pagePath}/${id}`);
    }}>
      <Input aria-label="探索批次编号" placeholder="输入送审回执上的批次编号" inputMode="numeric"
        value={input} onChange={(event) => setInput(event.target.value)} />
      <Button htmlType="submit" type="primary" disabled={!usableBatchId(id)}>查看批次</Button>
    </form>
  </section>;
}

function latestPreparation(events: Delivery[]) {
  return events.reduce<Delivery | undefined>((latest, event) =>
    event.type === preparedType && (!latest || latest.policyEpoch <= event.policyEpoch) ? event : latest, undefined);
}

function projectionsReady(prepared?: Delivery) {
  return prepared?.brokerConfirmed === true &&
    Object.keys(components).every((code) => prepared.confirmedComponents.includes(code));
}

function readQualityCheck(raw: string): QualityCheck | null {
  try {
    const value: unknown = JSON.parse(raw);
    if (typeof value !== "object" || value === null || !("manifestSha256" in value) || !("report" in value) ||
        !("blockingIssues" in value)) return null;
    const { manifestSha256, report, blockingIssues } = value;
    if (typeof manifestSha256 !== "string" || !/^[0-9a-f]{64}$/.test(manifestSha256) ||
        typeof report !== "string" || !report.trim() || report.length > reportLimit ||
        typeof blockingIssues !== "number" || !Number.isSafeInteger(blockingIssues) || blockingIssues < 0) return null;
    return { manifestSha256, report, blockingIssues };
  } catch {
    return null;
  }
}

function BatchDetail({ id, request, requestResponse, write, Problem }: Transport & { id: string }) {
  const path = `${batchPath}/${id}`;
  const status = useQuery<Batch, ApiProblem>({
    queryKey: ["v2-exploration-batch", id], queryFn: ({ signal }) => request(path, { signal }), retry: false, gcTime: 0,
  });
  const batch = status.isError ? undefined : status.data;
  const delivery = useQuery<Delivery[], ApiProblem>({
    queryKey: ["v2-exploration-batch-delivery", id],
    queryFn: ({ signal }) => request(`${path}/delivery`, { signal }), enabled: batch?.status === "APPROVED",
    retry: false, gcTime: 0,
    refetchInterval: ({ state }) => {
      const events = state.data;
      if (state.status !== "success" || !events || events.some(({ type }) => type === publishedType || type === withdrawnType)) return false;
      const prepared = latestPreparation(events);
      return prepared && !projectionsReady(prepared) ? 4000 : false;
    },
  });
  const [report, setReport] = useState("");
  const [reviewReason, setReviewReason] = useState("");
  const [reviewConsent, setReviewConsent] = useState(false);
  const [releaseReason, setReleaseReason] = useState("");
  const previous = useRef<{ fingerprint: string; key: string }>(null);
  async function refresh() {
    const current = await status.refetch();
    if (current.data?.status === "APPROVED") await delivery.refetch();
  }
  const command = useMutation({
    mutationFn: ({ action, body }: Command) => {
      const fingerprint = JSON.stringify([action, body]);
      if (previous.current?.fingerprint !== fingerprint) previous.current = { fingerprint, key: crypto.randomUUID() };
      return write(`${path}/${action}`, "POST", body, previous.current.key);
    },
    onSuccess: async (_receipt, { action }) => {
      // 已确认结果后可为下一次同参数操作申请新命令键，未确认的请求仍可用原键重试。
      previous.current = null;
      if (action === "decision") {
        setReport("");
        setReviewReason("");
        setReviewConsent(false);
      }
      if (action === "publish") setReleaseReason("");
      await refresh();
    },
    onError: refresh,
  });
  const download = useMutation({
    mutationFn: async ({ sha256, candidateRelease }: Batch) => {
      const response = await requestResponse(`${path}/manifest`);
      const blob = await response.blob();
      const bytes = new Uint8Array(await crypto.subtle.digest("SHA-256", await blob.arrayBuffer()));
      const digest = Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
      if (digest !== sha256) throw new Error("清单的 SHA-256 与当前审核记录不一致，请刷新后重试。");
      const url = URL.createObjectURL(blob);
      try {
        const link = document.createElement("a");
        link.href = url;
        link.download = `bizatlas-R${candidateRelease}-batch-${id}.json`;
        link.click();
      } finally {
        window.setTimeout(() => URL.revokeObjectURL(url), 0);
      }
    },
  });
  if (status.isPending) return <LoadingState message="正在读取探索批次…" />;
  if (!batch) return <section className="workspace-panel">
    {status.error ? <Problem failure={status.error} /> : <Feedback message="没有可读的批次记录。" />}
    {status.error?.status !== 401 && <Button onClick={() => status.refetch()}>重试</Button>}
  </section>;

  const events = delivery.isSuccess ? delivery.data : [];
  const published = events.some(({ type }) => type === publishedType);
  const withdrawn = events.some(({ type }) => type === withdrawnType);
  const prepared = latestPreparation(events);
  const pending = command.isPending || status.isFetching;
  const personallyReviewed = batch.reviewMode === "PERSONAL";
  const reviewAllowed = batch.status === "SUBMITTED" && batch.deploymentMode === "PERSONAL" && batch.mayPersonallyReview;
  const releaseAllowed = batch.status === "APPROVED" && batch.deploymentMode === "PERSONAL" && personallyReviewed
    && batch.mayPersonallyPublish && !published && !withdrawn && delivery.isSuccess;
  const qualityCheck = readQualityCheck(report);
  const qualityProblem = !qualityCheck ? "请粘贴包含清单摘要、报告和阻塞项数量的 JSON 回执。"
    : qualityCheck.manifestSha256 !== batch.sha256 ? "AI 辅助报告的清单 SHA-256 与当前批次不一致。"
      : qualityCheck.blockingIssues !== 0 ? "AI 辅助报告仍有待处理的阻塞项。" : null;
  const reviewDisabled = pending || !!qualityProblem || !reviewReason.trim() || !reviewConsent;
  const releaseDisabled = pending || !releaseReason.trim();
  return <>
    <section className="workspace-panel" aria-label="冻结清单">
      <WorkspaceHeading title={`批次 ${batch.id} · R${batch.candidateRelease}`} icon="list"
        actions={<Space wrap>
          <Button onClick={() => void refresh()} disabled={pending}>刷新状态</Button>
          <Button onClick={() => download.mutate(batch)} loading={download.isPending}>下载冻结清单</Button>
        </Space>} />
      <dl className="workspace-metadata">
        <WorkspaceMeta label="基准发行">R{batch.baseRelease}</WorkspaceMeta>
        <WorkspaceMeta label="审核状态"><Tag>{statusLabels[batch.status]}</Tag></WorkspaceMeta>
        <WorkspaceMeta label="部署模式">{batch.deploymentMode === "PERSONAL" ? "个人建设" : batch.deploymentMode === "ENTERPRISE" ? "企业协作" : "当前服务未提供"}</WorkspaceMeta>
        <WorkspaceMeta label="记录复核方式">{personallyReviewed ? "本人复核（AI 辅助）" : batch.reviewMode === "ENTERPRISE" ? "独立人员复核" : "待记录"}</WorkspaceMeta>
        <WorkspaceMeta label="清单 SHA-256"><code>{batch.sha256}</code></WorkspaceMeta>
      </dl>
      <Problem failure={download.error} />
    </section>
    {command.error && <Problem failure={command.error} />}
    {batch.status === "SUBMITTED" && !reviewAllowed && <Alert type="info" showIcon
      title={batch.deploymentMode === "ENTERPRISE" ? "该批次等待独立人员复核。" : "当前账号没有可用的本人复核权限。"} />}

    {reviewAllowed && <section className="workspace-panel" aria-label="本人复核">
      <WorkspaceHeading title="本人复核" icon="lock" description="粘贴已核对的 AI 辅助报告 JSON，保留原始清单 SHA-256。" />
      <fieldset className="workspace-fieldset" disabled={pending}>
        <label>AI 辅助质量报告<Input.TextArea rows={4} maxLength={reportEnvelopeLimit} value={report}
          onChange={(event) => { setReport(event.target.value); setReviewConsent(false); }} /></label>
        {report.trim() && qualityProblem && <Alert type="warning" showIcon title={qualityProblem} />}
        <label>复核理由<Input.TextArea rows={2} maxLength={reasonLimit} value={reviewReason}
          onChange={(event) => setReviewReason(event.target.value)} /></label>
        <Checkbox disabled={!!qualityProblem} checked={reviewConsent} onChange={(event) => setReviewConsent(event.target.checked)}>
          我已核对清单摘要，确认报告对应此清单且没有未处理的阻塞项。
        </Checkbox>
        <div className="workspace-actions">
          <Popconfirm title={`确认本人复核 R${batch.candidateRelease}？`} okText="确认通过" cancelText="取消"
            disabled={reviewDisabled} onConfirm={() => qualityCheck && command.mutateAsync({ action: "decision", body: {
              sha256: batch.sha256, action: "APPROVED", reason: reviewReason.trim(), reviewMode: "PERSONAL",
              confirmPersonalReview: true, qualityCheck,
            } }).catch(() => undefined)}>
            <Button type="primary" disabled={reviewDisabled}>提交本人复核</Button>
          </Popconfirm>
        </div>
      </fieldset>
    </section>}

    {batch.status === "APPROVED" && <section className="workspace-panel" aria-label="发行与投影">
      <WorkspaceHeading title="发行与投影" icon="list" />
      {delivery.isPending && <LoadingState message="正在读取投影回执…" />}
      {delivery.error?.status === 404 ? <Alert type="info" showIcon title="当前环境的批次发行入口不可用。" /> :
        <Problem failure={delivery.error} />}
      {delivery.isSuccess && <>
        {!prepared && !published && <Feedback message="尚未取得投影预装回执。" />}
        <Space wrap>
          {published && <Tag color={withdrawn ? undefined : "success"}>{withdrawn ? "已撤回" : "已发行"}</Tag>}
          {prepared && <><Tag color={prepared.brokerConfirmed ? "success" : "warning"}>
            {prepared.brokerConfirmed ? "Broker 已确认" : "Broker 待确认"}</Tag>
            {Object.entries(components).map(([code, label]) => {
              const confirmed = prepared.confirmedComponents.includes(code);
              return <Tag key={code} color={confirmed ? "success" : "warning"}>{label} {confirmed ? "已预装" : "待确认"}</Tag>;
            })}</>}
        </Space>
      </>}
      {releaseAllowed && <fieldset className="workspace-fieldset" disabled={pending}>
        <label>发行操作理由<Input.TextArea rows={2} maxLength={reasonLimit} value={releaseReason}
          onChange={(event) => setReleaseReason(event.target.value)} /></label>
        <Space wrap>
          <Button disabled={releaseDisabled} onClick={() => command.mutate({ action: "prepare", body: {
            sha256: batch.sha256, reason: releaseReason.trim(),
          } })}>预装投影</Button>
          <Popconfirm title={`确认由本人发行 R${batch.candidateRelease}？`} okText="确认发行" cancelText="取消"
            description={`将当前探索发行从 R${batch.baseRelease} 切换为 R${batch.candidateRelease}。`}
            disabled={releaseDisabled || !projectionsReady(prepared)}
            onConfirm={() => command.mutateAsync({ action: "publish", body: {
              sha256: batch.sha256, reason: releaseReason.trim(), confirmPersonalPublication: true,
            } }).catch(() => undefined)}>
            <Button type="primary" disabled={releaseDisabled || !projectionsReady(prepared)}>本人确认发行</Button>
          </Popconfirm>
        </Space>
      </fieldset>}
    </section>}
  </>;
}

export function V2ExplorationBatches(transport: Transport) {
  const { batchId = "" } = useParams();
  return <>
    <Breadcrumb current="探索批次" parents={[{ label: "知识管理", to: "/manage" }]} />
    <PageHeader title="探索批次" actions={batchId && <Link className="button" to={pagePath}>查找其他批次</Link>} />
    {!batchId ? <BatchFinder /> : usableBatchId(batchId) ? <BatchDetail key={batchId} id={batchId} {...transport} /> :
      <Feedback error message="批次编号无效。"><Link to={pagePath}>重新查找</Link></Feedback>}
  </>;
}
