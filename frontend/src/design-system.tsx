import { useState } from "react";
import { Button, Drawer, Input, Modal, Pagination, Select, Table, Tabs } from "antd";
import { Link } from "react-router";
import type { Detail, Home, MapResult } from "./contracts";
import { refLink, useRead } from "./api";
import { Breadcrumb, Feedback, Load, LoadingState, PageHeader, Status } from "./components/presentation";
import { CardRows } from "./explore";
import { DesignPreview, EvidencePanel } from "./knowledge";
import { ReadingGuide } from "./knowledge-reader";
import { FlowArticle } from "./map-workspaces";
import { MenuReference } from "./menu-reference";
import "./styles/gallery.css";

const colors = [
  ["品牌主色", "color-primary"], ["选中背景", "color-primary-light"],
  ["标题", "color-text-heading"], ["正文", "color-text-primary"], ["辅助文字", "color-text-secondary"],
  ["页面背景", "color-bg-page"], ["内容表面", "color-bg-surface"], ["分隔线", "color-border"],
  ["控件边界", "color-border-control"], ["键盘焦点", "color-focus"],
  ["成功", "color-success"], ["警告", "color-warning"], ["失败", "color-danger"],
];
const v2PilotColors = [
  ["V2 主蓝", "color-atlas-primary"], ["V2 标题", "color-atlas-ink"],
  ["V2 正文", "color-atlas-text"], ["V2 辅助文字", "color-atlas-muted"],
  ["V2 页底", "color-atlas-canvas"], ["V2 分隔线", "color-atlas-line"],
];
const typography = [
  ["页面标题", "page", "业务全景地图"], ["知识标题", "article", "电商订单全生命周期"],
  ["章节标题", "section", "系统协作与处理流程"], ["模块标题", "module", "活动预算管理"],
  ["卡片标题", "card", "配置详情"], ["正文", "body", "在版本审批通过后校验活动资源。"],
  ["辅助说明", "small", "阅读版本和适用范围"], ["标签", "label", "研究候选"],
  ["指标数字", "metric", "1,248.00"],
];
const spacing = [4, 8, 12, 16, 20, 24, 32, 40, 48, 64];
const radii = [["小圆角", "sm"], ["控件", "control"], ["卡片", "card"], ["面板", "panel"]];
const templates = [
  ["知识探索首页", "/"], ["业务全景地图", "/map/marketing"],
  ["能力树", "/map/marketing?view=tree"], ["业务流程", "/map/marketing?view=flow"],
  ["系统总览", "/map/marketing?module=module.marketing.coupon"],
  ["知识详情", "/knowledge/flow.marketing.campaign-lifecycle"],
  ["产品设计中心", "/design"], ["页面设计详情", "/knowledge/ux.order.list"],
  ["搜索结果", "/search?q=活动预算"], ["管理列表", "/workbench"],
];

function token(name: string) {
  return `var(--${name})`;
}

function readToken(name: string) {
  return getComputedStyle(document.documentElement).getPropertyValue(`--${name}`).trim();
}

function VisualTokens() {
  return (
    <div className="gallery-stack">
      <section aria-labelledby="gallery-colors">
        <h2 id="gallery-colors">颜色</h2>
        <ul className="gallery-swatches">
          {colors.map(([label, name]) => (
            <li key={name}>
              <span className="gallery-swatch" style={{ backgroundColor: token(name) }} aria-hidden="true" />
              <div><strong>{label}</strong><code>{readToken(name)}</code></div>
            </li>
          ))}
        </ul>
      </section>
      <section aria-labelledby="gallery-v2-colors">
        <h2 id="gallery-v2-colors">V2 视觉样板</h2>
        <ul className="gallery-swatches">
          {v2PilotColors.map(([label, name]) => <li key={name}>
            <span className="gallery-swatch" style={{ backgroundColor: token(name) }} aria-hidden="true" />
            <div><strong>{label}</strong><code>{readToken(name)}</code></div>
          </li>)}
        </ul>
      </section>
      <section aria-labelledby="gallery-typography">
        <h2 id="gallery-typography">字体与排版</h2>
        <ul className="gallery-type">
          {typography.map(([label, role, example]) => (
            <li key={role}>
              <small>{label}</small>
              <span className={`type-${role}`}>{example}</span>
            </li>
          ))}
        </ul>
      </section>
      <section aria-labelledby="gallery-spacing">
        <h2 id="gallery-spacing">间距、圆角与边框</h2>
        <ul className="gallery-space">
          {spacing.map((size) => <li key={size}><code>{readToken(`space-${size}`)}</code><span style={{ inlineSize: token(`space-${size}`) }} /></li>)}
        </ul>
        <ul className="gallery-radii">
          {radii.map(([label, size]) => <li key={size} style={{ borderRadius: token(`radius-${size}`) }}>{label}</li>)}
        </ul>
      </section>
    </div>
  );
}

