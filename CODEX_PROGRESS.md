# BizAtlas · 知识质量与阅读体验

- 当前交付基线 `a5a6481`，任务分支 `feat/bizatlas-knowledge-quality`。承接全站知识内容、编写标准、阅读组件、系统总览及证据的增量升级。原有未跟踪的 `.idea/` 保留。
- 探索发行 10 已在本地同步。17 项跨专题解读与十二种类型正文已实现。430 项存量卡片、130 个目录模块和 30 个包版本已扫描。修正搜推广告全链路范围并保留旧发行。业务核验和下一批范围见[知识建设台账](KNOWLEDGE_PROGRESS.md#探索发行-10-的阅读升级)和[存量质量台账](knowledge-data/quality-reading/存量质量台账.md)。
- 已通过静态知识校验、真实 MySQL 还原、17 项 HTTP 契约和隔离 MySQL 权限回归。最终浏览器复测见 `.runtime/quality-playwright-final.log`。本地验证证据与桌面、移动截图位于 `.runtime/quality-evidence/`。
- 恢复时运行 `scripts/verify_knowledge.py`、`scripts/knowledge_quality.py`、`scripts/knowledge_progress.py`，先从开放平台授权变更与回调异常复核队列继续。下一批以单独的探索发行推进。
