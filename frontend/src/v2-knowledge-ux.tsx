import type { ReactNode } from "react";
import { Icon, TableScroll } from "./components/presentation";
import { firstSentence, KnowledgeSection, type ReadingFact, type ReadingPanel } from "./components/knowledge-reading";
import type { DesignExample } from "./contracts";
import { DesignPreview } from "./knowledge";
import { knowledgePanels } from "./v2-knowledge-presentation";
import type { Detail } from "./v2-reading";

type State = NonNullable<DesignExample["states"]>[number];
type Action = NonNullable<DesignExample["actions"]>[number];
type BodyField = (key: string, icon?: string, body?: ReactNode) => ReactNode;

const uxPanels = knowledgePanels("UX_PATTERN");
const uxFields = new Set(["scope", ...uxPanels.flatMap(({ fields }) => fields)]);
// 状态键是作者定义的局部标识。样板中的已确认状态组合可显示语义色，其余保持中性。
const stateTone = new Map([["unknown:等待渠道", "pending"], ["released:已经退款", "success"]]);

function StateTag({ state }: { state: State }) {
  const tone = stateTone.get(`${state.key}:${state.label}`);
  return <span className={tone ? `knowledge-reader-state ${tone}` : "knowledge-reader-state"}>{state.label}</span>;
}

function navigationPath(text?: string) {
  // 只拆分显式菜单分隔符。含路径参数或说明句的值仍作为完整正文展示。
  if (!text || /[。；;：:，！？!?\n\r]/u.test(text)) return [];
  const parts = text.split(/\s+[/／>＞→]\s+|[／＞→]/u).map((part) => part.trim());
  return parts.length > 1 && parts.every(Boolean) ? parts : [];
}

export function uxKnowledgeInfo(entry: Detail): { path: string[]; facts: ReadingFact[]; aside: ReadingFact[] } {
  const { sections, scope, designExample } = entry;
  const path = navigationPath(sections.navigation);
  const states = designExample?.states ?? [];
  const actions = designExample?.actions ?? [];
  const fields = designExample?.fields ?? [];
  const facts: ReadingFact[] = [];
  const aside: ReadingFact[] = [];
  if (scope || sections.scope) facts.push({ title: "适用范围", icon: "box", body: firstSentence(scope || sections.scope) });
  if (sections.task) facts.push({ title: "核心任务", icon: "list", body: firstSentence(sections.task) });
  if (path.length > 1) facts.push({ title: "所属菜单", icon: "layout", body: path.at(-2) });
  if (states.length) facts.push({
    title: "关键状态", icon: "branch",
    body: <span className="knowledge-reader-states">{states.map((state) => <StateTag key={state.key} state={state} />)}</span>,
  });
  if (sections.permissions) facts.push({ title: "访问权限", icon: "lock", body: firstSentence(sections.permissions) });
  if (path.length) aside.push({ title: "业务归属", icon: "box", body: <p>{path[0]}</p> });
  if (fields.length) aside.push({
    title: "页面关注对象", icon: "list",
    body: <ul>{fields.map(({ key, label }) => <li key={key}>{label}</li>)}</ul>,
  });
  if (actions.length) aside.push({
    title: "主要操作", icon: "branch",
    body: <ul>{actions.map(({ key, label }) => <li key={key}>{label}</li>)}</ul>,
  });
  return { path, facts, aside };
}

function UseScenarios({ actions }: { actions: Action[] }) {
  const scenarios = actions.filter(({ precondition, onSuccess }) => precondition || onSuccess);
  if (!scenarios.length) return null;
  return <KnowledgeSection title="典型使用场景" icon="people">
    <ul className="knowledge-reader-scenarios">{scenarios.map(({ key, label, precondition, onSuccess }) => <li key={key}>
      <strong>{label}</strong>
      {precondition && <p>适用条件 · {precondition}</p>}
      {onSuccess && <p>完成反馈 · {onSuccess}</p>}
    </li>)}</ul>
  </KnowledgeSection>;
}

function StateTable({ states }: { states: State[] }) {
  if (!states.length) return null;
  return <KnowledgeSection title="状态与恢复方式" icon="branch">
    <TableScroll label="状态与恢复方式"><table className="workspace-table">
      <thead><tr><th scope="col">状态</th><th scope="col">业务含义</th><th scope="col">恢复方式</th></tr></thead>
      <tbody>{states.map((state) => <tr key={state.key}>
        <th scope="row"><StateTag state={state} /></th><td>{state.message}</td><td>{state.recovery || "—"}</td>
      </tr>)}</tbody>
    </table></TableScroll>
  </KnowledgeSection>;
}

