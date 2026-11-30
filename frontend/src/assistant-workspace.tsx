import { useState } from "react";
import { Alert, Button, Checkbox, Form, Input, Select, Space } from "antd";
import { useMutation } from "@tanstack/react-query";
import { Link } from "react-router";
import { mutateApi, refLink, useRead } from "./api";
import { Feedback, Load, PageHeader } from "./components/presentation";
import type { Home, Ref, Release } from "./contracts";
import { TYPE } from "./explore";
import "./styles/workspaces.css";

interface Model {
  availability: "CONFIGURED" | "DISABLED" | "INVALID_CONFIGURATION" | "EXTERNAL_DISABLED";
  provider: "OFF" | "OLLAMA" | "OPENAI_COMPATIBLE"; model: string; external: boolean;
}
interface Reference { reference: string; ref: Ref; title: string; summary: string; type: string; evidenceStatus: string }
interface Finding { kind: "COMBINATION" | "SUGGESTION" | "TO_VERIFY" | "GAP"; text: string; references: string[] }
interface Answer {
  status: "GENERATED" | "RETRIEVAL_ONLY" | "NO_MATCH"; reason?: string; release: Release;
  model?: string; knowledge: Reference[]; findings: Finding[];
  usage?: { inputTokens: number; outputTokens: number }; snapshot: number;
}
type Task = "LEARN" | "OPERATE" | "DESIGN" | "PLAN";
interface Question { task: Task; topic?: string; keywords: string; question: string }
const tasks: { value: Task; label: string }[] = [
  { value: "LEARN", label: "业务学习" }, { value: "OPERATE", label: "运营实践" },
  { value: "DESIGN", label: "产品设计" }, { value: "PLAN", label: "系统规划" },
];
const groups: { kind: Finding["kind"]; label: string }[] = [
  { kind: "COMBINATION", label: "知识组合结果" }, { kind: "SUGGESTION", label: "AI 补充建议" },
  { kind: "TO_VERIFY", label: "待领域核验的业务规则" }, { kind: "GAP", label: "当前知识缺口" },
];
const reasons: Record<string, string> = {
  DISABLED: "服务端尚未配置模型。当前可以查询可读知识。",
  INVALID_CONFIGURATION: "服务端模型配置无效，请核对接口地址、提供方和模型名称。",
  EXTERNAL_DISABLED: "当前部署的外部模型调用未获授权。",
  CONSENT_REQUIRED: "尚未确认向配置的外部模型发送本次问题与允许披露的摘要。",
  NO_EVIDENCE: "当前发行与专题没有命中的可用知识。可换更具体的关键词或调整专题。",
  MODEL_UNAVAILABLE: "当前模型连接失败，已保留本次知识检索结果。",
  MODEL_BUSY: "模型正在处理其他任务，可稍后重试。",
  MODEL_TIMEOUT: "模型响应超时，已保留本次知识检索结果。",
  MODEL_NOT_FOUND: "接口可连接，未发现所配置的模型。",
  INVALID_MODEL_RESPONSE: "模型输出未通过结构或引用校验，当前展示可核对的知识。",
};

export default function AssistantWorkspace() {
  const home = useRead<Home>("/home");
  const status = useRead<Model>("/assistant/model");
  return <div className="workspace-stack">
    <PageHeader title="AI 业务助手" description="用 BizAtlas 的可读发行分析业务问题，并沿精确知识引用继续研究。" />
    <Load state={home}>{(catalog) => <Load state={status}>{(model) =>
      <AssistantForm catalog={catalog} model={model} />}</Load>}</Load>
  </div>;
}

