# BizAtlas · V2.0 架构升级

- [V2.0 分阶段计划](docs/delivery/bizatlas-v2/MIGRATION_PLAN.md) 与 [进度权威](docs/delivery/bizatlas-v2/PROGRESS_STATE.md)。第二阶段任务书为 `/Users/liruijun/Downloads/writing-block (7).md`，长期技术资产交付要求为 `/Users/liruijun/Downloads/writing-block (8).md`。第一阶段原任务书和图示继续作为架构背景。维护入口为 [技术栈总账](docs/delivery/bizatlas-v2/TECH_STACK.md)、[服务目录](docs/delivery/bizatlas-v2/SERVICE_CATALOG.md) 和 [技术验收](docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md)。
- 任务分支 `feat/v2-distributed-migration-stage2`，起点 `ecbb6de`，V1 业务基线 `8d60cca`。V2 Maven 根在 `v2/`，隔离验证资料在 `.runtime/bizatlas-v2/`。技术盘点、全文授权、同快照排序、双网关配额、治理出箱及 R81 全文短时复验已实测。下一批从阶段 05 的治理消费者持久化回执与跨投影水位接续，R73 相关性门禁仍待通过。按个人架构规范的业务建模、持久化、接口、并发、配置治理、Elasticsearch、中间件、容量和发布章节执行。工作树已有的 `.idea/` 由用户保留。
- V1.x R81 已推送主线；15173 预备备份恢复成功，切换后 Java 和 MySQL 回读 R81，摘要 `7ff4a49ce487607a`，14 张工作与身份表的行数和摘要一致。 [R81 验收](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r81-多领域知识与业务分析) · [R81 主线 CI](https://github.com/lirji/BizAtlas/actions/runs/46841400486)
- V1.x 下批预研已完成。 [景区票务](docs/delivery/bizatlas-v1/source-research/travel-attraction-admission.md) · [HRM 考勤更正](docs/delivery/bizatlas-v1/source-research/hrm-attendance-correction.md)