function InterfaceSamples() {
  const [overlay, setOverlay] = useState<"modal" | "drawer" | null>(null);
  const [tablePage, setTablePage] = useState(1);
  const rowsPerPage = 3;
  const firstRow = (tablePage - 1) * rowsPerPage;
  return (
    <div className="gallery-stack">
      <section>
        <h2>按钮、弹窗与抽屉</h2>
        <div className="gallery-inline">
          <Button type="primary" onClick={() => setOverlay("modal")}>打开对话框</Button>
          <Button onClick={() => setOverlay("drawer")}>打开抽屉</Button>
          <Button type="text" onClick={() => setOverlay("modal")}>文字操作</Button>
          <Button disabled>禁用状态</Button>
          <Button danger onClick={() => setOverlay("modal")}>查看危险操作示例</Button>
        </div>
        <Modal open={overlay === "modal"} title="操作确认" onCancel={() => setOverlay(null)} onOk={() => setOverlay(null)}>
          <p>展示确认、取消、键盘退出与焦点返回。</p>
        </Modal>
        <Drawer open={overlay === "drawer"} title="详情抽屉" onClose={() => setOverlay(null)}>
          <p>在探索列表中保留当前位置，侧边展示选中条目的细节。</p>
        </Drawer>
      </section>
      <section>
        <h2>标签与反馈</h2>
        <div className="chips">
          {["CANDIDATE", "DRAFT", "IN_REVIEW", "PUBLISHED", "UNASSESSED", "WITHDRAWN"].map((value) => <Status key={value} value={value} />)}
        </div>
        <div className="gallery-states">
          <LoadingState />
          <Feedback message="此范围暂无可读知识" />
          <Feedback message="读取失败，请重试" error><Button onClick={() => setOverlay("modal")}>重试示例</Button></Feedback>
        </div>
      </section>
      <section>
        <h2>表单、筛选与表格</h2>
        <div className="gallery-fields">
          <div><label htmlFor="gallery-query">知识名称</label><Input id="gallery-query" placeholder="输入关键词" allowClear /></div>
          <div><label htmlFor="gallery-release">阅读范围</label><Select id="gallery-release" defaultValue="current"
            options={[{ value: "current", label: "当前发行" }, { value: "history", label: "历史发行" }]} /></div>
          <div><label htmlFor="gallery-required">必填校验</label><Input id="gallery-required" status="error" aria-invalid="true" aria-describedby="gallery-field-hint" />
            <small id="gallery-field-hint" className="error">请输入知识名称</small></div>
        </div>
        <Table rowKey="name" size="small" pagination={false} columns={[
          { title: "排版角色", dataIndex: "name" }, { title: "Tokens", dataIndex: "role", render: (role: string) => <code>--font-size-{role}</code> },
        ]} dataSource={typography.slice(firstRow, firstRow + rowsPerPage).map(([name, role]) => ({ name, role }))} />
        <Pagination aria-label="排版角色分页" current={tablePage} total={typography.length}
          pageSize={rowsPerPage} onChange={setTablePage} showSizeChanger={false} />
      </section>
    </div>
  );
}

function KnowledgeSamples() {
  const home = useRead<Home>("/home");
  const flow = useRead<Detail>("/knowledge/flow.marketing.campaign-lifecycle");
  const ux = useRead<Detail>("/knowledge/ux.order.list");
  const module = useRead<MapResult>("/maps/membership?module=module.membership.points");
  const budget = useRead<Detail>("/knowledge/model.coupon.funding-receipt/versions/1?release=23");
  const [step, setStep] = useState(0);
  const [display, setDisplay] = useState<string | null>(null);
  return (
    <div className="gallery-stack">
      <section>
        <h2>知识卡片</h2>
        <Load state={home}>{(data) => <CardRows items={data.featured.slice(0, 2)} release={data.release?.sequence} />}</Load>
      </section>
      <section>
        <h2>流程、泳道与状态</h2>
        <Load state={flow}>{(data) => (
          <FlowArticle detail={data} spec={data.flowView} selectedIndex={step} setStep={setStep} display={display} setDisplay={setDisplay} embedded />
        )}</Load>
      </section>
      <section>
        <h2>业务页面预览</h2>
        <Load state={ux}>{(data) => data.designExample ? (
          <DesignPreview title={data.summary.title} sample={data.designExample} />
        ) : <Feedback message="此版本暂无结构化预览" />}</Load>
      </section>
      <section>
        <h2>终端菜单</h2>
        <Load state={module}>{(data) => data.module?.menus.length ? (
          <MenuReference menus={data.module.menus.slice(0, 2)} release={data.release?.sequence} />
        ) : <Feedback message="此发行暂无可读菜单模板" />}</Load>
      </section>
      <section>
        <h2>业务机制演示与原图</h2>
        <Load state={budget}>{(data) => data.reading ? (
          <ReadingGuide reading={data.reading} detail={data} />
        ) : <Feedback message="此发行暂无预算演示" />}</Load>
        <Link to="/knowledge/case.saas.hybrid-bill/1?release=38">查看 SaaS 混合计费试算</Link>
      </section>
      <Load state={flow}>{(data) => (
        <div>
          <EvidencePanel detail={data} />
          <Link to={refLink(data.summary.ref, data.release.sequence)}>阅读此精确版本</Link>
        </div>
      )}</Load>
    </div>
  );
}

export default function DesignSystem() {
  return (
    <div className="design-gallery">
      <Breadcrumb current="设计系统" />
      <PageHeader title="BizAtlas Design System" description="检视全站共用的视觉变量、交互状态和业务知识组件。" />
      <Tabs aria-label="展示内容" items={[
        { key: "tokens", label: "设计变量", children: <VisualTokens /> },
        { key: "ui", label: "基础组件", children: <InterfaceSamples /> },
        { key: "knowledge", label: "知识组件", children: <KnowledgeSamples /> },
        { key: "templates", label: "页面模板", children: (
          <ul className="gallery-template-links">
            {templates.map(([label, path]) => <li key={path}><Link className="button" to={path}>{label}</Link></li>)}
          </ul>
        ) },
      ]} />
    </div>
  );
}
