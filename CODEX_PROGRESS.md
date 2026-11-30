# BizAtlas · 系统总览体验重构

- 任务分支 `feat/system-overview-workspace`，基线 `e109cc3`。本地探索发行 26。已有 `.idea/` 保留。
- 前序管理、AI 和内容建设的已验收范围见 [实施记录](docs/technical-design/07-部署测试与实施.md#mvp-02-与-ai-闭环深化)、[模型评估](fixtures/assistant/README.md) 和 [知识台账](KNOWLEDGE_PROGRESS.md#探索发行-26-的内容与社区)。运行证据存于 `.runtime/mvp02-loop/`。
- 本轮共享总览已实现层级页头、真实资产统计、双层分类、分类型阅读、手册及缺口。页面仍使用现有地图、精确知识与研究包接口。URL 保留当前分类和所选知识，兼容旧章节深链。
- 系统总览模板见 [页面与交互模式](docs/design-system/页面与交互模式.md#业务系统总览)。37 项生产 Playwright 回归及 1 项独立开发组件库用例通过。真实数据检查覆盖代表性系统和六个随机系统、390/1024/1440 像素、键盘操作、导出、空分类、刷新和旧链接。日志与截图位于 `.runtime/system-overview/`。
