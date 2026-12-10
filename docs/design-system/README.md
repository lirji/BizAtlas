# BizAtlas Design System

BizAtlas 的界面服务于学业务、做产品和建系统。知识使用端把业务概念、步骤、页面和上下游放在首读路径，管理端优先帮助定位对象、验证条件和确认操作结果。两端共用视觉变量和控件语义。

## 从哪里开始

| 层级 | 权威实现或用法入口 |
| --- | --- |
| 设计变量 | [tokens.css](../../frontend/src/styles/tokens.css) 声明设计变量，[typography.css](../../frontend/src/styles/typography.css) 应用排版，[theme.ts](../../frontend/src/styles/theme.ts) 映射 Ant Design 主题，[Vite 配置](../../frontend/vite.config.ts) 编译响应式断点 |
| 公共组件 | Ant Design 提供交互控件，[presentation.tsx](../../frontend/src/components/presentation.tsx) 提供 BizAtlas 标题区、位置导航、状态、加载反馈和滚动表格区域 |
| 知识与可视化 | [explore.tsx](../../frontend/src/explore.tsx)、[knowledge.tsx](../../frontend/src/knowledge.tsx)、[map-workspaces.tsx](../../frontend/src/map-workspaces.tsx)、[guided-reading.tsx](../../frontend/src/guided-reading.tsx) 及 [menu-reference.tsx](../../frontend/src/menu-reference.tsx) |
| 页面模板与交互 | [页面与交互模式](页面与交互模式.md) |
| 视觉与组件 | [视觉与组件规范](视觉与组件规范.md) |
| 开发与验收 | [检查与验收](检查与验收.md) · [项目 AGENTS](../../AGENTS.md) |
| V2 分阶段升级 | [视觉样板规范](视觉与组件规范.md#v2-蓝白视觉样板) · [页面与后续阶段](页面与交互模式.md#v2-分阶段视觉升级) · [本机只读预览](检查与验收.md#v2-视觉样板预览) |

生产页面沿用业务模块的组件目录与路由。控件优先使用 Ant Design 已提供的能力。专题视图、流程图和知识预览留在掌握真实数据语义的模块里。

## 现有资产盘点

| 资产 | 采用方式 |
| --- | --- |
| 全局样式、导航和已有布局 | 基线全站样式表出现 34 种原始字号写法和 212 个不同颜色字面量。页面、地图和管理布局继续沿用现有层级，共用字体、色彩、间距、边框、阴影及焦点变量 |
| Ant Design | 原主题使用另外的品牌和正文颜色。现从 CSS 变量读取品牌、文本、控件、禁用、浮层及动效配置 |
| 页面标题、提示及状态 | 归入同一组展示组件。知识标题保留文章排版，业务地图保留其主题与视图结构 |
| 表格、筛选与历史对比 | 表格使用同一排版和可聚焦的局部滚动容器。版本对比采用带标签的 Ant Design 选择器 |
| 业务地图、能力树、流程、状态、阅读与页面设计 | 保留既有的业务组件与交互，采用全局设计基础。证据面板复用精确版本组件，图库通过实际 API 读取知识样品 |

开发服务器的 `/dev/design-system` 提供变量、控件及典型状态、知识组件和当前页面模板的示例。通过账号菜单或直接路径打开。图库使用本地登录会话、可访问的知识版本及现有 API。新增可复用组件时，同步补充适合独立演示的状态或真实页面入口。
