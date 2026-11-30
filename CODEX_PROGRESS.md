# BizAtlas 设计进度

- **当前位置。** 步骤 06 技术架构与数据库详细设计已交付，基线 `b537915`，任务分支 `feat/bizatlas-technical-design`。Git 核对当前提交和远端。
- **已完成并验证。** 技术选型、物理模型、三份 DDL、OpenAPI、接口、治理/解析和实施计划。基线校验、Flyway 迁移与重跑、隔离 MySQL 的种子读写、包解析、投影及生命周期构拟验证已通过。 [设计索引](docs/technical-design/README.md) · [证据](docs/technical-design/08-决策问题与验证.md)
- **待验证。** 真正 HTTP、生产升级回滚、前端、安全/并发、容量、真业务及用户试点。 [测试交接](docs/technical-design/07-部署测试与实施.md)
- **待决策。** 实施补丁锁定、试点人员及资料许可。抽奖依赖与目录层级随真实样本核验，AI 供应商和外部接入按用例与授权确定。
- **未开始。** 步骤 07 高保真设计及 MVP 0.1 正式研发。先阅读 [技术设计](docs/technical-design/README.md)、[实施切片](docs/technical-design/07-部署测试与实施.md#mvp-实施交接) 和 [建设路线](ROADMAP.md)，核对 Git、验证及可用样本。IDE 目录为本地文件。
