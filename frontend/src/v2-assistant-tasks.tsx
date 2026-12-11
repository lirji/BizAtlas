import { useEffect, useId, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Drawer, Flex, Form, Input, InputNumber, Popconfirm, Tag, Typography } from "antd";
import { Link, useSearchParams } from "react-router";

import { ApiProblem, refLink } from "./api";
import { LoadingState } from "./components/presentation";

const web = "/api/v2/web";
const taskOrigin = "/assistant/reference/tasks";
const releaseHead = "/assistant/reference/releases/head";
export const referenceTaskQueryParameter = "referenceTask";
const taskKey = (id: string) => ["v2-assistant-reference-task", id];
const pathFor = (id: string) => taskOrigin + "/" + encodeURIComponent(id);
const taskIdPattern = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const referencePattern = /^[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+@[1-9][0-9]{0,9}$/;
const maxReferenceLength = 202;
const maxExactNumber = 0xffff_ffff;
const runningPollMs = 1500;
const visibleTaskRecheckMs = 20_000;
const dateTime = new Intl.DateTimeFormat("zh-CN", { timeZone: "Asia/Shanghai", dateStyle: "medium", timeStyle: "short" });
const messages: Record<number, string> = {
  400: "请核对发行序号、知识引用及任务编号。",
  401: "会话已过期，请重新登录后打开任务。",
  403: "当前账号无权访问此任务或其参考资料。",
  404: "未找到当前账号的此项任务。",
  409: "任务或参考资料已变化。请读取最新状态。",
  429: "请求较多，请稍后再试。",
  503: "任务服务暂不可用。请重新读取状态，再决定是否继续。",
};
const failures: Record<string, string> = {
  V2_TASK_ATTEMPTS_EXHAUSTED: "当前步骤已用完三次领取额度。",
  V2_TASK_EVIDENCE_MISSING: "当前发行没有可用的精确资料或有向关系。",
  V2_TASK_FORBIDDEN: "当前无法读取该步骤所需资料。",
  V2_TASK_SOURCE_CHANGED: "参考资料已变化，请核对精确引用。",
  V2_TASK_UNAVAILABLE: "当前步骤暂时失败，可按任务状态重试。",
};
const statusLabels = {
  READY: { text: "待执行", type: "processing" },
  RUNNING: { text: "执行中", type: "processing" },
  PAUSED: { text: "已暂停", type: "warning" },
  COMPLETED: { text: "已完成", type: "success" },
  CANCELLED: { text: "已取消", type: "default" },
  FAILED: { text: "步骤失败", type: "error" },
  EXPIRED: { text: "已到期", type: "default" },
} as const;
const toolLabels = {
  read_reference_version: "读取精确知识",
  read_reference_path: "核对有向关系",
};
type TaskStatus = keyof typeof statusLabels;
type ToolName = keyof typeof toolLabels;
type Action = "advance" | "pause" | "resume" | "cancel";

interface Capabilities { create: boolean; run: boolean; cancel: boolean }
interface TaskDraft { sequence: number; source: string; target?: string }
interface TaskStep { index: number; tool: ToolName; references: string[] }
interface TaskReceipt { index: number; tool: ToolName; resultCount: number; recordedAt: string }
interface TaskView {
  id: string;
  sequence: number;
  revision: number;
  status: TaskStatus;
  nextStep: number;
  attempts: number;
  recoverable: boolean;
  failureCode?: string;
  steps: TaskStep[];
  receipts: TaskReceipt[];
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  try {
    const result = await fetch(web + path, { credentials: "same-origin", cache: "no-store", ...init });
    if (!result.ok) {
      const body = await result.json().catch(() => ({}));
      const code = typeof body?.code === "string" ? body.code : "V2_TASK_REQUEST_FAILED";
      throw new ApiProblem(result.status, code, failures[code] || messages[result.status] || messages[503]);
    }
    return result.status === 204 ? undefined as T : await result.json();
  } catch (error) {
    if (error instanceof ApiProblem || init?.signal?.aborted) throw error;
    throw new ApiProblem(503, "V2_TASK_UNAVAILABLE", messages[503]);
  }
}

async function mutate<T>(path: string, method: "PUT" | "POST", body?: TaskDraft) {
  const csrf = await request<{ headerName: string; csrfToken: string }>("/session");
  const headers = { [csrf.headerName]: csrf.csrfToken, ...(body ? { "Content-Type": "application/json" } : {}) };
  return request<T>(path, { method, headers, body: body && JSON.stringify(body) });
}

function exactReference(value: string) {
  return value.length <= maxReferenceLength && referencePattern.test(value)
    && Number(value.slice(value.lastIndexOf("@") + 1)) <= maxExactNumber;
}

function validateReference(required: boolean) {
  return (_: unknown, input?: string) => {
    const value = input?.trim() ?? "";
    return (!value && !required) || exactReference(value) ? Promise.resolve() :
      Promise.reject(new Error("请填写知识编号@版本，例如 module.example@1。"));
  };
}

function StepPlan({ task }: { task: TaskView }) {
  return <ol>
    {task.steps.map((step) => {
      const receipt = task.receipts.find(({ index }) => index === step.index);
      const current = task.nextStep === step.index;
      const outcome = receipt ? "已核验" : current && task.status === "FAILED" ? "失败" :
        current && task.status === "RUNNING" ? "执行中" : "待执行";
      return <li key={step.index}>
        <Typography.Text strong>{toolLabels[step.tool]}</Typography.Text>{" "}
        <Tag color={receipt ? "success" : current && task.status === "FAILED" ? "error" : "default"}>{outcome}</Tag>
        <Flex vertical gap="small">
          {step.references.map((reference, index) => {
            const separator = reference.lastIndexOf("@");
            const id = reference.slice(0, separator);
            const version = Number(reference.slice(separator + 1));
            return <Typography.Text key={reference} style={{ overflowWrap: "anywhere" }}>
              {step.tool === "read_reference_path" ? (index === 0 ? "起点 " : "终点 ") : ""}
              <Link to={refLink({ id, version }, task.sequence)}>{reference}</Link>
            </Typography.Text>;
          })}
          {receipt && <Typography.Text type="secondary">
            {step.tool === "read_reference_path" ? `${receipt.resultCount} 条有向关系` : `${receipt.resultCount} 条精确知识`}
            {" · "}{dateTime.format(new Date(receipt.recordedAt))}（北京时间）
          </Typography.Text>}
        </Flex>
      </li>;
    })}
  </ol>;
}

/** 入口只在 Assistant 按当前浏览器凭据确认能力后出现。 */
export function V2AssistantReferenceTasks() {
  const [params, setParams] = useSearchParams();
  const selected = params.get(referenceTaskQueryParameter) ?? "";
  const taskId = taskIdPattern.test(selected) ? selected : "";
  const [open, setOpen] = useState(false);
  const [lookup, setLookup] = useState<string>();
  const [lookupError, setLookupError] = useState("");
  const panelOpen = open || Boolean(selected);
  const feedbackId = useId();
  const [form] = Form.useForm<TaskDraft>();
  const queryClient = useQueryClient();
  const attempted = useRef<{ id: string; plan: string }>(undefined);

  const capability = useQuery<Capabilities, ApiProblem>({
    queryKey: ["v2-assistant-reference-task-capabilities"], gcTime: 0, staleTime: 0, retry: false,
    queryFn: ({ signal }) => request(taskOrigin + "/capabilities", { signal }),
  });
  const caps = capability.isSuccess ? capability.data : undefined;
  const head = useQuery<{ sequence: number }, ApiProblem>({
    queryKey: ["v2-assistant-reference-task-release"], enabled: Boolean(caps?.create && panelOpen), gcTime: 0, retry: false,
    queryFn: ({ signal }) => request(releaseHead, { signal }),
  });
  useEffect(() => {
    if (head.data?.sequence && panelOpen && !form.isFieldTouched("sequence")) {
      form.setFieldValue("sequence", head.data.sequence);
    }
  }, [form, head.data?.sequence, panelOpen]);

  const changeSelection = (id: string) => setParams((current) => {
    const next = new URLSearchParams(current);
    if (id) next.set(referenceTaskQueryParameter, id);
    else next.delete(referenceTaskQueryParameter);
    return next;
  });
  const refresh = (id: string) => queryClient.invalidateQueries({ queryKey: taskKey(id), exact: true });
  const create = useMutation({
    gcTime: 0,
    mutationFn: async (values: TaskDraft) => {
      const draft = { sequence: values.sequence, source: values.source.trim(), target: values.target?.trim() || undefined };
      const plan = JSON.stringify(draft);
      const id = attempted.current?.plan === plan ? attempted.current.id : crypto.randomUUID();
      attempted.current = { id, plan };
      await mutate<void>(pathFor(id), "PUT", draft);
      return id;
    },
    onSuccess: (id) => {
      attempted.current = undefined;
      changeSelection(id);
      setLookup(undefined);
      form.resetFields();
      form.setFieldValue("sequence", head.data?.sequence);
      create.reset();
    },
  });
  const advance = useMutation({
    gcTime: 0,
    mutationFn: async ({ id, revision }: { id: string; revision: number }) => {
      await mutate<void>(pathFor(id) + `/commands/advance?expectedRevision=${revision}`, "POST");
    },
    onSettled: (_result, _failure, { id }) => refresh(id),
  });
  const control = useMutation({
    gcTime: 0,
    mutationFn: async ({ id, action, revision }: { id: string; action: Exclude<Action, "advance">; revision?: number }) => {
      const suffix = action === "cancel" ? "" : `?expectedRevision=${revision}`;
      await mutate<void>(pathFor(id) + `/commands/${action}` + suffix, "POST");
    },
    onSettled: (_result, _failure, { id }) => refresh(id),
  });
  const detail = useQuery<TaskView, ApiProblem>({
    queryKey: taskKey(taskId), enabled: Boolean(caps && taskId && panelOpen), staleTime: 0, gcTime: 0, retry: false,
    queryFn: ({ signal }) => request(pathFor(taskId), { signal }),
    refetchInterval: (query) => {
      if (!panelOpen || query.state.error) return false;
      return advance.isPending || query.state.data?.status === "RUNNING" ? runningPollMs : visibleTaskRecheckMs;
    },
  });

  if (!caps) return null;
  const view = detail.isSuccess ? detail.data : undefined;
  const status = view && statusLabels[view.status];
  const canAdvance = Boolean(caps.run && view && (view.status === "READY" || view.recoverable));
  const canPause = Boolean(caps.run && view && (view.status === "READY" || view.status === "RUNNING"));
  const canResume = Boolean(caps.run && view?.status === "PAUSED");
  const canCancel = Boolean(caps.cancel && (view ? !["COMPLETED", "CANCELLED", "EXPIRED"].includes(view.status) :
    detail.error?.status === 403 || detail.error?.code === "V2_TASK_SOURCE_CHANGED"));
  const commandError = (control.variables?.id === taskId && control.error) ||
    (advance.variables?.id === taskId && advance.error);
  const cancelled = control.isSuccess && control.variables.action === "cancel" && control.variables.id === taskId;
  function lookupTask() {
    const candidate = (lookup ?? selected).trim().toLowerCase();
    if (!taskIdPattern.test(candidate)) {
      setLookupError("请输入有效的任务编号。");
      return;
    }
    setLookupError("");
    setLookup(undefined);
    advance.reset();
    control.reset();
    if (candidate === taskId) void detail.refetch();
    else changeSelection(candidate);
  }

  return <>
    <Button onClick={() => setOpen(true)}>参考任务</Button>
    <Drawer title="参考任务" open={panelOpen} size="large" styles={{ wrapper: { maxWidth: "100vw" } }}
      onClose={() => { setOpen(false); setLookup(selected || lookup); if (selected) changeSelection(""); }}>
      <Flex vertical gap="large">
        <Typography.Paragraph>
          逐步核验同一发行的精确知识和有向关系。每次由你推进一个只读步骤。
        </Typography.Paragraph>
        {!caps.run && <Alert type="info" showIcon message="当前账号没有任务步骤执行权限。" />}
        {selected && !taskId && <Alert type="error" message="链接中的任务编号无效。" showIcon />}
        {taskId && detail.isPending && <LoadingState message="正在读取参考任务…" />}
        {detail.error && <Alert type="error" message={detail.error.message} showIcon />}
        {view && status && <section aria-labelledby={feedbackId}>
          <Flex vertical gap="small">
            <Typography.Title id={feedbackId} level={4}>任务计划</Typography.Title>
            <Flex wrap gap="small" align="center">
              <Tag color={status.type}>{status.text}</Tag>
              <Typography.Text>发行 R{view.sequence}</Typography.Text>
              <Typography.Text type="secondary">已核验 {view.receipts.length}／{view.steps.length} 步</Typography.Text>
            </Flex>
            <Typography.Text copyable style={{ overflowWrap: "anywhere" }}>{view.id}</Typography.Text>
            {view.failureCode && <Alert type="warning" message={failures[view.failureCode] || messages[503]} showIcon />}
            {view.recoverable && view.status === "RUNNING" && <Alert type="info" message="上次领取已到期，可以继续当前步骤。" showIcon />}
            <StepPlan task={view} />
          </Flex>
        </section>}
        {commandError && <Alert type="error" message={commandError.message} showIcon />}
        {cancelled && <Alert type="success" message="已收到取消回执。" showIcon />}
        {taskId && <Flex wrap gap="small">
          {canAdvance && view && <Button type="primary" loading={advance.isPending}
            disabled={control.isPending} onClick={() => { control.reset(); advance.mutate({ id: view.id, revision: view.revision }); }}>
            {view.recoverable ? "继续当前步骤" : "执行下一步"}
          </Button>}
          {canPause && view && <Button loading={control.isPending && control.variables.action === "pause"}
            disabled={control.isPending} onClick={() => control.mutate({ id: taskId, action: "pause", revision: view.revision })}>
            暂停任务
          </Button>}
          {canResume && view && <Button loading={control.isPending && control.variables.action === "resume"}
            disabled={control.isPending} onClick={() => control.mutate({ id: taskId, action: "resume", revision: view.revision })}>
            恢复任务
          </Button>}
          {canCancel && !cancelled && <Popconfirm title="取消此任务？" description="取消后此任务将结束。"
            okText="取消任务" cancelText="返回" onConfirm={() => control.mutateAsync({ id: taskId, action: "cancel" }).catch(() => {})}>
            <Button danger disabled={control.isPending}>取消任务</Button>
          </Popconfirm>}
          <Button disabled={detail.isFetching} onClick={() => void detail.refetch()}>刷新状态</Button>
        </Flex>}
        {caps.create && <section aria-label="创建参考任务">
          <Typography.Title level={4}>创建任务</Typography.Title>
          <Form form={form} name="reference-task-create" layout="vertical" onFinish={(values: TaskDraft) => create.mutate(values)}>
            <Form.Item name="sequence" label="参考发行序号" rules={[{ required: true, type: "number", min: 1,
              max: maxExactNumber, message: "请输入有效的发行序号。" }]}>
              <InputNumber min={1} max={maxExactNumber} precision={0} placeholder="发行序号" />
            </Form.Item>
            <Form.Item name="source" label="起点知识引用" rules={[{ validator: validateReference(true) }]}>
              <Input placeholder="知识编号@版本" maxLength={maxReferenceLength} />
            </Form.Item>
            <Form.Item name="target" label="终点知识引用（选填）" dependencies={["source"]} extra="填写终点后，计划会核对从起点到终点的关系。"
              rules={[{ validator: validateReference(false) }, ({ getFieldValue }) => ({
                validator: (_, value?: string) => value?.trim() && value.trim() === getFieldValue("source")?.trim()
                  ? Promise.reject(new Error("请选择不同的起点和终点。")) : Promise.resolve(),
              })]}>
              <Input placeholder="知识编号@版本" maxLength={maxReferenceLength} />
            </Form.Item>
            {create.error && <Alert type="error" message={create.error.message} showIcon />}
            <Button type="primary" htmlType="submit" loading={create.isPending}>创建参考任务</Button>
          </Form>
        </section>}
        <section aria-label="查找参考任务">
          <Typography.Title level={4}>查看任务</Typography.Title>
          <Form name="reference-task-lookup" layout="vertical" onFinish={lookupTask}>
            <Form.Item label="任务编号" htmlFor="reference-task-number" validateStatus={lookupError ? "error" : undefined}
              help={lookupError || undefined}>
              <Input id="reference-task-number" value={lookup ?? selected}
                onChange={(event) => { setLookup(event.target.value); setLookupError(""); }} />
            </Form.Item>
            <Button htmlType="submit">读取任务</Button>
          </Form>
        </section>
      </Flex>
    </Drawer>
  </>;
}
