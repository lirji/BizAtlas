# BizAtlas · MVP 0.2、业务助手与领域扩展启动

- 本地探索发行 25。任务分支 `feat/knowledge-editor-ai-launch`，基线 `ea62aa9`。对应 [首批切片](docs/technical-design/07-部署测试与实施.md#mvp-02-与业务助手首批切片)。现有 `.idea/` 保留。
- A1 工作草稿与授权 PNG 已验收。按十二类字段起草、精确基线、保存重开、只读限制和图片读取见 `.runtime/authoring-ai/a1-browser-final.log`。隔离库验证重试、并发修订冲突和工作稿的发行隔离。
- B1 问答、模型连通、用量、精确引用与授权 Markdown 已实测。当前本机 Ollama 回环地址已配置 `qwen3:8b`，Java 由服务端环境读取；OpenAI 兼容协议通过本机测试端点验证。券预算与结算漏斗案例见 `b1-live-final.log`、`model-eval.log`，撤回检查见 `verified-regression.log`。
- E1 数据分析两个模块共 15 张候选卡已实际同步，可读手册、步骤原型、构拟漏斗和研究包。482 项当前详情逐项一致，重启复用发行 25。见 [知识资产与验收](KNOWLEDGE_PROGRESS.md#探索发行-25-的数据分析)。
- 22 项 HTTP 契约、隔离 MySQL、兼容接口测试、生产构建、36 项生产浏览器回归及 1 项开发组件库回归通过。证据位于 `.runtime/authoring-ai/`。
- 下一阶段从正式批量导入、审核发行、质量任务与 AI 知识生产衔接，以及内容社区、分析与治理的优先队列恢复。 [持续内容计划](docs/15-知识生产与首批内容计划.md#专业百科的持续建设)
