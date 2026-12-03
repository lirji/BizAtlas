import { Alert, Form, Input, Select } from "antd";

export const planningDecisions = [
  { value: "REQUIRED", label: "必选" }, { value: "RECOMMENDED", label: "推荐" },
  { value: "OPTIONAL", label: "可选" }, { value: "UNCONFIRMED", label: "待确认" },
] as const;
export const planningDecisionLabels = Object.fromEntries(planningDecisions.map(({ value, label }) => [value, label]));

type Decision = typeof planningDecisions[number]["value"];
export interface PlanningChoice { topic: string; module: string; decision: Decision }
export interface PlanningBrief {
  goal: string; background?: string; industry?: string; mode?: string; terminal?: string; role?: string; systems: PlanningChoice[];
}
export interface PlanningFormValues extends Omit<PlanningBrief, "systems"> {
  title?: string; selected?: string[]; decisions?: Record<string, Decision>;
}
interface SystemOption { value: string; label: string }

export function planningBrief({ title: _title, selected, decisions, ...context }: PlanningFormValues): PlanningBrief {
  return { ...context, systems: (selected || []).map((key) => ({
    module: key, topic: key.split(".")[1], decision: decisions?.[key] || "UNCONFIRMED",
  })) };
}

export function planningIdempotencyKey(previous: { payload: string; key: string } | undefined, payload: object) {
  const body = JSON.stringify(payload);
  return previous?.payload === body ? previous : { payload: body, key: crypto.randomUUID() };
}

export function PlanningContextFields({ creating }: { creating: boolean }) {
  return <>
    {creating && <Form.Item name="title" label="项目名称" rules={[{ required: true, whitespace: true }]}>
      <Input maxLength={240} />
    </Form.Item>}
    <Form.Item name="goal" label="建设目标" rules={[{ required: true, whitespace: true }]}>
      <Input.TextArea maxLength={1600} rows={3} />
    </Form.Item>
    <Form.Item name="background" label="业务背景"><Input.TextArea maxLength={1600} rows={2} /></Form.Item>
    <div className="workspace-columns">
      <Form.Item name="industry" label="行业"><Input maxLength={100} /></Form.Item>
      <Form.Item name="mode" label="业务模式"><Input maxLength={100} /></Form.Item>
      <Form.Item name="terminal" label="应用终端"><Input maxLength={100} /></Form.Item>
      <Form.Item name="role" label="主要角色"><Input maxLength={100} /></Form.Item>
    </div>
  </>;
}

export function PlanningSystemFields({ selected, systems, unavailable, loading = false, help = "最多选择 12 项。" }: {
  selected: string[]; systems: SystemOption[]; unavailable: string[]; loading?: boolean; help?: string;
}) {
  return <>
    <Form.Item name="selected" label="业务系统" help={help}>
      <Select mode="multiple" maxCount={12} showSearch optionFilterProp="label" loading={loading}
        options={[...systems, ...unavailable.map((value) => ({ value, label: "不可用 · " + value }))]} />
    </Form.Item>
    {unavailable.length > 0 && <Alert type="warning" title="部分已选系统当前不可读，请移除后再保存。" />}
    {selected.map((module) => <Form.Item key={module} name={["decisions", module]} initialValue="UNCONFIRMED"
      label={"选型决定 · " + (systems.find(({ value }) => value === module)?.label || module)}>
      <Select options={planningDecisions.map((item) => ({ ...item }))} />
    </Form.Item>)}
  </>;
}
