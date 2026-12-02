# BizAtlas · V2.0 架构升级

- [V2.0 分阶段计划](docs/delivery/bizatlas-v2/MIGRATION_PLAN.md) 与 [进度权威](docs/delivery/bizatlas-v2/PROGRESS_STATE.md)。当前任务书为 `/Users/liruijun/Downloads/writing-block (6).md`。原 14 张架构图仍保留，OCR 恢复入口为 `.runtime/r81-parallel-knowledge/goal-input/images.txt`。用户已明确恢复执行。
- 本项目任务分支 `feat/v2-distributed-foundation`，基线 `8d60cca`，V2 Maven 根在 `v2/`。V2 不共用 V1 的工作库。开发资料、日志和版本探测位于 `.runtime/bizatlas-v2/`。当前任务按个人架构规范的业务建模、配置治理、持久化、接口、验证与发布章节执行。
- V1.x R81 已推送主线；15173 预备备份恢复成功，切换后 Java 和 MySQL 回读 R81，摘要 `7ff4a49ce487607a`，14 张工作与身份表的行数和摘要一致。 [R81 验收](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r81-多领域知识与业务分析) · [R81 主线 CI](https://github.com/lirji/BizAtlas/actions/runs/46841400486)
- V1.x 下批预研已完成。 [景区票务](docs/delivery/bizatlas-v1/source-research/travel-attraction-admission.md) · [HRM 考勤更正](docs/delivery/bizatlas-v1/source-research/hrm-attendance-correction.md)
