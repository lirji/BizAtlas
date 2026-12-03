# BizAtlas V2 技术验收索引

验收基线为 V2 L5 专项起点 `6840fd7` 与 V1 日常 R81。总体进度看 [实施进度](PROGRESS_STATE.md)，技术分级和数量看 [技术栈总账](TECH_STACK.md)。本索引引用原始验收文档，运行回执保存在受控 `.runtime/bizatlas-v2/`。各覆盖范围独立判定。

| 验收项 | 已观察结果 | 仍需的证据 |
| --- | --- | --- |
| 制品及工程质量 | V2 十模块 Maven 构建，新增五个模型边界用例。提交 `693c42f` 的 V2 主线 CI 已通过真实 MySQL Testcontainers、SBOM、运行依赖扫描、网关及十个 OCI 制品核验。知识管理代码合入 `fb6384c` 后，V1、V2 主线 CI 均通过。 [本轮 V1 CI](https://github.com/lirji/BizAtlas/actions/runs/47047679573) · [本轮 V2 CI](https://github.com/lirji/BizAtlas/actions/runs/47047679815) [依赖验证](DEPENDENCY_VERIFICATION.md) · [V2 CI](https://github.com/lirji/BizAtlas/actions/runs/47038365374) | 非 Maven 镜像和独立发布件扫描、全服务容器交付 |
| 基础服务、身份及权限 | Keycloak 登录与退出、JWT scope、Nacos 换端口恢复及启动加载式回滚、双网关 Redis 限流及失败降级。主体和路由组实际隔离。 [基础](FOUNDATION_VERIFICATION.md) · [浏览器](LOCAL_RUNTIME.md#浏览器目录预览) | Nacos 热刷新、每租户和每模型限额、完整角色与多实例会话 |
| 域迁移及数据恢复 | V1 R81 35 表实际影子恢复，八项读取对照，稿件保存、送审、批准、发布、撤回与规划修订演练。V2 已实测知识管理读写及知识使用的精确详情、历史、授权和读侧撤回。 [影子核对](SHADOW_VERIFICATION.md) · [知识管理](LOCAL_RUNTIME.md#浏览器知识管理) · [知识使用](LOCAL_RUNTIME.md#浏览器知识使用) | 其他角色写路径、增量追平、停写水位和退回后的增量保留 |
| 事件契约 | 三类 Schema 实接生产与消费。对账失败留位后恢复至 175/175，治理坏消息隔离及新旧制品采用同一 v1 线格式续读已通过。 [运行校验](RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放) | 不同事件契约版本共存及持续混合负载 |
| 消息可靠性与任务 | 真 MySQL、RocketMQ、ES 及 XXL-JOB 对账。治理消息双投影死信、失败留位、权限恢复及原事件回放已验。旧制品至新制品原位点续读，两个投影重复回放各保留一份效果。浏览器真实发行在图谱依赖恢复后，原位点回读与 Search 确认对齐。 [单次发行恢复](RECONCILIATION_VERIFICATION.md#浏览器发行事件跨投影恢复) [消息回执](RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放) | 混合业务长时负载、共同水位、缓存与 AI 订阅以及完整补偿 |
| 缓存和媒体 | Caffeine/Redis/MySQL 故障回源，同键 16 并发的冷模块和空结果各回源一次，已验缓存跨实例回读。MinIO 原图 175,794 字节 SHA-256 一致、策略改变后拒绝披露。 [缓存](FOUNDATION_VERIFICATION.md#固定发行目录缓存) · [对象存储](RESOURCE_VERIFICATION.md) | 知识撤回跨实例失效、持续热点、数据全量及灾备 |
| 搜索正确性和相关性 | 历史精确过滤、授权后备、增量和回滚。80 题应用集两路融合前四 39/80，R73 冻结 1/8，R81 独立留出 0/4。 [分类评估](SEARCH_VERIFICATION.md#分类评估与段落融合) | 结构召回、词表及独立 Rerank 的收益，需同快照超过 V1 对照并另验独立留出 |
| Java 错误与恢复 | 公用错误协议、领域分类、V1/V2 响应兼容和 AST 约束已实现。 [代码位置与实测范围](../../technical-design/08-Java工程规范与重构.md#错误编码与恢复语义) | 随服务和角色覆盖扩展 HTTP 状态、事务与恢复组合 |
| 图谱和助手 | 真实两跳、在线治理图谱，助手取证、精确引用、历史及十五项公式。新增 R81 浏览器取证、两题采用本机实验重排、模型调用知识搜索、DeepSeek 两次构拟生成及 Token 计量。既有独立留出 0/4。 [Neo4j](GRAPH_VERIFICATION.md) · [AI](ASSISTANT_VERIFICATION.md) | 常规问答图谱融合、自然问法及独立质量、另外三项模型工具的实际验收、外部业务授权与账单 |
| 观测与容量 | HTTP 父子 span、真实面板及 Loki 按 Trace ID 回查成功与 503，采集重启后续读。R81 全文 128/128，16 客户端 p95 1.72 秒。三档构拟索引和 V1/V2 PNG 短时对比已有回执。 [观测](OBSERVABILITY_VERIFICATION.md) · [容量](CAPACITY_VERIFICATION.md) | 独占环境长时测、异步追踪、Loki 接收端失联及持续负载、并发 AI、数据库和消息中断恢复全矩阵 |
| 部署与生产迁移 | 十个 `linux/amd64` OCI 制品在 CI 核验。九个本机 HTTP 进程与独立执行器同轮实测，目录停机 503 并恢复。Gateway/Catalog 另有真实容器联调。 [运行](LOCAL_RUNTIME.md#九服务只读演练) | 全服务容器运行拓扑、混合写入、资源与健康、真实灾备、业务全量迁移及经确认的正式切换 |

每批交付回读受影响项的版本、范围、功能、异常、性能和恢复。维持 [既有八阶段门禁](MIGRATION_PLAN.md)。用户授权正式迁移后另记录目标版本、职责、实际切换窗口和回滚证据。

本轮补投验证包含真实 MySQL 审计更新失败回滚、并发同键和 RocketMQ 原 UUID 确认。长时混合负载、跨投影共同水位、缓存及 AI 联动仍沿原 L5 条件验收。 [治理出箱补投](RECONCILIATION_VERIFICATION.md#未确认出箱耗尽补投)

## 多服务 OpenAPI 实测

八个独立 Spring MVC 服务以隔离配置实际启动。Springdoc 3.2.1 生成的描述汇总为 27 个操作，覆盖目录、搜索、图谱、资源、权威、助手、规划和生产。实测未认证 401、缺少文档 scope 403，目录关闭开关后返回 404。重新采集通过结构基线，缺少一个服务及更改响应结构均被检测。证据为 `.runtime/bizatlas-v2/l5-openapi-proof.log`、`l5-openapi/assembled.json` 和 `l5-openapi/receipt.json`。

V2 CI 的基础 smoke 启动目录及搜索服务，比较固定读取基线。本机同命令通过采集权限、缺失操作、真实缓存和追踪回归。证据为 `.runtime/bizatlas-v2/l5-openapi-ci-smoke-final.log`。全服务、启用条件写入口及 Gateway 路由型接口的自动兼容基线仍待验收。 [采集契约](CONTRACTS.md#多服务-openapi) · [基准文件](../../../v2/contracts/openapi-reference-read.json)

新增模型工具入口后，以本机九服务重新采集。八服务各回查匿名 401、无文档权限 403、授权 200，发布的操作合计 28，助手由 4 增至 5。证据 `.runtime/bizatlas-v2/product-model/nine-process-regression/receipt.json`。
