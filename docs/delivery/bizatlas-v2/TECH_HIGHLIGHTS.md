# BizAtlas 已验证的技术亮点

适合介绍实现思路和工程取舍。示例用语保留演练范围，正式迁移及质量增益以 [验收](TECH_ACCEPTANCE.md) 为准。个人贡献需由实际参与者据实落笔。

| 主题 | 可据实介绍的成果 | 面试可展开的实现与边界 |
| --- | --- | --- |
| 领域与数据权威 | 将草稿工作修订和正式治理权威分开，实测跨服务保存、冻结送审、批准、发布及撤回。发行、审计与事件在同一权威事务 | 阅审快照为什么固定，撤回如何缩小披露窗口。 [影子演练](SHADOW_VERIFICATION.md) |
| 多级缓存与网关治理 | 使用 Caffeine、Redis、MySQL 验证跨进程目录读层与异常回源；两网关共享主体配额并隔离全文和模型预算 | 缓存何时可复用、JWT 与授权层如何分工、Redis 不可用时如何恢复。 [基础和配额](FOUNDATION_VERIFICATION.md) |
| 专业搜索及质量评估 | 建 2,327 张 R81 全文投影、历史精确别名、授权候选补齐；使用同一全文数据比较 Lucene 与 Elasticsearch，发现 R73 排序问题 | BM25、SmartCN、别名重建与授权回查。可引用 R73 V1 2/8 和 V2 0/8 的实际差距。 [搜索实证](SEARCH_VERIFICATION.md) |
| 知识图谱与可追溯 AI | 真实 Neo4j 精确两跳，路径由权威逐边复查并可交给模型解释。保留助手历史与十五项确定性公式，MCP 暴露两项受控工具 | 图谱投影怎样重建，引用为何二次校验，何时使用确定性计算。 [图谱](GRAPH_VERIFICATION.md) · [助手](ASSISTANT_VERIFICATION.md) |
| 可靠消息与恢复 | MySQL 事务 Outbox 到 RocketMQ，治理事件在租约过期后按同键重新投递。对账以 Inbox、死信、审计与审慎重放约束状态 | 传输重复与业务回执分开验证，迟到执行器如何避免写确认。 [消息实测](RECONCILIATION_VERIFICATION.md) |
| 可观测及工程交付 | 网关到目录 OpenTelemetry 父子跨度、Prometheus 与六个 Grafana 面板，以及分开运行的 V1/V2 CI、SBOM 和架构边界检查 | 从 503 追到下游，说明当前追踪范围及 HTTP 到 MQ 的待验部分。 [观察和排障](OBSERVABILITY_VERIFICATION.md) · [依赖门禁](DEPENDENCY_VERIFICATION.md) |

[V1／V2 对比](V1_V2_COMPARISON.md) · [实现手册](ARCHITECTURE.md#高级架构能力与实现手册) · [完整技术栈](TECH_STACK.md)
