import { useState } from "react";
import { Button } from "antd";
import { useQuery } from "@tanstack/react-query";
import { Feedback, LoadingState, TableScroll } from "./components/presentation";

interface Budget {
  provider: string;
  task: string;
  expiresAt: string;
  dayRequestLimit: number;
  totalRequestLimit: number;
  dayUsdLimit: number;
  totalUsdLimit: number;
  reserved: { dayCalls: number; totalCalls: number; dayUsd: number; totalUsd: number } | null;
}
interface Overview {
  model: {
    externalEnabled: boolean;
    providers: { provider: string; model: string | null; credentialConfigured: boolean; approvedTasks: string[] }[];
    routes: { task: string; provider: string | null }[];
    budgets: Budget[];
  };
  promptVersions: string[];
  readTools: string[];
  processTokens: { model: string; direction: string; tokens: number }[];
  processEstimatedCost: { model: string; currency: string; amount: number }[];
}

const taskNames: Record<string, string> = {
  answer: "业务问答", "complex-answer": "复杂问答", "product-design": "产品设计", "system-planning": "系统规划",
  "tool-selection": "工具选择", "production-candidate": "知识候选稿", "reference-classification": "参考任务分类",
  "graph-explanation": "关系解释",
};
const providerNames: Record<string, string> = { openai: "OpenAI", deepseek: "DeepSeek" };
const taskName = (value: string) => taskNames[value] ?? value;
const providerName = (value: string) => providerNames[value] ?? value;
const money = new Intl.NumberFormat("zh", { style: "currency", currency: "USD", maximumFractionDigits: 6 });

export function V2ModelAdministration() {
  const [expanded, setExpanded] = useState(false);
  const overview = useQuery<Overview>({
    queryKey: ["v2-model-administration"], enabled: expanded, gcTime: 0, retry: false,
    queryFn: async ({ signal }) => {
      const response = await fetch("/api/v2/web/assistant/reference/model-administration", { cache: "no-store", signal });
      if (!response.ok) throw new Error("AI 管理信息暂时不可用。");
      return response.json();
    },
  });
  return <section className="workspace-panel">
    <Button aria-expanded={expanded} aria-controls="v2-model-administration"
      onClick={() => setExpanded(!expanded)}>AI 管理中心</Button>
    {expanded && <div id="v2-model-administration" className="workspace-stack">
      {overview.isPending && <LoadingState message="正在读取模型治理配置…" />}
      {overview.error && <Feedback error message={overview.error.message}>
        <Button onClick={() => void overview.refetch()}>重新读取</Button>
      </Feedback>}
      {overview.data && <ModelOverview data={overview.data} />}
    </div>}
  </section>;
}

function ModelOverview({ data }: { data: Overview }) {
  return <>
    <div>
      <h3>模型与任务路由</h3>
      <p>{data.model.externalEnabled ? "外部调用开关已启用，发送时仍检查授权和额度。" : "外部调用已关闭。"}</p>
      <TableScroll label="模型供应商">
        <table><thead><tr><th>供应商</th><th>已登记模型</th><th>凭据状态</th><th>已批准任务</th></tr></thead>
          <tbody>{data.model.providers.map((item) => <tr key={item.provider}>
            <td>{providerName(item.provider)}</td><td>{item.model || "待登记"}</td>
            <td>{item.credentialConfigured ? "已注入" : "未配置"}</td>
            <td>{item.approvedTasks.map(taskName).join("、") || "暂无有效批准"}</td>
          </tr>)}</tbody>
        </table>
      </TableScroll>
      <ul>{data.model.routes.map((item) => <li key={item.task}>
        {taskName(item.task)} · {item.provider ? providerName(item.provider) : "本地取证"}
      </li>)}</ul>
    </div>
    <div>
      <h3>额度与用量</h3>
      {data.model.budgets.length ? <ul>{data.model.budgets.map((item) => <li key={`${item.provider}:${item.task}:${item.expiresAt}`}>
        {providerName(item.provider)} · {taskName(item.task)} · 截止 {new Date(item.expiresAt).toLocaleString()}
        <ul>
          <li>今日已预占 {item.reserved ? `${item.reserved.dayCalls} 次，${money.format(item.reserved.dayUsd)}` : "待核对"}，每日上限 {item.dayRequestLimit} 次、{money.format(item.dayUsdLimit)}（UTC）</li>
          <li>累计已预占 {item.reserved ? `${item.reserved.totalCalls} 次，${money.format(item.reserved.totalUsd)}` : "待核对"}，批准总额 {item.totalRequestLimit} 次、{money.format(item.totalUsdLimit)}</li>
        </ul>
      </li>)}</ul> : <p>当前没有生效的费用额度。</p>}
      {data.processTokens.length ? <ul>{data.processTokens.map((usage) => <li key={`${usage.model}:${usage.direction}`}>
        {usage.model} · {usage.direction === "input" ? "输入" : "输出"} {usage.tokens.toLocaleString()} Token
      </li>)}</ul> : <p>当前进程尚无供应商用量回执。</p>}
      {data.processEstimatedCost.map((estimate) => <p key={`${estimate.model}:${estimate.currency}`}>
        {estimate.model} · 当前进程估算 {money.format(estimate.amount)}
      </p>)}
    </div>
    <div>
      <h3>提示词版本与只读工具</h3>
      <p>{data.promptVersions.join("、")}</p>
      <p>{data.readTools.join("、")}</p>
    </div>
  </>;
}