function ActionTable({ actions }: { actions: Action[] }) {
  if (!actions.length) return null;
  return <KnowledgeSection title="操作条件与结果" icon="list">
    <TableScroll label="操作条件与结果"><table className="workspace-table">
      <thead><tr><th scope="col">业务操作</th><th scope="col">适用条件</th><th scope="col">完成反馈</th></tr></thead>
      <tbody>{actions.map(({ key, label, precondition, onSuccess }) => <tr key={key}>
        <th scope="row">{label}</th><td>{precondition || "—"}</td><td>{onSuccess || "—"}</td>
      </tr>)}</tbody>
    </table></TableScroll>
  </KnowledgeSection>;
}

function PermissionTable({ example }: { example?: DesignExample | null }) {
  const fieldPermissions = example?.fields?.filter(({ permission }) => Boolean(permission)) ?? [];
  const actionPermissions = example?.actions?.filter(({ permission }) => Boolean(permission)) ?? [];
  if (!fieldPermissions.length && !actionPermissions.length) return null;
  return <KnowledgeSection title="字段与操作授权" icon="lock">
    <TableScroll label="字段与操作授权"><table className="workspace-table">
      <thead><tr><th scope="col">界面对象</th><th scope="col">范围</th><th scope="col">授权要求</th></tr></thead>
      <tbody>
        {fieldPermissions.map(({ key, label, permission }) => <tr key={`field-${key}`}>
          <th scope="row">{label}</th><td>字段可见范围</td><td>{permission}</td>
        </tr>)}
        {actionPermissions.map(({ key, label, permission }) => <tr key={`action-${key}`}>
          <th scope="row">{label}</th><td>操作授权</td><td>{permission}</td>
        </tr>)}
      </tbody>
    </table></TableScroll>
  </KnowledgeSection>;
}

export function uxKnowledgePanels({ entry, media, bodyField }: {
  entry: Detail;
  media: ReactNode;
  bodyField: BodyField;
}): ReadingPanel[] {
  const { sections, scope, designExample: sample } = entry;
  const path = navigationPath(sections.navigation);
  const actions = sample?.actions ?? [];
  const states = sample?.states ?? [];
  const extras = Object.keys(sections).filter((key) => !uxFields.has(key));
  const hasMedia = Boolean(entry.researchIllustration || entry.authoredContent?.blocks?.length || entry.authoredContent?.images.length);
  const content: Record<string, ReactNode> = {
    business: <>
      {bodyField("scope", "box")}
      {bodyField("task", "list")}
      {bodyField("value")}
      {bodyField("example")}
      <UseScenarios actions={actions} />
      {extras.map((key) => <div key={key}>{bodyField(key)}</div>)}
      {!scope && !sections.scope && !sections.task && !sections.value && !sections.example && !actions.length &&
        !extras.length && <p>此版本暂无可读的业务说明。</p>}
    </>,
    design: <>
      {sample && <DesignPreview sample={sample} title={entry.title} release={entry.reference.sequence} purpose={entry.purpose} />}
      {media}
      {bodyField("layout", "layout")}
      {bodyField("elements", "list")}
      {!sample && !hasMedia && !sections.layout && !sections.elements && <p>此版本暂无可读的页面设计。</p>}
    </>,
    workflow: <>
      <StateTable states={states} />
      <ActionTable actions={actions} />
      {bodyField("states", "branch")}
      {bodyField("actions", "list")}
      {!states.length && !actions.length && !sections.states && !sections.actions && <p>此版本暂无可读的状态或操作说明。</p>}
    </>,
    access: <>
      {bodyField("navigation", "layout", path.length > 1 ? <ol className="knowledge-reader-menu-path">
        {path.map((part, index) => <li key={index}>{index > 0 && <Icon name="chevron" size={14} />}{part}</li>)}
      </ol> : undefined)}
      {bodyField("permissions", "lock")}
      <PermissionTable example={sample} />
      {!sections.navigation && !sections.permissions && !sample?.fields?.some(({ permission }) => permission) &&
        !sample?.actions?.some(({ permission }) => permission) && <p>此版本暂无可读的权限或导航说明。</p>}
    </>,
  };
  return uxPanels.map(({ key, title, icon }) => ({ key, title, icon, content: content[key] }));
}