function AssistantForm({ catalog, model }: { catalog: Home; model: Model }) {
  const [consent, setConsent] = useState(false);
  const [form] = Form.useForm<Question>();
  const probe = useMutation({
    mutationFn: () => mutateApi<{ reachable: boolean; reason?: string }>("/assistant/model/check", "POST", { allowExternal: consent }),
  });
  const answer = useMutation({
    mutationFn: (values: Question) => {
      const quoted = new URLSearchParams({ q: values.keywords.trim(), release: String(catalog.release!.sequence),
        ...(values.topic ? { topic: values.topic } : {}) });
      return mutateApi<Answer>("/assistant/answers?" + quoted, "POST", {
        task: values.task, question: values.question, allowExternal: consent,
      });
    },
    onSettled: () => setConsent(false),
  });
  if (!catalog.release) return <Feedback message="当前知识空间暂无可读发行。" />;

  return <>
    <section className="workspace-panel">
      <details open={model.availability !== "CONFIGURED" || undefined}>
        <summary>模型配置与连接</summary>
        <p>{model.availability === "CONFIGURED"
          ? `${model.external ? "外部模型" : "本地模型"} · ${model.model}`
          : reasons[model.availability]}</p>
        {model.external && model.availability === "CONFIGURED" && <p>经确认后，发送本次问题与允许披露的公开产品候选摘要。</p>}
        {model.availability !== "CONFIGURED" && <p>在服务端设置 <code>BIZATLAS_AI_PROVIDER</code>、
          <code>BIZATLAS_AI_BASE_URL</code> 和 <code>BIZATLAS_AI_MODEL</code>，然后重启应用。需要密钥时在服务端注入。</p>}
        <Space wrap>
          <Button disabled={model.availability !== "CONFIGURED" || (model.external && !consent)}
            loading={probe.isPending} onClick={() => probe.mutate()}>检查模型连接</Button>
          {probe.data && <span role="status">{probe.data.reachable ? "模型连接正常" : reasons[probe.data.reason || "MODEL_UNAVAILABLE"]}</span>}
          {probe.error && <span role="alert">{probe.error.message}</span>}
        </Space>
      </details>
      {model.external && model.availability === "CONFIGURED" && <Checkbox checked={consent}
        onChange={(event) => setConsent(event.target.checked)}>本次允许向配置的外部模型发送上述信息</Checkbox>}
    </section>
    <section className="workspace-panel">
      <h2>提交业务问题</h2>
      <Form form={form} layout="vertical" initialValues={{ task: "LEARN" }} onFinish={(values) => answer.mutate(values)}>
        <div className="workspace-columns">
          <Form.Item label="分析任务" name="task" rules={[{ required: true }]}><Select options={tasks} /></Form.Item>
          <Form.Item label="知识专题" name="topic"><Select placeholder="全部可读专题" allowClear
            options={catalog.topics.map((topic) => ({ value: topic.key, label: topic.title }))} /></Form.Item>
        </div>
        <Form.Item label="业务关键词" name="keywords" rules={[{ required: true, whitespace: true }]}>
          <Input maxLength={200} placeholder="例如 优惠券、销售线索、结算漏斗" />
        </Form.Item>
        <Form.Item label="业务问题" name="question" rules={[{ required: true, whitespace: true }]}>
          <Input.TextArea maxLength={1600} showCount rows={4} placeholder="描述你想了解的业务、角色和需要解决的问题" />
        </Form.Item>
        <Space wrap>
          <Button type="primary" htmlType="submit" loading={answer.isPending}>
            {model.availability === "CONFIGURED" ? "分析业务问题" : "检索业务知识"}
          </Button>
          <span>探索发行 #{catalog.release.sequence}</span>
        </Space>
      </Form>
      {answer.isPending && <p role="status">正在检索知识并等待模型回应</p>}
      {answer.error && <Alert showIcon type="error" title={answer.error.message} />}
    </section>
    {answer.data && <AnswerView answer={answer.data} />}
  </>;
}

function AnswerView({ answer }: { answer: Answer }) {
  const byReference = new Map(answer.knowledge.map((item) => [item.reference, item]));
  const download = useMutation({
    mutationFn: () => mutateApi("/assistant/exports?" + new URLSearchParams({ release: String(answer.release.sequence), workspace: answer.release.workspace }), "POST", {
      snapshot: answer.snapshot, refs: answer.knowledge.map((item) => item.ref),
    }),
    onSuccess: () => {
      const lines = ["# BizAtlas 业务分析 · 探索候选", "", `探索发行 #${answer.release.sequence}`, "", "## 知识库已有内容", "",
        ...answer.knowledge.map((item) => `- ${item.title}（${item.ref.id}@${item.ref.version}）\n  ${item.summary}`)];
      for (const group of groups) {
        const items = answer.findings.filter((item) => item.kind === group.kind);
        if (items.length) lines.push("", "## " + group.label, "", ...items.map((item) => "- " + item.text + " " +
          item.references.map((key) => {
            const ref = byReference.get(key)?.ref;
            return ref ? `[${ref.id}@${ref.version}](${location.origin}${refLink(ref, answer.release.sequence)})` : "";
          }).join(" ")));
      }
      const href = URL.createObjectURL(new Blob([lines.join("\n")], { type: "text/markdown;charset=utf-8" }));
      const link = document.createElement("a");
      link.href = href;
      link.download = `BizAtlas-业务分析-发行${answer.release.sequence}.md`;
      link.click();
      window.setTimeout(() => URL.revokeObjectURL(href), 5000);
    },
  });
  return <section className="workspace-panel">
    <PageHeader title={answer.status === "GENERATED" ? "业务分析结果" : "知识检索结果"}
      description={`探索发行 #${answer.release.sequence} · 当前内容用于研究和设计参考`}
      actions={answer.knowledge.length > 0 && <Button loading={download.isPending} onClick={() => download.mutate()}>下载 Markdown</Button>} />
    {answer.reason && <Alert showIcon type="info" title={reasons[answer.reason] || answer.reason} />}
    {download.error && <Alert showIcon type="error" title={download.error.message} />}
    {answer.model && <p>{answer.model}{answer.usage && answer.usage.inputTokens >= 0 && answer.usage.outputTokens >= 0 &&
      ` · 输入 ${answer.usage.inputTokens} Tokens · 输出 ${answer.usage.outputTokens} Tokens`}</p>}
    {answer.knowledge.length > 0 && <>
      <h2>知识库已有内容</h2>
      <ul className="workspace-list">{answer.knowledge.map((item) => <li key={item.reference}><div>
        <Link to={refLink(item.ref, answer.release.sequence)}>{item.title}</Link>
        <p>{TYPE[item.type]} · v{item.ref.version} · 有效证据待核验</p><p>{item.summary}</p>
      </div></li>)}</ul>
    </>}
    {groups.map(({ kind, label }) => {
      const items = answer.findings.filter((row) => row.kind === kind);
      return items.length > 0 && <section key={kind}>
        <h2>{label}</h2>
        <ul>{items.map((item, index) => <li className="workspace-lines" key={index}>{item.text}
          {item.references.map((key) => {
            const evidence = byReference.get(key);
            return evidence && <Link key={key} to={refLink(evidence.ref, answer.release.sequence)}> [{key}]</Link>;
          })}
        </li>)}</ul>
      </section>;
    })}
  </section>;
}
