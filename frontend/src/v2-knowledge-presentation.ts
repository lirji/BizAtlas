export type KnowledgePanel = {
  key: string;
  title: string;
  icon: string;
  fields: string[];
  layout?: "steps" | "decision" | "definition" | "model" | "check" | "case";
};

// 键沿用知识卡 Schema 与 Java 阅读回执。缺少结构化数据时仍展示可读原文。
const fieldLabels: Record<string, string> = {
  level: "能力层级",
  outcome: "业务结果",
  boundary: "职责边界",
  actorTrigger: "角色与触发条件",
  path: "处理过程",
  inputs: "操作前准备",
  behavior: "系统处理",
  condition: "适用条件",
  decision: "判断与处理",
  counterexample: "反例与边界",
  startEnd: "流程起止",
  steps: "执行步骤",
  branches: "异常与补偿",
  task: "核心任务",
  navigation: "菜单路径",
  layout: "页面布局",
  elements: "关键字段与页面元素",
  actions: "操作与反馈",
  states: "状态说明",
  permissions: "权限说明",
  population: "统计对象",
  calculation: "计算方式",
  exclusions: "排除条件与限制",
  entities: "核心业务对象",
  identity: "对象识别方式",
  invariants: "业务约束",
  subjects: "角色与数据范围",
  policy: "允许的操作与条件",
  denials: "拒绝与例外处理",
  fit: "适用条件",
  mechanism: "实现思路",
  tradeoff: "代价与取舍",
  setup: "验收准备",
  action: "验收操作",
  assertions: "预期结果与检查项",
  context: "案例背景与问题",
  observation: "处理与观察",
  limits: "适用限制",
  // 兼容早期发行及作者工作流已使用的扩展字段。
  title: "标题",
  summary: "摘要",
  scope: "适用范围",
  definition: "定义",
  boundaries: "职责边界",
  value: "业务价值",
  description: "说明",
  goal: "目标",
  trigger: "触发条件",
  result: "结果",
  preconditions: "前置条件",
  outputs: "输出",
  exceptions: "异常处理",
  rationale: "决策依据",
  formula: "公式",
  unit: "单位",
  rule: "规则",
  procedure: "处理步骤",
  purpose: "用途",
  example: "示例",
  checks: "检查项",
  actor: "业务参与方",
  responsibility: "责任",
  explanation: "解读",
  roles: "角色",
  interaction: "交互",
  fields: "字段",
  flow: "流程",
  metric: "指标",
};

const panelsByType: Record<string, KnowledgePanel[]> = {
  CAPABILITY: [
    { key: "overview", title: "能力目标与边界", icon: "box", fields: ["outcome", "boundary", "level"], layout: "definition" },
  ],
  SCENARIO: [
    { key: "overview", title: "场景与处理路径", icon: "people", fields: ["actorTrigger", "path", "outcome"], layout: "steps" },
  ],
  FUNCTION: [
    { key: "overview", title: "功能操作与结果", icon: "list", fields: ["inputs", "behavior", "outcome"], layout: "steps" },
  ],
  RULE: [
    { key: "overview", title: "业务判断与边界", icon: "branch", fields: ["condition", "decision", "counterexample"], layout: "decision" },
  ],
  FLOW: [
    { key: "overview", title: "流程与协作", icon: "branch", fields: ["startEnd", "steps", "branches"], layout: "steps" },
  ],
  UX_PATTERN: [
    { key: "business", title: "业务说明", icon: "book", fields: ["task", "value", "example"] },
    { key: "design", title: "页面设计", icon: "layout", fields: ["layout", "elements"] },
    { key: "workflow", title: "状态与流程", icon: "branch", fields: ["states", "actions"] },
    { key: "access", title: "权限与导航", icon: "lock", fields: ["navigation", "permissions"] },
  ],
  METRIC: [
    { key: "overview", title: "指标定义与口径", icon: "chart", fields: ["calculation", "formula", "unit", "population", "exclusions"], layout: "definition" },
  ],
  DOMAIN_MODEL: [
    { key: "overview", title: "业务对象与约束", icon: "box", fields: ["entities", "identity", "invariants"], layout: "model" },
  ],
  ACCESS_PATTERN: [
    { key: "overview", title: "角色与授权", icon: "lock", fields: ["subjects", "policy", "denials"], layout: "decision" },
  ],
  TECHNIQUE: [
    { key: "overview", title: "方案与取舍", icon: "code", fields: ["fit", "mechanism", "tradeoff"], layout: "definition" },
  ],
  CHECK: [
    { key: "overview", title: "验收检查", icon: "list", fields: ["setup", "action", "assertions"], layout: "check" },
  ],
  CASE: [
    { key: "overview", title: "案例过程与观察", icon: "book", fields: ["context", "observation", "limits"], layout: "case" },
  ],
};

const fallbackPanels: KnowledgePanel[] = [{ key: "overview", title: "知识正文", icon: "book", fields: [] }];

export function knowledgePanels(type: string): KnowledgePanel[] {
  return Object.hasOwn(panelsByType, type) ? panelsByType[type] : fallbackPanels;
}

export function knowledgeFieldLabel(key: string): string {
  return Object.hasOwn(fieldLabels, key) ? fieldLabels[key] : "补充说明";
}
