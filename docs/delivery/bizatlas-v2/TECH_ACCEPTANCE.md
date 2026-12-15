# BizAtlas V2 技术验收索引

P1.5 局部修订经独立批准后保留三组首稿答点。298/305 条结论引用充分。七项部分支持、检索覆盖和在线验收仍待处理。 [P1.5 局部修订复核](P15_REVIEW.md)

P1.4 条件盲答两套回归集首答达到 60%，复核后原独立集 19/32。真实链路的缺证、引用、权限、性能仍未达上线验收。 [P1.4 业务条件核验](P14_CONDITIONS.md)

P1.3 人工补证与独立会话对照只能解释当前材料的能力边界。专业重排、不同规模同卡服务实测、在线时延与新独立验收仍有缺口。 [P1.3 同卡实验](P13_ORACLE.md)

P1 第二阶段未通过。真实模型回放存在无依据结论，组合回放引用支持 101/125，独立缺证拒答 0/4。首版候选 HTTP 测试因超时未覆盖全部输入。 [P1 第二阶段](P1_EXPERIMENTS.md)

P1 两组隔离 SSE 与精确回读通过，Python 172 项通过，组合候选完整率回退，未通过质量验收。 [P1 同题诊断](AI_SPECIALTY.md#p1-同题检索与答点诊断)

P0 调度对账执行器 13 项、Python 工具 171 项通过，实际 ES 两版本匹配。隔离异常退出、重启及数据库断线恢复通过，保留模拟冷启回调缺口。正式长期验证待完成。 [调度验收](SCHEDULER_P0.md)

R83 第八批通过 Authority 9 项定向验证和 Search 45 项 Maven 验证，覆盖提前类型筛选、实际分面行上限、精确候选顺序、重复回执、开关及引号。XHigh 复审验证授权、过滤与子序列等价，冻结索引复配、真实 MySQL 对照和固定预算方案取舍见分项回执。 [性能回执](PERFORMANCE_PLAN.md#第八批--类型前置与精确引用) · [排序回执](SEARCH_VERIFICATION.md#r83-开头词项覆盖对照)

R83 第七批通过分面 7 项定向验证、Search 42 项 Maven 验证及 Java 错误门禁。独立复审核对了当前授权与披露前复核、精确版本、分面计数，以及排序开关关闭时的 95 份查询等价性。构拟冷载、真实 SmartCN 排序及实际拓扑各按对应回执签收。 [分面验证](PERFORMANCE_PLAN.md#第七批--分面冷载与缓存准入) · [排序验证](SEARCH_VERIFICATION.md#r83-重点词去重对照)

第六批完成原规模与增长规模各 30 分钟分组读取及读者资格变更。完整拓扑、全流程治理和消息追平另验。 [第六批分组实测](CAPACITY_VERIFICATION.md#r83-第六批分组容量实测)

第五批分开核验相邻复读、热点轮转、签名续页、同键并发和超大清单回退。隔离单读者结果不计入混合容量放行。 [第五批验证](PERFORMANCE_PLAN.md#第五批--宽词成员核验与选集复用)

第四批区分真实 MySQL 的正文对照、模拟下游的 Assistant 连接试验及真实 R83 宽词分段。混合容量及真实用户体验仍待验。 [第四批验证](PERFORMANCE_PLAN.md#第四批--助手取证与宽词分段)

第三批分别核验目录故障回源、Gateway 配额不可用和真实 R83 首屏。隔离窗口不能代替混合容量验收。 [第三批验证](PERFORMANCE_PLAN.md#第三批--redis-故障恢复与搜索实测)

第二批覆盖显式发行加载顺序、单卡撤回和旧版离线恢复。真实流量与资源调优另验。 [第二批验证](PERFORMANCE_PLAN.md#第二批--搜索首屏与资源定位)

R83 新增 Catalog 阶段计量与 Authority 续页复用验证。指标导出、混合负载及长尾改善单独验收。 [首批实施与复验](PERFORMANCE_PLAN.md#首批实施与复验)

## 正式切换实测

2026-12-10 16:49:21（台北时间）正式写权交接完成。日常入口为 `http://127.0.0.1:15173`，运行 BizAtlas V2，知识发行 R81。冻结代码 `46b80cc`、编译制品 `b0b3e25`、20 个已核 OCI 镜像。全部 21 个必要容器健康，正式点采 6.53 GiB、约 0.23 个 CPU 核。

第一窗口因正式 Keycloak 尚活动而未开始导入。第二窗口完成最终四域初迁和零行追平。原图浏览器返回 503，复核为 Resource 的 Nacos 命名空间偏离，两次均在启写前恢复 V1。修正命名空间后，新停写快照与已迁截止点摘要一致，第三窗口只读复核 61 项业务映射及外键，通过后使用同一批应用和镜像交接。两库最后备份与原制品保留。

正式身份为原所有者及读者，三域绑定实际通过。浏览器从同一入口读取原项目、会话、R81 搜索和知识精确版本，登记原图返回 200 且内容摘要相同。所有者实际写入并归档验收会话，读者读取该私有会话返回 404、草稿返回 403。隔离原令牌撤权即时返回 403，恢复为 200。隔离账号停用后，原会话返回 403，Keycloak 确认禁用登录且会话清零。

正式 Search 与 Graph 的 4 个 RocketMQ 分组均已注册，权威未确认出箱为 0。两项正式 XXL-JOB 自然完成回调，R81 目录对账 175/175。治理发行、撤回、断连后原位点续读及 Broker 失败耗尽自动补投使用真实隔离浏览器提交验证。正式窗口未创建构拟知识发行。

启写后正式八库在线备份已核 189 表与完整压缩流，32 个原图按冻结摘要保留。原生恢复演练在独立环境逐表缺失 0 行并恢复两条真实治理事件。运行及备份回执入口为 `.runtime/bizatlas-v2/formal-remediation-current`，最新正式目录由其 `formal-version` 定位。V1 的原库和制品保留，持久只读已回读，旧后端不再监听。

## 四项切换整改的本机续验

2026-12-10 本机隔离候选 `4ee0e66` 使用编译提交 `b0b3e25`，含 10 个 JAR、35 个 Web 文件与 20 个 OCI 镜像。受控和写入档均通过 21 容器实际镜像及有效配置复核。受控档点采约用 6.62 GiB 内存和 1.78 个 CPU 核，写入档点采约用 6.98 GiB 和 0.31 核，硬限 11.34 GiB。V1 的原 MySQL 容器退出后在原卷恢复，数据库和网页均回读 R81，发行摘要 `7ff4a49ce487607a`。V1 当前继续使用 `15173` 并承担唯一正式写入。

| 验收 | 回读结果 |
| --- | --- |
| 正式身份的隔离回验 | 两名原账号在独立 Realm 跨三域绑定。所有者读回 20 个项目、16 个会话，读者无这两类私有数据，草稿接口返回 403。读者能从搜索打开 R81 精确知识。 |
| 真实浏览器治理 | 不同主体保存草稿、送审、批准、发行及撤回同一审核。Search 停止期间提交撤回，恢复后 Search 和 Graph 分别对两个原事件留下持久记录，权威待发为 0。发布与撤回组按各自事件标签计算水位。读者回读撤回的精确版本为 404。 |
| 常驻计划任务 | 读取档两项作业保持停用。启写后两项 XXL-JOB 均自然触发并完成回调及 R81 请求，目录预期、索引和匹配数均为 175。 |
| 故障与保全 | 旧候选 Search 启写失败后已证实隔离进程退出与 MySQL 持久只读。修订后通过健康。Broker 停止期间同一实际发行事件经历八次失败，常驻出箱自动补投，Broker 恢复后回读同 UUID 和双投影回执。独立 V2 实例恢复 8 库、189 表，逐表缺失 0 行，两条原生浏览器治理事件保持一致，封包核对 32 个原图。 |

私有证据入口为 `.runtime/bizatlas-v2/formal-remediation-current`。候选的隔离健康及写入回执存 `rehearsal/evidence-4ee0e6609ef6/`，`browser-old-accounts-write.json`、`automatic-final-watermarks.json` 和 `4ee0e6609ef6-scheduled-reconciliation.json` 记录本节实际业务结果。

## 正式切换预检

2026-12-05 在 MacBook Pro M1 Max（32 GiB）执行。V1 R81 在 Docker Desktop 使用 `bizatlas_daily`，入口 `127.0.0.1:15173`，版本摘要前缀 `7ff4a49ce487607a`。仓库起点为 `c9d40e8`，该提交的 V1 CI 与最新相关变更 `cef52eb` 的 V2 CI 均通过，两者之间的差异仅涉及文档。实际 V2 隔离回验使用配置候选 `cd481ed`、应用编译 `7f972f0` 和项目 `bizatlas-v2-acceptance-macrecovery`。冻结清单包含 10 个 Java 制品、35 个 Web 文件、19 个配置和快照摘要与 20 个镜像 ID。 [V1 CI](https://github.com/lirji/BizAtlas/actions/runs/47365609385) · [V2 CI](https://github.com/lirji/BizAtlas/actions/runs/47361252852)

| 预检 | 实测范围和结果 |
| --- | --- |
| V1 在线备份和独立恢复 | MySQL 一致性导出 `bizatlas`、`bizatlas_daily`，分别恢复 35 张表。重导出的 DDL 和全量数据与封存 SQL 一致，比较排除导出时间。备份包含旧 Java、Web、运行配置、原项目和已跟踪图片，完整性清单已验证。封存时 V1 继续可写 |
| V1 业务基准 | 日常库含 2,336 个知识版本、81 份发行清单、94,238 条发行成员记录、2 个账号、2 条授权、20 个项目、1 个工作草稿及其 PNG、16 个会话及 16 个回合、564 项工作台任务 |
| 从当前备份分域 | 还原得到的 R81 日常快照在独立 MySQL 迁入 Authority、Planning、Production、Assistant 四域，61 项表映射和外键检查通过。第二份 V1 在线快照追平及重复执行均为 0 行变更，均完成 61 项映射核对。两次快照之间 V1 可写，正式停写水位待验。四域初迁后的三个身份域均有零条 OIDC 绑定 |
| 反向回退 | 隔离 V1 回退库保全规划、工作台和会话的 3 条 V1 兼容构拟写入，覆盖 10 项表映射。加入 V2 格式构拟回合后工具拒绝回退，回合保留，源库与上次回退库的会话行数仍各为 16。正式写后回退受阻 |
| 隔离容器与资源 | 健康检查、冻结镜像和运行配置摘要验证通过，21 个必要容器同一时点的 Docker 用量合计约 6.95 GiB。点采独立于稳态业务验收 |
| 知识及媒体 | V2 目录 Search 175/175，PLM 图谱验证 9 节点与 8 条边。MinIO 与 Gateway 返回的 32 个 R81 PNG 摘要、字节数均与 V1 原 JAR 及封存的跟踪文件相同 |
| 浏览器及 MCP | 隔离 Keycloak 基线、读者登录及账号工作空间在 1280/390 px 通过。另回读首页、地图、APS 搜索及精确知识版本、设计中心、规划、助手历史、知识管理、工作台。MCP 复用冻结 Assistant 运行构拟 STDIO，实测 10 个只读工具、同一主体转发、拒绝、审计及恢复 |
| 助手及治理 | R81 本地助手 SSE 取得进度及精确证据，响应 200，耗时 2.509 秒。隔离治理 14 个 HTTP 断言通过，覆盖草稿、作者自批拒绝、独立审批、发行重放、同令牌撤权与恢复、撤回及精确停止披露。两次事件经脚本显式推进 RocketMQ、Elasticsearch 和 Neo4j 共同水位 |

隔离 V2 实际运行 Gateway、Catalog、Authority、Production、Planning、Assistant、Search、Graph、Resource、Projection Reconciliation 和 Nginx Web。基础依赖为 MySQL 8.4.11、Redis 7.4.12、Elasticsearch 9.4.8 SmartCN、Neo4j 5.26.34、RocketMQ 5.5.1（Nameserver 与 Broker）、MinIO RELEASE.2025-09-07T16-13-09Z、Nacos 3.1.1、Keycloak 26.8.2、XXL-JOB 3.5.0 和 Nginx 1.27。验证使用本地数据和构拟主体，外部模型调用为零。

原始证据及备份存放在本机权限受限的 `.runtime/bizatlas-v2/formal-cutover-20261205T000620Z-j9GagV/`。数据入口为 `v1-all-business.sql.gz`、`v1-backup.sha256`、`v1-restore.log`、`v1-restored-counts.tsv`、`fresh-forward.json`、`fresh-online-catch-up.json`、`fresh-online-repeat.json`、`fresh-reverse.json`、`fresh-reverse-v2-format-refused.json` 和 `v2-format-rollback-fixture.tsv`。运行入口为 `v1-live-after.log`、`v2-isolated-health/`、`v2-isolated-stats.jsonl`、`v1-v2-reference-image-match.json`、`v2-browser-core.json`、`v2-mcp-stdio.json`、`v2-local-assistant-sse.json` 和 `v2-isolated-governance.json`。新增的隔离 MySQL 停止后保留卷及回执，供续验引用。 [正式切换门禁](PROGRESS_STATE.md#正式切换门禁统计)

验收基线为 V2 L5 专项起点 `6840fd7` 与 V1 日常 R81。总体进度看 [实施进度](PROGRESS_STATE.md)，技术分级和数量看 [技术栈总账](TECH_STACK.md)。本索引引用原始验收文档，运行回执保存在受控 `.runtime/bizatlas-v2/`。各覆盖范围独立判定。

## 本地目标验收与签收

2026-12-04 首轮本机验证使用独立 ARM64 Docker 上下文 `colima-bizatlas-v2-local`，保留 Docker Desktop 及其他项目。原共享引擎实测 4 vCPU、11.67 GiB，其他容器工作集 9.42 GiB，21 个必要服务预检失败。独立引擎实测 4 vCPU、12.64 GiB。MySQL 恢复调优后，必要容器硬限合计 10.59 GiB，另预留 1.25 GiB，资源与隔离预检通过。预检为启动预算证据。

R81 首次恢复在 896 MiB MySQL 发生 OOM，保留独立卷和失败回执。将上限调整至 1,280 MiB，使用 192 MiB Buffer Pool、512 MiB redo 和有界临时表，使用新项目与卷顺序重试。实际 `MySQL 8.4.11` 恢复后通过四域 61 项逐表对账及外键检查，耗时约 114 秒。业务域计数为 Authority 27、Planning 14、Production 18、Assistant 2。构拟截止点正向新增、更新和删除共 3 行，61 项检查通过。同一截止点重放为零变更，反向回退保全 3 条写入并核对 10 项。原 R81 源备份校验通过，V1 的网页、API 和数据库回读 R81。失败见 `.runtime/bizatlas-v2/local-target-acceptance/isolated/evidence/initial.json`，通过证据在同目录层级的 `evidence-retry/`。

XXL-JOB 3.5.0 已通过 7 项 Maven 验证，包括实际 MySQL 的分片领取、租约续办、缩容和旧执行器确认拒绝。独立 Mac 候选已实际登录 Admin，单执行器的投递和消费回调均为 200。双执行器实测覆盖 `0/2` 成功、`1/2` 因 Broker 隔离失败以及缩容后 `0/1` 成功续办，两个请求分别领取一次和两次，最终均完成 R81 的 175/175 目录对账，各有一条 Inbox。见 `xxl-two-workers-completed.json`。投影重建、导入、质量任务及补偿的授权执行入口和混合稳态隔离仍待验，等级维持 L4。 [按调度分片投递和继续处理](RECONCILIATION_VERIFICATION.md#按调度分片投递和继续处理)

冻结应用候选 `7f972f0` 含十个 JAR 与 35 个 Web 文件。十个 `linux/arm64` 应用镜像均实测 OpenJDK 21.0.13.1，容器内 JAR SHA-256 与冻结清单一致。SmartCN ZIP 与官方 SHA-512 一致。专用 MySQL、Redis、Elasticsearch、Neo4j、RocketMQ NameServer 和 Broker、MinIO、Nacos 已实测就绪，Keycloak 回环发行者已独立回读。实际初始化核对了 Nacos namespace、两个四队列 RocketMQ 主题、对象桶、投影映射与两项暂停的对账作业。主窗口证据为 `isolated/evidence-retry/images-*.json`、`configure-*.json` 和 `isolated/jvm-container-evidence.jsonl`。SmartCN 在线下载和 OCI 解包中断原始日志保留，续建选用同一候选并重新读取容器内实际 JAR。

验收配置候选 `dec4535` 复用了同一编译制品，补齐 XXL-JOB 3.5.0 应用名探针，21 个必要容器的就绪探针及实际镜像身份全部通过。R81 全文 2,327 条、目录 175 条，初始图谱 9 节点与 8 关系，32 个登记对象共 3,309,289 字节按摘要导入。本机隔离 ES 的构拟档为 2,327 项和 3,491 项，每项三版，4 客户端直连 P95 为 71.05 和 86.99 ms。浏览器使用该候选的 V2 同源入口，在 1280/390 像素使用两类构拟身份取得账号 HTTP 200，每档成功加载 25 项静态资源。Node.js、Vite、npm、PostCSS 的本地制品范围达到 L5，技术总数为 13/52。对应回执为 `health-20261204T140925597007.json`、`local-growth.jsonl`、`browser-xxl-health-candidate.json`。

候选 `48803c1` 在同一 R81 上经网关和底层存储核对了搜索目录、图谱和全部 32 个原图。治理演练已回读草稿、独立主体审批、发行和重复提交、撤权与恢复、撤回和精确成员披露。图谱在撤回持久对账中触及 768 MiB 限额，助手首轮网关预热返回 503。候选 `16dc642` 将 Neo4j 容器限额调至 1 GiB，限制探针和对账客户端 JVM，补齐 Nacos 可写缓存及助手私有发现端口。该配置的 21 个必要容器已通过实际镜像、有效 Compose 配置摘要及就绪检查，硬限总计 10.84 GiB，另预留 1.25 GiB。回执为 `projections-local.json`、`governance-resume-reader.json`、`preflight-20261204T142954700753.json` 和 `health-20261204T143254509426.json`。V1 的正式写入与 `15173` 入口继续保留，候选重启期间一次网页发行探查超时，后续同入口及数据库复验回读 R81。

混跑第三次启动时九类业务预热通过。实际维持 71.654 秒，194 个读取请求及 11 个本地助手回合成功，采到了两次 Broker 位点。治理写入持久化了草稿、审批和原发行，权威出箱投递命令失败，稳态提前中止。常规检索、精确词、宽词和条件词 P95 分别为 1,700.53、2,217.87、1,608.49 和 2,083.44 毫秒，均超出 600 毫秒。失败回执位于 `steady-local-bounded/`，完整窗口、恢复和尾延迟继续待验。构拟索引直连延迟单独保留。

调优候选 `cd481ed` 使用认证的 Neo4j HTTP 事务探针，Authority 的硬限额为 640 MiB，全部 21 个必要容器硬限合计 10.97 GiB，另预留 1.25 GiB。实际镜像、有效配置与就绪全过。冷启动阶段图谱首次业务查询返回 503，同请求随后返回 200。带有后台治理复验的 45.275 秒读取校准中九类业务测量均无 HTTP 错误，实际约 6.58 读请求/秒。四种关键词查询 P95 降至 727.66–1,101.64 毫秒，600 毫秒门槛仍待通过。见 `health-20261204T145919458506.json`、`calibration-budget/warmup.json` 和 `calibration-budget-warm/load.json`。

后台验收结束后的 45.428 秒读取校准实际达到 7.33 读请求/秒。宽词和条件词 P95 为 510.94 与 550.34 毫秒，精确词与常规检索为 729.81 与 797.99 毫秒，后两项继续超过门槛。见 `calibration-budget-quiet/load.json`。两条原治理回合续跑后，最终 Broker 水位、双投影持久回执与权威出箱已对齐，待投递数为 0。见 `current-governance-tail.json`。

前一轮构拟撤回在同一原 UUID 上补验通过。已核对 Authority Outbox 确认、Broker 两个消费组、Elasticsearch 原事件日志和 Neo4j 唯一 Inbox、精确撤回标记。32 个登记对象已从运行中的桶按 SHA-256 导出，备份总量 3,309,289 字节。见 `governance-withdrawal-final.json`、`projections-backup-final.json`。混跑中止的两条构拟发行随后沿原 UUID 各通过 14 项断言和发行、撤回的跨存储核对。见 `steady-local-retry-governance-resumed.json` 和 `steady-local-bounded-governance-resumed.json`。

独立停写窗口已备份全部八个数据库，耗时 36.638 秒。首个恢复卷的逐行提交耗时过长，第二个卷定位到 Keycloak 的隐式空默认值被 MySQL 写为等价定义。按原封存清单校验后，新卷按表提交并重新导出比对，八库 189 张表、463,315 行通过，数据库恢复耗时 108.166 秒，缺失 0 行。回执为 `database-backup-local.json` 和 `database-restore-verified.json`。治理事件封存因混跑中的待确认出箱拒绝，跨存储恢复、在线业务与正式迁移 RPO 仍沿正式门禁验证。

源端追平后另开整套恢复窗口。以 `bizatlas-v2-acceptance-macrecovery` 的独立网络、存储卷和对象桶恢复八库 189 表、463,265 行，数据库缺失 0 行，恢复耗时 116.508 秒。封存并恢复 6 个治理事件，逐一检查两个 Broker 消费组和双投影，3 条晚到发行保留撤回标记。重新就绪的 21 个必要容器通过冻结镜像和有效配置核验。首轮业务回读发现恢复流程漏跑存量索引重建。补建 R81 的 175 项目录与 2,327 项全文后，经网关回读目录、图谱和 32 个精确原图。从源端停写到业务回读共 1,117 秒，含索引补建。恢复后本地助手流式回执包含 R81 精确证据，且未发起外部模型请求。本机隔离灾备达到 30 分钟恢复目标。证据在 `isolated/recovery-final/evidence/`，包括 `restore.json`、`restored-events.json`、`restored-business-verified.json` 和 `window.json`。

恢复窗口还实测原图缺少凭据、缺少作用域及错误版本分别返回 401、403、404，同一令牌撤权后返回 403，授权恢复和对象服务重启后都按原 SHA-256 返回 200。S3 / MinIO / AWS SDK v2 在 Mac + Docker 的 R81 已登记 PNG 原图范围达到 L5。本轮新增 2 个 L5 单元，当前技术 14/52、业务迁移 14/18、切换门禁 2/10。 [媒体与权限](RESOURCE_VERIFICATION.md#本机隔离恢复后的-png-权限与可用性) · [正式切换门禁](PROGRESS_STATE.md#正式切换门禁统计)

现行目标为 MacBook Pro M1 Max 32 GB 与本机 Docker 的 `linux/arm64` 必要业务拓扑。独立 Linux、28 容器同时运行、两小时及五万知识容量的原规程和失败回执保留在企业级扩展。当前以真实发行、合理增长样本、30–60 分钟本地混合业务和实际故障恢复判定适用技术。 [调整前后对照及运行方法](CAPACITY_VERIFICATION.md#本地目标环境与容量验收)

每次由主线核对候选 Git、镜像和冻结数据摘要，再按 T1–T4 合并同一证据。优先独立验证 XXL-JOB 的业务接入、分片、重试和续办，再调度本机分组及必要全拓扑。基础健康只证明实际运行，L5 同时需要该技术所服务的真实业务、权限、失败及恢复结果与适用的性能指标。按总账逐行注明已运行的 Compose 项目、服务和角色。涉真实业务、独立评审或模型外发的条件由既有签收入口继续核验。 [逐项矩阵](TECH_STACK.md#剩余技术验收分类) · [业务方签收](PROGRESS_STATE.md#独立验收的业务方操作清单)

基线调整前为业务 14/18、L5 12/52、切换通过 1/10。调整本身登记为验收范围变化，新增通过只依据后续实测。此处保留当时的本机验收证据，当前授权和切换条件见[正式切换门禁](PROGRESS_STATE.md#正式切换门禁统计)。

## 既有工程回执索引

| 验收项 | 已观察结果 | 仍需的证据 |
| --- | --- | --- |
| 制品及工程质量 | V2 十模块 Maven 构建，新增五个模型边界用例。提交 `693c42f` 的 V2 主线 CI 已通过真实 MySQL Testcontainers、SBOM、运行依赖扫描、网关及十个 OCI 制品核验。知识管理代码合入 `fb6384c` 后，V1、V2 主线 CI 均通过。 [本轮 V1 CI](https://github.com/lirji/BizAtlas/actions/runs/47047679573) · [本轮 V2 CI](https://github.com/lirji/BizAtlas/actions/runs/47047679815) [依赖验证](DEPENDENCY_VERIFICATION.md) · [V2 CI](https://github.com/lirji/BizAtlas/actions/runs/47038365374) | 非 Maven 镜像和独立发布件扫描、全服务容器交付 |
| 基础服务、身份及权限 | Keycloak 登录与退出、JWT scope、Nacos 换端口恢复及启动加载式回滚、双网关 Redis 限流及失败降级。主体和路由组实际隔离。 [基础](FOUNDATION_VERIFICATION.md) · [浏览器](LOCAL_RUNTIME.md#浏览器目录预览) | Nacos 热刷新、每租户和每模型限额、完整角色与多实例会话 |
| 域迁移及数据恢复 | V1 R81 35 表实际影子恢复，八项读取对照，稿件保存、送审、批准、发布、撤回与规划修订演练。V2 已实测知识管理读写及知识使用的精确详情、历史、授权和读侧撤回。 [影子核对](SHADOW_VERIFICATION.md) · [知识管理](LOCAL_RUNTIME.md#浏览器知识管理) · [知识使用](LOCAL_RUNTIME.md#浏览器知识使用) | 其他角色写路径、增量追平、停写水位和退回后的增量保留 |
| 事件契约 | 三类 Schema 实接生产与消费。对账失败留位后恢复至 175/175，治理坏消息隔离及新旧制品采用同一 v1 线格式续读已通过。 [运行校验](RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放) | 不同事件契约版本共存及持续混合负载 |
| 消息可靠性与任务 | 真 MySQL、RocketMQ、ES 及 XXL-JOB 对账。治理消息双投影死信、失败留位、权限恢复及原事件回放已验。旧制品至新制品原位点续读，两个投影重复回放各保留一份效果。同一次浏览器发行及撤回的 Authority、Outbox、Elasticsearch 与 Neo4j 策略修订一致，索引断连后以原事件和消费组恢复。 [发行撤回水位](RECONCILIATION_VERIFICATION.md#同一次发行及撤回的跨投影水位) [消息回执](RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放) | 混合业务长时负载、缓存与 AI 订阅的共同水位及完整补偿 |
| 缓存和媒体 | Caffeine/Redis/MySQL 故障回源，同键 16 并发的冷模块和空结果各回源一次，已验缓存跨实例回读。MinIO 原图 175,794 字节 SHA-256 一致、策略改变后拒绝披露。 [缓存](FOUNDATION_VERIFICATION.md#固定发行目录缓存) · [对象存储](RESOURCE_VERIFICATION.md) | 知识撤回跨实例失效、持续热点、数据全量及灾备 |
| 搜索正确性和相关性 | 历史精确过滤、授权后备、增量和回滚。80 题应用集两路融合前四 39/80，R73 冻结 1/8，R81 独立留出 0/4。 [分类评估](SEARCH_VERIFICATION.md#分类评估与段落融合) | 结构召回、词表及独立 Rerank 的收益，需同快照超过 V1 对照并另验独立留出 |
| Java 错误与恢复 | 公用错误协议、领域分类、V1/V2 响应兼容和 AST 约束已实现。 [代码位置与实测范围](../../technical-design/08-Java工程规范与重构.md#错误编码与恢复语义) | 随服务和角色覆盖扩展 HTTP 状态、事务与恢复组合 |
| 图谱和助手 | 真实两跳、在线治理图谱，助手取证、精确引用、历史及十五项公式。新增 R81 浏览器取证、两题采用本机实验重排、模型调用知识搜索、DeepSeek 两次构拟生成及 Token 计量。既有独立留出 0/4。 [Neo4j](GRAPH_VERIFICATION.md) · [AI](ASSISTANT_VERIFICATION.md) | 常规问答图谱融合、自然问法及独立质量、另外三项模型工具的实际验收、外部业务授权与账单 |
| 观测与容量 | HTTP 父子 span、真实面板及 Loki 按 Trace ID 回查成功与 503，采集重启后续读。R81 全文 128/128，16 客户端 p95 1.72 秒。三档构拟索引和 V1/V2 PNG 短时对比已有回执。 [观测](OBSERVABILITY_VERIFICATION.md) · [容量](CAPACITY_VERIFICATION.md) | 独占环境长时测、异步追踪、Loki 接收端失联及持续负载、并发 AI、数据库和消息中断恢复全矩阵 |
| 部署与生产迁移 | 十个 `linux/amd64` OCI 制品在 CI 核验。九个本机 HTTP 进程与独立执行器同轮实测，目录停机 503 并恢复。Gateway/Catalog 另有真实容器联调。 [运行](LOCAL_RUNTIME.md#九服务只读演练) | 全服务容器运行拓扑、混合写入、资源与健康、真实灾备、业务全量迁移及经确认的正式切换 |

每批交付回读受影响项的版本、范围、功能、异常、性能和恢复。维持 [既有八阶段门禁](MIGRATION_PLAN.md)。用户授权正式迁移后另记录目标版本、职责、实际切换窗口和回滚证据。

本轮补投验证包含真实 MySQL 审计更新失败回滚、并发同键和 RocketMQ 原 UUID 确认。长时混合负载、跨投影共同水位、缓存及 AI 联动仍沿原 L5 条件验收。 [治理出箱补投](RECONCILIATION_VERIFICATION.md#未确认出箱耗尽补投)

团队账号 T2 和 T3 复验覆盖作用域与空间管理员双判断、分页、浏览器建档与授权、撤回、精确原图和 Production 当前编辑权。领域角色、全服务及容量沿原门禁继续验收。 [团队账号验收](LOCAL_RUNTIME.md#组织账号与-production-授权)

本轮 T2 补齐联合发行失败回滚和权威撤回、1024 维构拟索引版本隔离、专业 Rerank 对照，以及 DeepSeek 构拟业务答案和费用计量。构拟样本用于接口和工程验证。V2 Maven 22 项测试通过，含实际 MySQL Testcontainers 对账。正式治理及账号 T3 复验均通过窄屏浏览。L5 与正式切换维持既有技术范围和真实质量门禁。 [正式治理](LOCAL_RUNTIME.md#正式关系与集合联合复核) · [检索](SEARCH_VERIFICATION.md#百炼构拟目录版本隔离) · [助手](ASSISTANT_VERIFICATION.md#构拟业务题与资源采样)

正式联合发行的历史来源撤回复验覆盖 RocketMQ 发送超时后同 UUID 续投、Search 索引故障后原位点恢复和 Search、Graph 独立重启后的持久回执核对。在线正式来源的墓碑以及缓存和 AI 的共同水位待验。 [正式撤回回执](RECONCILIATION_VERIFICATION.md#正式联合发行撤回的跨投影回执)

## L4 技术验收与业务用例

当前批次可复用的实际回执包括规划双库固定发行和实时权限、搜索在线探索与权限回归，以及助手的 Neo4j、规划历史与确定性计算。搜索独立题与首屏尾延迟、助手完整业务答案及全角色、全服务容器与混合负载仍沿原验收标准，L5 统计沿技术总账。 [规划](LOCAL_RUNTIME.md#个人与团队固定发行及实时规划授权) · [搜索](SEARCH_VERIFICATION.md) · [助手](ASSISTANT_VERIFICATION.md)

总账逐项登记 L4 的首选业务验收范围。单元取得所列缺口证据后进入 L5。依赖故障、容量、角色和恢复继续使用现行门禁。

| 首选业务验收入口 | L4 单元 | 下一份证据 |
| --- | --- | --- |
| 地图、能力树、业务流程、知识详情 | React / TypeScript / Ant Design / Design System、TanStack Query / React Router、Node.js / Vite / npm / PostCSS、Playwright / Chromium | 该批已核对筛选、焦点和深链、历史、撤回、适用角色及 V1/V2 双构建。地图及详情新增条件依赖、研究包、正式用途和设计结构。完整角色及平台容量继续按相应业务验收。 [能力树收尾](LOCAL_RUNTIME.md#能力树收尾验收) · [流程收尾](LOCAL_RUNTIME.md#业务流程收尾验收) · [知识使用端收尾](LOCAL_RUNTIME.md#知识使用端收尾验收) |
| 用户、角色及权限 | Keycloak / OAuth2 / OIDC、Spring Security | 在多网关会话中完成组织和角色调整，核对授权生效、撤销、注销、服务侧审计及业务入口越权拒绝 |
| 审核、发行及撤回 | Spring Cloud / Cloud Alibaba、Nacos Discovery、Nacos Config、Gateway / WebFlux / Reactor Netty、HTTP Service Client / JDK HttpClient、Spring Cloud LoadBalancer、Resilience4j、Bucket4j | 从同一写操作验证注册发现、配置回滚、故障摘除、跨实例重路由、调用超时、无重复提交和租户配额 |
| 版本修订、批量导入导出、建设工作台 | MySQL / InnoDB / Connector/J、MyBatis-Plus / MyBatis、Flyway、HikariCP | 对含历史恢复数据执行升级和对账，验证批次部分失败、修订冲突、事务回滚、重启后续作及混合负载下连接池表现 |
| 知识详情与关联知识、审核发行撤回 | Caffeine、Redis / Lettuce | 两个应用实例同时持有有权记录和空结果，撤回后追到共同水位，验证热点、Redis 断连回源及恢复 |
| 发布撤回、批次和工作台 | RocketMQ / Java Client、XXL-JOB | 连续写活动产生事件和批次，在真实 Broker 及 Admin 验证失败留位、原事件回放、重复和迟到、调度抢占、执行器重启与对账 |
| 治理发布、生产及批次接口 | Jackson 3、JSON Schema、OpenAPI / springdoc | 复核旧新发行和事件格式的兼容、坏消息隔离，以及受控写、读取失败、重试和公开路由生成的契约 |
| 正式迁移容器预演 | Java / Temurin、Spring Boot / Spring Framework、Docker / Docker Compose / OCI | 用实际制品同步启动九个 HTTP 服务及对账执行器，核对运行用户、健康、依赖、混合读写、长时容量及恢复 |
| 发行、撤回及生产任务的演练 | SLF4J / Logback / ECS、Loki、OpenTelemetry / Collector、Micrometer、Prometheus、Grafana、Tempo | 用一次发布或失败任务串起浏览器、网关、权威、消息及投影，回读 trace、脱敏日志、指标、告警和采集故障后的恢复 |
| 首页及全局搜索 | Elasticsearch / SmartCN、独立 Apache Lucene、可选百炼目录 Embedding、Python 评测与容量工具 | 固定快照对照应用集、自然语言、独立留出和授权撤回。按现有尾延迟预算验证长时容量及回退 |
| 系统规划、行业解决方案 | Neo4j / Java Driver | 用真实方案任务验证条件与依赖、精确图谱关系、选型差异、撤回影响及失败回读，核对跨行业复用 |
| AI 业务助手、对话历史、MCP | Spring AI、DeepSeek、MCP SDK、Tool Calling、SSE 与确定性计算 | 用获准业务问题验收答案、只读工具、MCP、流中断、历史恢复、撤回后复验和资源预算 |
| 图片及多媒体资源 | S3 / MinIO / AWS SDK v2 | 草稿替换、双发行冻结与授权下载通过。已登记研读图完成独立对象恢复。S3 仍需全量对象、服务拓扑及长时故障容量。 [媒体验收](LOCAL_RUNTIME.md#图片替换与发行验收) |

[18 项产品迁移矩阵](PROGRESS_STATE.md#产品业务迁移统计) · [L4 技术总账](TECH_STACK.md)

## 多服务 OpenAPI 实测

八个独立 Spring MVC 服务以隔离配置实际启动。Springdoc 3.2.1 生成的描述汇总为 27 个操作，覆盖目录、搜索、图谱、资源、权威、助手、规划和生产。实测未认证 401、缺少文档 scope 403，目录关闭开关后返回 404。重新采集通过结构基线，缺少一个服务及更改响应结构均被检测。证据为 `.runtime/bizatlas-v2/l5-openapi-proof.log`、`l5-openapi/assembled.json` 和 `l5-openapi/receipt.json`。

V2 CI 的基础 smoke 启动目录及搜索服务，比较固定读取基线。本机同命令通过采集权限、缺失操作、真实缓存和追踪回归。证据为 `.runtime/bizatlas-v2/l5-openapi-ci-smoke-final.log`。全服务、启用条件写入口及 Gateway 路由型接口的自动兼容基线仍待验收。 [采集契约](CONTRACTS.md#多服务-openapi) · [基准文件](../../../v2/contracts/openapi-reference-read.json)

新增模型工具入口后，以本机九服务重新采集。八服务各回查匿名 401、无文档权限 403、授权 200，发布的操作合计 28，助手由 4 增至 5。证据 `.runtime/bizatlas-v2/product-model/nine-process-regression/receipt.json`。

## Flyway 逐库迁移与回读

使用隔离 MySQL 8.4.11 和实际制品，验证 Catalog 空库由 V001 建设、R81 中 175 个目录模块读取、错误校验和阻断、恢复后重验及独立逻辑恢复。Reconciliation 以历史 `7f31691` 的 V001 制品写入并升级至 V004，验证新旧制品混合读写及排队、历史尝试次数、校验和恢复与独立数据库回读。Flyway 在这两个模块的逐库验收达到 L5。证据为 `.runtime/bizatlas-v2/business-closure/parallel-l5/flyway/run-ac057cc1/receipt.json`。

## 收尾验收证据

| 范围 | 本轮回执 | 对应的剩余验收 |
| --- | --- | --- |
| MySQL、MyBatis、Gateway、Keycloak 与 Spring Security | 双库任务读写保护、三角色分工、同令牌撤权、浏览器实际 OIDC 与 CSRF、正式清单更新及失败回滚 | MySQL 逐库增量及灾备。Gateway 和身份需多实例、全部角色和会话故障切换。 [权限](LOCAL_RUNTIME.md#组织账号与-production-授权) |
| RocketMQ、Outbox、JSON Schema、Elasticsearch 与 Neo4j | 在线正式来源撤回同 UUID，索引故障后原位点恢复，重启后回读两投影持久记录 | 消费及 Outbox 的持续混合负载、缓存和助手的共同水位。JSON Schema 维持 v1 生产消费的回归证据，跨版本共存须有下一契约的真实验收。 [共同水位](RECONCILIATION_VERIFICATION.md#正式联合发行撤回的跨投影回执) |
| OpenAPI | 在启用治理写入的 Authority 验证新角色 GET、PUT 和 Production 工作台的权威权限回读描述，以及文档 scope 拒绝 | 网关及其他服务的条件路径兼容、全契约 CI 检查。原八服务基线继续有效。 [契约](CONTRACTS.md#组织账号和应用角色) |
| Redis 与 Caffeine、Nacos、MinIO、XXL-JOB 及可观测性 | 复用已核适用的现行缓存故障、启动配置回滚、精确 PNG 恢复、对账调度及 HTTP 链路回执 | 依次验证跨实例撤回缓存、注册失联和配置热刷新、全量对象灾备、实际调度补偿与异步消息追踪。 [技术明细](TECH_STACK.md#技术栈明细) |

本轮无新增 L5。组件等级和总数见总账，正式切换沿十项门禁核对。 [正式切换门禁](PROGRESS_STATE.md#正式切换门禁统计)

## 产品建设批次验证

依据代码、配置和契约的改动范围，复验权威角色、Production、Gateway、正式治理、Search 和 Assistant。RocketMQ、Outbox、Neo4j 及资源的原部署与事件契约沿用现有回执。正式多关系复用的本批回执覆盖同一撤回事件及权威读取，跨投影的原有证据见对应验收文档。

| 技术范围 | 本批证据 | 下一份完整验收 |
| --- | --- | --- |
| MySQL、MyBatis、Gateway、Spring Security、Keycloak | 独立双库分域任务读写和失权，1280/390 px 的真实 OIDC 工作台，正式嵌套集合原子发行及回滚。 [运行验收](LOCAL_RUNTIME.md#组织账号与-production-授权) | 团队审核、发行及会话故障切换，按数据所有权独立验证恢复和容量 |
| Elasticsearch、SmartCN、HTTP 客户端 | 三个发行的新旧分页结果一致，36 项真实 HTTP 回归，包含撤回、失权、失效游标、历史和依赖停机。权威回执缩小约 65%，短测 P95 均低于 600 ms，双快照 120 轮 P95 门槛仍未通过。 [检索验收](SEARCH_VERIFICATION.md#分面回执瘦身与词项覆盖试验) | 完整容量、冻结留出、获准真实向量和深度检索 |
| Spring AI、Tool Calling、OpenAPI | 受控模型的缺失、超时、部分结果和 403 中止。真实 Assistant HTTP 验证兼容查询参数及生成的 OpenAPI。 [助手验收](ASSISTANT_VERIFICATION.md#多工具故障降级) | 混合多工具答案、获准真实 DeepSeek 质量及供应商账单，其他条件接口的运行契约兼容 |
| Redis、Caffeine、Gateway、OpenTelemetry | 16 并发同键单次 MySQL 回源、新实例从 Redis 回读、Redis 断连返回同一授权发行。双网关 Redis 共享主体预算、全文与模型配额隔离、429 及父子 span 复验通过。目录与搜索运行时 OpenAPI 聚合通过 | 跨实例知识撤回、混合写入、异步消息及告警演练 |
| Flyway、JUnit、Testcontainers | V2 全 Maven 26 项通过，包含真实 MySQL 测试及 V001 至 V004 迁移回归。Java 错误门禁、前端默认和 V2 构建、Compose 配置解析通过 | 继续覆盖这些技术的后续变更 |
| Java / Temurin、Docker / OCI | 10 个 `linux/arm64` 镜像逐个核对非 root 用户、容器内 Java 21 和实际 JAR 摘要。回执 `oci-arm64.jsonl` | 同一容器拓扑的业务、混合负载和故障恢复 |

证据目录 `.runtime/bizatlas-v2/product-completion/`，Maven 为 `full-java.log`，搜索权限回归为 `search-regression-6b943cbb/receipt.json`，助手 HTTP 及 OpenAPI 为 `assistant-http-a0c76537/`，基础及配额复验为 `foundation-current.log`、`quotas-current.log`。本批技术等级保持 7/52 项 L5。


## 产品闭环续批验证

| 路径 | 已验 | 剩余 |
| --- | --- | --- |
| 团队双库 | 当前作者保存及送审，按领域的独立审核及团队模块发行，精确草稿修订验收、重复回执、同令牌撤权及撤回。团队发布和撤回的参考投影出箱均为零 | 真实组织及全角色业务试点 |
| 正式治理 | 两条新增关系和两个集合共同提交、独立复核、审核失效、原子发行、写失败回滚及已发行节点撤回 | 真实 E2 及目标拓扑的同次撤回 |
| 分面与术语 | 隔离 MySQL、Elasticsearch、Search 和网关复验 40 项。十主体双快照四场景 P95 低于 211 ms，冻结应用集和留出按原规则评分 | 独立题质量、真实向量、长时与目标数据规模 |
| 关系问答 | 真实 MySQL 会话、受控图谱降级及撤回、合成资料的真实 DeepSeek 综合回答和精确引用 | 真实独立答案、全角色及各工具组合、账单对账 |
| 工程 | V2 全 Maven 26 项通过，含 Testcontainers 的 MySQL 对账；V1 默认 Maven 16 项通过、1 项跳过；默认和 V2 前端构建、设计检查与 Java 错误门禁通过 | 平台目标环境、全容器联动及长时故障演练 |

依赖、配置、业务与运行证据按 [技术总账](TECH_STACK.md) 原行维护。本轮复算 2 项 L3、43 项 L4、7 项 L5。验证日志目录 `.runtime/bizatlas-v2/product-completion-phase2/`。参考业务的 RocketMQ、Neo4j、S3、Redis、Nacos、OpenTelemetry 与限流已有的有效回执由原章节承接，等级变化以各项完整验收为准。

## 剩余工程集中验收

Jackson 3 从 L4 到 L5。两版独立运行的 Authority 在同一隔离 R81 数据上各通过六项 HTTP 验收。旧请求在两版均保持发行、策略修订及精确引用。带新增结构召回字段的请求在旧版仍返回原有结果，在新版返回已获授权的前缀。两版都拒绝不完整 JSON、非法稳定引用、显式空布尔值和数组偏移。此批沿用已验的正式发行、历史重放和事件 JSON 范围。回执 `.runtime/bizatlas-v2/engineering-closure/json-contract-85df5528/receipt.json`。52 项中 L3 两项、L4 四十二项、L5 八项。

| 专项 | 本轮可复用或补齐的证据 | 仍需证据 |
| --- | --- | --- |
| 数据库与事务 | 对账 Testcontainers 启动异常后最终通过。同一组断言也在新建隔离 MySQL 8.4.11 库通过，覆盖 Flyway V001 至 V004、租约、并发补投和执行恢复 | 跨库真实角色写入、完整增量、目标数据库连接容量与灾备 |
| 缓存与消息 | 同一正式撤回前后两实例权威分面和助手历史回执，原 Broker 消息带动 Search、Graph 同位点确认。重启后回读两处失效记录。 [共同水位](RECONCILIATION_VERIFICATION.md#正式撤回的双实例缓存和助手回读) | 当前 Outbox 仍待发送确认。两实例长期热点、共享 Redis 故障尾延迟、目标拓扑写入、队列及对账混合运行 |
| 微服务与运行 | `88a83dc` 的 V2 CI 通过十个 AMD64 容器内的 JAR 摘要、运行用户和 JVM 核验。本机当前 Gateway 的 ARM64 制品核验通过。V1 `15173` 回读 R81 | 全服务独占运行、路由与实例切换、限流与长时混合、目标资源和故障恢复 |
| 搜索与 AI | 搜索 14 项 HTTP 核验通过。R81 应用集前四 33/80，留出 0/4。共享环境 R81 P95 1,725–2,288 ms。助手组合本地规划、复算、规则条件、知识及图谱，支持回放失权 | 600 ms 门槛、段落召回与实际排序收益、百炼和 DeepSeek 真实数据授权、独立评测、全角色及费用回执 |
| 存储、任务及观测 | 继承 S3 原件恢复、真实 XXL-JOB 对账、目录至 Authority 的既有运行证据 | 全量媒体、更多工作台任务类型、HTTP 至消息的共同追踪、端到端指标及告警恢复 |

实际对账断言的回执为 `.runtime/bizatlas-v2/engineering-closure/reconciliation-direct.log`。交付边界与独立验收输入见 [业务方操作清单](PROGRESS_STATE.md#独立验收的业务方操作清单)。

主线代码 `88a83dc` 的 V1、V2 CI 均通过。V2 本机范围为 26 项 Java 测试及未改动对账模块的同组 Testcontainers 与隔离 MySQL 断言。默认和 V2 前端构建、Java 错误门禁、浏览器桌面与窄屏均通过。 [V1 CI](https://github.com/lirji/BizAtlas/actions/runs/47254921075) · [V2 CI](https://github.com/lirji/BizAtlas/actions/runs/47254921016)

## 独立验收准备批次

| 范围 | 本轮通过 | 仍需验收 |
| --- | --- | --- |
| 组织与跨库业务 | 真实 Keycloak 七测试账号，包括六类权限角色及其他领域对照。独立 Authority/Production 两库共 78 项回执，覆盖登录、建档、编辑、送审、发行、撤回、失权及重放拦截 | 完整六类身份浏览器矩阵、团队试点、正式身份映射与目标拓扑。 [角色验收](LOCAL_RUNTIME.md#独立团队工程验收) |
| 治理消息与投影 | 原撤回 UUID 的实际 Outbox 确认、空批重跑、Broker 重复、两类读侧分别重启、共用位点和持久化幂等 | 多副本长时混合、故障补偿与共同水位。 [撤回补发](RECONCILIATION_VERIFICATION.md#独立验收批次的撤回补发) |
| 独立评审与授权 | 八项 R81 候选的精确 MySQL 成员及来源登记一致。封存题格式、逐题排名、助手引用和同稿摘要用构拟 HTTP 回执通过 | 独立题与评分、E2 具名复核、模型字段和预算签收。 [独立评审](INDEPENDENT_EVALUATION.md) · [授权](MODEL_AUTHORIZATION.md) |
| 本机资源与搜索 | 实测 Docker、JVM 和 MySQL 预算。R81 分面链路短测，1、10、20 并发关键词最高 P95 为 115、148、299 ms。R80/R81 Gateway 双快照跑 1,920 次，所有关键词 P95 低于 600 ms | 独立相关性、长时混合和目标拓扑。 [资源和恢复目标](CAPACITY_VERIFICATION.md#32-gib-本机资源预算与预演) |
| 双实例缓存与本地助手 | 20 并发下固定目录 L2 超时、MySQL 回源、两实例精确回读和恢复，270 次请求。六类测试主体在实际 Assistant 上按 scope 放行或拒绝，配合 MySQL 三个会话回合验证本地综合证据 | 真实模型综合答案、业务角色浏览器、生产条件下权限及缓存混合负载。 [缓存回执](FOUNDATION_VERIFICATION.md#双实例-redis-超时与恢复尾延迟) · [助手回执](ASSISTANT_VERIFICATION.md#六类测试主体的本地助手验收) |
| 数据及灾备 | 896 MiB 的独立 MySQL 8.4.13 恢复冻结 R81，重启重导 35 张表零差异 | V2 分域增量、对象、投影、端到端写权回退及合格环境 RTO。 [影子回读](SHADOW_VERIFICATION.md#受限-mysql-容器重启回读) |

本轮按原门槛复算仍为完整迁移 14/18、L5 8/52、正式门禁 1/10。各技术待验条件逐项维护于[技术总账](TECH_STACK.md#技术栈明细)。

## 工程验收集中收尾

OpenAPI / springdoc 达到 L5。以隔离 MySQL 和临时签发者逐个启动八个服务，实际采集 105 个路径和 117 个操作，覆盖正式治理、草稿与工作台、规划写入、对话历史、助手起草及发布态搜索。各服务返回匿名 401、错误 scope 403、文档 scope 200。真实 Gateway 的 20 个参考转发操作均核对了路由、必要 scope、JWT 传递和客户端身份头清除，下游探针提供接收回执。完整基线进入 V2 CI，继续核对原目录和搜索读取基线。业务事务沿既有浏览器和真库证据验收。 [运行验证脚本](../../../v2/scripts/verify-openapi.py) · [版本化基线](../../../v2/contracts/openapi-complete.json)

Spring Cloud LoadBalancer 达到 L5。真实 Nacos、网关和三个隔离目录制品核对同发行分流、正常下线、进程退出及换端口重新加入。新旧两阶段的 40 次请求均为 20/20 分流，退出后的 24 次请求全部落到存活实例。异常退出阶段约 1.17 秒恢复到单实例，短暂返回受控 503。目标控制面失联、跨写服务和长时容量仍按对应技术验收。 [分流证据](FOUNDATION_VERIFICATION.md#同发行多实例分流与故障摘除)

组织与正式治理复用已有 R81 隔离实测。组织账号页六类角色浏览器证据已归档，团队试点待具名签收。正式治理的原撤回事件已核对 Outbox 确认、Search 和 Graph 持久位点及两个实例的缓存回读。真实领域 E2 与目标拓扑持续共同水位列入现有门禁。 [角色](LOCAL_RUNTIME.md#独立团队工程验收) · [事件](RECONCILIATION_VERIFICATION.md#独立验收批次的撤回补发)

逐项等级为 L3 两项、L4 四十项、L5 十项。业务完整迁移 14/18，正式切换 1/10。真实 DeepSeek、百炼 Embedding 和 Rerank 本批调用为 0。目标环境的启动、全容器峰值及两小时混合负载需同一拓扑实测。原双快照关键词 P95 最高 432 ms，保留为短时证据。 [剩余条件](TECH_STACK.md#技术栈明细) · [质量与评审](INDEPENDENT_EVALUATION.md) · [资源](CAPACITY_VERIFICATION.md#32-gib-本机资源预算与预演)

| 尚待完整验收的业务链路 | 下一项证据 |
| --- | --- |
| 数据访问与缓存 | 分域目标库的数据转换和逐类对账，MyBatis 角色并发，Hikari 池等待与总连接数，Caffeine/Redis 持续热点、尾延迟和回源预算 |
| 可靠消息及调度 | RocketMQ 与 Outbox 多实例故障及长时共同水位。JSON Schema 需下一实际契约版本的新旧收发共存。XXL-JOB 需重建、导入、质量和补偿的实际任务接入及重试回执 |
| 服务治理、身份及资源 | Nacos Discovery 已验目录控制面失联及恢复，待目标的跨服务和持续容量。写服务寻址和调用预算，Gateway/Resilience4j 的慢依赖隔离、Bucket4j 分租户及任务预算。Keycloak/Spring Security 完整角色及身份迁移，MinIO 全量媒体及对象恢复 |
| 观测、运行与交付 | 补 MQ、任务与助手的日志、父子 Span、指标和告警，实际采集全容器资源、两小时混合负载及整套恢复。Web、浏览器、JVM 和 OCI 各沿制品与环境条件复验 |
| 搜索及模型 | 搜索 ES/Lucene/Neo4j 独立质量、持续投影和目标容量。Spring AI 与 DeepSeek 的真实综合工具、业务规则及精确引用，百炼和专业重排需逐服务授权和实际质量对照 |

本批改动的 T1 包含 Java 错误治理、搜索与助手模块测试。T2 保留真实运行契约、授权检索和双实例分流。T3 复用未受改动影响的六类账号、正式撤回及真库回执。T4 需要最终候选与独立目标拓扑。检索策略改变后重算相同历史题的相关性，外发策略改变后重做获准答案与隐私边界，修改拓扑、资源或写入路径后重验受影响的容量与恢复条件。

## 六条专线集中验收

六个子 Agent 以独立任务分支和 Worktree 分两批工作，同时节点上限为主 Agent 加三个子 Agent。首批基线 `2831d18`，次批基线 `5ecd520`。主 Agent 审查并集成六项，按需集中重跑同一隔离环境。原 52 项等级、18 项业务和 10 项门禁沿既有判定。

| 专线 | 可复用的工程证据 | 保留的验收条件 |
| --- | --- | --- |
| 组织权限 `4d6f838` | Production 生成前和写回前复核两种权限。4 项受控测试覆盖领域收窄、事务和幂等。隔离 Keycloak 与 Authority/Production 双库 80 项 HTTP 回执，同令牌保留编辑与乙域后，甲域旧任务生成返回 `PRODUCTION_TASK_MISSING` | 真实具名团队、最终角色组合和目标多实例会话，正式领域签收另核 |
| 搜索 `e44ec72` | 独立诊断沿授权游标最多检查 500 位。构拟 HTTP 核对第 32 位、版本和策略变化，前四门槛保持。真实 R81 MySQL、Elasticsearch、Authority 与 Search 通过 12 项结构化核对，APS 与 PLM 同进前四。历史应用集前四 33/80，旧留出前四和前二十均为 0/4 | 新封存题及独立判分，目标拓扑的分档和长时尾延迟 |
| AI `7e73964` | 9 项助手边界用例。实际 Assistant 和隔离 MySQL 加受控权威服务取得 28 项 HTTP 回执。授权变化时普通、SSE 同键和历史详情仅隐藏公式，原知识、项目及图谱可继续按各自权限回读 | 获准真实问题、真实模型综合答案、逐题业务判分与预算签收 |
| 数据与消息 `6b1d5b0` | 4 项目录对账确认用例。真实 MySQL、RocketMQ 与 Elasticsearch 复验拒绝、续读与 175/175 模块对账，Broker 位点 3/3、积压为零，重复消费无新增收件记录。双目录实例用隔离 Redis 复验 12,870 项请求，验证超时回源和恢复。 [物理位点](RECONCILIATION_VERIFICATION.md#目录对账的-broker-位点确认) | 目标混合负载、跨服务持续共同位点、分域增量及对象和投影整体恢复 |
| 治理与观测 `bffa013` | 真实 Gateway 对 6 个目录慢请求返回约 1.24 秒的受控 503，并发图谱旁路为 9.3 ms。开路快拒 10.4 ms，约 5.23 秒回探恢复，验证 401、403 与身份头边界 | 跨服务与写路由的完整隔离，MQ、任务及 AI 日志、链路、指标及告警 |
| 部署及质量 `da47f62` | 5 项资源采样和预检用例，验证候选限额去重、共享网络和重启拒绝。实际共享环境预检拒绝，只有两个服务已有 Compose 应用定义 | 十个 Java 应用与 Web 和基础设施的完整容器拓扑、两小时混合负载及灾备回退 |

T1 使用实际 V2 Maven reactor，38 项均通过，含真实 Testcontainers MySQL。Java 错误门禁、2327 张知识卡的静态验证和 5 项 Python 资源用例通过。T2 区分实际服务、真实依赖和受控 HTTP 回执。T3 复用与本轮变更无关的六类浏览器、R81 来源和正式撤回证据，重做受 Production 和助手改动影响的 HTTP 权限链。T4 全容器、独立目标环境、长时位点及灾备保持待验。证据根为 `.runtime/bizatlas-v2/batch-validation/`。变更搜索排序或知识引用使相应冻结题失效，改授权使角色及披露回执失效，改拓扑或资源预算使长时、恢复和切换回执失效。 [技术总账](TECH_STACK.md) · [真实试点与正式门禁](PROGRESS_STATE.md#独立验收的业务方操作清单)

## 多 Agent 持续验收

从 `f8a81d1` 接续。专线按既有领域边界使用六个独立工作树，每批至多三个活跃 Agent。主线按共享依赖顺序安排真实运行窗口。完整业务迁移 14/18，L5 11/52，本轮新增 Nacos Config，正式切换 1/10。

### Nacos Config 实时配置验收

使用启用鉴权的独立 Nacos 3.1.1、真实 Gateway 与受控目录上游。同一 Gateway 进程从配置中心读取 4,500 ms，在线发布 500 ms 后原在途请求按捕获的旧预算约 680 ms 成功，新慢请求约 536 ms 返回既有 503。非法值、额外配置项、删除配置及控制面停机均保留最后有效值，请求约 516–525 ms 返回受控 503。真实 Nacos 重启回读持久化配置，发布 2,000 ms 后慢读约 858 ms 成功，再回滚到 500 ms 后约 520 ms 返回 503。逐次记录实际生效配置与摘要，未打印配置凭据。Gateway 与 Nacos RSS 分别约 266 MiB、526 MiB。

组 `BIZATLAS_V2` 中的数据项 `bizatlas-v2-gateway-catalog-budget.properties` 只接受 `bizatlas.gateway.catalog-read-response-timeout-ms`，有效范围 200–5,000 ms。现有读路由授权及外层超时继续生效。此次补齐既有启动配置、热刷新、坏配置和控制面恢复条件，Nacos Config 升 L5。Nacos Discovery 在完整拓扑仍须验证所有注册服务的摘除、恢复和持续容量。治理起草另使用 Resilience4j 的实例级非排队并发许可，回环验证受控 503、读取旁路、401 优先、客户端取消释放及原幂等键重放。其他写链路及长时隔离继续验收。

复现入口 `v2/scripts/smoke-nacos-catalog-budget.py`。原始回执位于治理工作树 `.runtime/nacos-hot/run-04/receipt.json`。对应交付提交 `5fa348a`、`ef04a48`。

### 专线任务和集成边界

| 专线 | 本轮验收或关闭 | 继续验收 |
| --- | --- | --- |
| 业务与权限 | 统一编辑、读者和管理员的全域授权语义，保存历史命令重放与撤销。真实 Keycloak、隔离 Authority 和 Production 双库、Gateway 与 Chromium 共 7 个构拟身份、27 项回执。覆盖建档、授予、分域建批、草稿冻结、独立角色审批、指定模块探索发行、精确任务交付、即时撤权与撤回，390 px 无页级横向溢出。证据 `team-browser-3a504ede/team-governance-browser.json` | 真实团队签收、正式 E2、目标多实例会话与长时权限恢复 |
| 搜索 | 在线 150 候选解决旧版遮蔽，仍只向索引发一次请求，授权最多六批且共用 5 秒预算。12 项模块回归。真实 Elasticsearch 和独立 Authority 再跑 12 个 HTTP 用例，双系统候选通过。R81 应用集前四 33/80、前二十 58/80，既有留出 0/4。独立入口回读精确正文并记录原名次、响应状态和可计分名次 | 新的独立题、实际排序质量和长时 P95 |
| AI | 回环验证所有工具参数在首次读取前统一核验。独立答案报告校验实际前三条引用的可读性，保留显式引用、失权及失败。当前 Assistant 与真实 MySQL 复验原 28 项，受控权威响应覆盖本地工具、六类角色、复算失权和会话回放。真实 DeepSeek 新调用 0 | 获准数据、账单、独立完整答案评分及真实综合工具 |
| 数据与消息 | 对账 Outbox 保留 Broker 投递失败和延期登记异常。隔离 MySQL 观察到两个 Catalog 并行占用 12 条 SQL，单独饱和的最慢超额回复为 18.54 ms。Redis 超时下的回源限额候选影响正常可用性。交付制品采用原目录路径，真实 Redis 两副本三阶段 6,480 次回归全部符合预期。 [目录候选](FOUNDATION_VERIFICATION.md#双-catalog-实例的回源预算候选) | 全应用连接池与长时尾延迟，治理、缓存、消息持续共位和分域追平 |
| 服务治理 | Nacos Config 升 L5，治理起草按既有 Resilience4j 接入在途保护。 [实时配置及恢复](#nacos-config-实时配置验收) | 服务发现全拓扑、统一写路由保护、租户配额及 MQ 到 AI 的可观测性 |
| 部署与质量 | Compose 计划与真实容器两阶段预检，识别 25 个必需角色、实例数、资源、网络与卷。实际旧预览配置缺 23 个角色并使用共享网络，预检拒绝启动全拓扑。新增规划只读 Compose，静态确认隔离 MySQL、Authority 与 Planning，合计 1,856 MiB。本机预检还差约 736 MiB，三容器待实跑。R81 32 个原件在隔离 MinIO 全部完成备份、恢复和摘要对账。 [资源与容量](CAPACITY_VERIFICATION.md#本机分时与独立-linux-窗口) | 完整环境、两小时混合负载、持续共同位点和全链路灾备回滚 |

可重跑的角色验收入口为 `v2/scripts/smoke-team-governance-browser.py`。该回执只使用构拟身份，真实人员复核通过 [E2 候选](E2_REVIEW_CANDIDATES.md) 及 [逐题独立入口](INDEPENDENT_EVALUATION.md) 签收。命令输出及验收脚本结果以 `.runtime/bizatlas-v2/parallel-closure/` 为根。

T1 在交付代码上使用干净的 Maven reactor，51 项通过，含真实 Testcontainers MySQL。Python 15 项、Java 错误编码门禁、2,327 张知识的静态验证与默认及 V2 两种前端构建通过。执行日志见本轮证据目录。T2 重验搜索、助手和配置故障。缓存回源限额保留为隔离研究，交付按原目录路径。受控依赖与真实 MySQL、Elasticsearch、Nacos 各按回执标记。T3 在真实隔离 Keycloak、两个应用库及浏览器流程重跑团队治理。T4 延用两轮 35 表零差异与既有同次撤回的搜索、图谱实际位点，本轮新增对象恢复；目标跨域增量、连续共同位点、全应用长时资源和整套灾备继续待验。涉及排序与引用的变化使原独立分数只适用于历史候选，当前候选需新的独立签收。

## 验收阻断解除与技术集中收尾

以下为调整前的集中验收，专用 Linux 是该批规程条件。 [现行本地基线](CAPACITY_VERIFICATION.md#本地目标环境与容量验收)

以 `5021668` 的业务 14/18、L5 11/52、正式切换 1/10 为起点。已补 MCP 同一调用者令牌、拒绝和成功审计，真实 STDIO 制品和独立 R81 Authority/MySQL 均有回执。MCP SDK 升 L5。当前业务 14/18、L5 12/52、正式切换 1/10。按[逐项技术阻断](TECH_STACK.md#剩余技术验收分类)保留 40 个待验单元，独立可继续实施的 XXL-JOB 仍需其他既有业务任务接入与失败恢复。

部署、数据和治理使用原有独立工作树。主线集成专属 Compose、镜像和资产冻结、全服务健康、角色回合和权限失效、共同位点、两小时负载、容量样本、分域恢复/追平/回退及验收汇总。28 容器静态校验通过，内存硬限额 21.09 GiB，含预留为 22.84 GiB。本机 Docker 为 4 vCPU、11.67 GiB，完整拓扑最低预算仍差约 11.18 GiB，计算基于候选下界。Linux 预检按资源、主机和项目权限拒绝启动。

| 分层 | 新证据 |
| --- | --- |
| T1 | Python 35 项通过。Java 错误门禁及 TCP 固定转发的半关闭、断线、恢复通过。候选十个 JAR、35 个 Web 文件、输入与 Compose 摘要均复核通过。搜索封存校验拒绝超过权威无符号整数上界的引用版本 |
| T2 | STDIO 十个只读工具注册，同一凭据的三个入口、拒绝和恢复、旧令牌冲突拒绝启动。实际 Authority、独立 MySQL 和签名 JWK 核对绑定及未绑定主体。独立 Keycloak 8 个构拟身份的 issuer/sub/scope 实测。隔离 MySQL 单事务真实插入、更新、删除，重放零写，冲突保留原内容。冻结 R81 源恢复 35 表，Authority 27 张基表入库并创建 V001 身份绑定表。共享 Docker 查询开始超时后，在 V002 建表前停下本试验 MySQL。完整四域对账中止，保留卷与回执 |
| T3 | 构拟业务回合、双实例权限与缓存工具已准备。沿已有回执保留浏览器和原 Broker 物理位点解析。当前候选完整 Linux 浏览器、跨投影恢复和具名业务待验 |
| T4 | 独立拓扑的静态预算可复算。全服务实际启动、两小时混合、端到端对象与消息恢复、切流预演和正式写入权交接等待独立 Linux |

本轮模型外发调用为零。后续直接由[用户操作入口](PROGRESS_STATE.md#独立验收的业务方操作清单)提交具名身份、E2 复核、独立评测、模型授权和专用环境。 [运行手册](CAPACITY_VERIFICATION.md#独立-linux-集中验收)

工程候选 `1226da4bf0f9` 已通过 SSH 快进远程 `main`。候选目录与本机证据位于 `.runtime/bizatlas-v2/acceptance-closure/`。R81 源恢复与停测阶段查看 `.runtime/bizatlas-v2/concentrated-acceptance-final/data/`。V2 CI 通过。候选的首次 V1 CI 在临时测试 MySQL 绑定 `33308` 时发生冲突。CI 改为由 Docker 分配专用回环端口，测试 JDBC 从当前容器实际映射取址。已在独立轻量容器实测分配与回读。V1 日常仍以 `15173` 回读 R81。 [首次 V1 CI](https://github.com/lirji/BizAtlas/actions/runs/47299076394) · [V2 CI](https://github.com/lirji/BizAtlas/actions/runs/47299076381)


## 原生探索批次 R82

本批以 R82 原始审核字节、真实权威数据库及 RocketMQ 事件核对分阶段回执。独立探索复核按真实人员和正式冻结记录登记。候选台账保存现场验证与 15173 的发行状态。 [R82 原生批次](KNOWLEDGE_R82.md#原生批次发行计划)

### 探索批次审核模式

在隔离环境用旧 Authority 制品按原 SHA-256 提交 R82 并生成批次 `1`。MySQL 8.4.11 执行 V009 后，批次号、待复核状态和 2,778,159 字节冻结清单逐字节一致。历史独立审核决定及其幂等回执继续可读。企业模式拒绝送审人及同自然人的别名账号。个人模式校验具名原送审人、当前全域管理权限、冻结摘要、结构化检查材料及本人确认，拒绝错配摘要、有阻断问题及缺少授权的请求。通过的个人决定在数据库保留真实确认人及 `PERSONAL` 审核模式，独立复核人为空。

同一批次以实际 Java 服务、RocketMQ、Elasticsearch、Neo4j、Redis 和原件读取走完预装、发行、撤回。图谱回执缺席时拒绝发行。三个 Outbox 事件均获 Broker 确认，目录、搜索、图谱和媒体各保留三个回执，共 12 个。发行审计记录 `PERSONAL` 和显式确认，切回企业模式拦截个人发行，同时保留撤回恢复能力。隔离探索头由 R81 到 R82 再回到 R81，R82 新内容随撤回停止披露，R81 原件继续可读。

Authority Maven、31 项运行配置测试、真实 Compose 渲染、前端构建与设计检查、桌面和 390 像素 Chromium 测试通过。关键权限、身份、锁、幂等与模式切换经 XHigh 独立代码审查。工程证据在 `.runtime/bizatlas-v2/batch-review-modes/`，隔离运行回执在其 `r82-integration/` 子目录。正式 `15173` 健康，R82 审核单 `1` 仍为 `SUBMITTED`，探索头 R81，批次 Outbox 为 0。 [个人续作及正式签收条件](KNOWLEDGE_R82.md#个人建设模式续作)


## V2 AI 多模型与检索专项

应用通过同一 Spring AI BOM 接入两家生成供应商，语义索引复用 Elasticsearch 独立投影。受控生成、费用硬停、准确权限、浏览器历史及选项通过；同 R81 有冻结题逐题、开发题和 13 项独立语义工程验证。真实外部费用与外发为零，独立专业答案及真实语义增益待验。技术维护分母为 53，L5 继续为 14。 [专项及证据矩阵](AI_SPECIALTY.md)

R81 续批完成受控生成、检索逐题复现和独立代码审查。真实语义增益及独立业务答案仍待验收，正式启用保持原门槛。 [续批实测及受控范围](AI_SPECIALTY.md#r81-实际模型与检索质量续批)

## R81 全库语义与可信答案

Search 32 项、Assistant 37 项 Maven 测试和 Python 130 项回归通过，V2 前端设计检查与构建通过。独立审查已复核逐片授权、原费用账本和权威原句披露。真实隔离 MySQL、Gateway、Keycloak、Assistant 和 Elasticsearch 完成精确金额、当前权限及工作台回归。真实生成后的算例错配另用原 32 份回执做确定性本地重放。正式入口启用条件以真实向量、完整业务评测和部署签收为准。 [专项验收与回执](AI_SPECIALTY.md#r81-全库语义和可信答案)

## R81 业务任务质量与工具选择

业务题工程逐条评分、冻结检索、真实供应商对照和受控工具运行见 [本批实测](AI_SPECIALTY.md#r81-业务任务验收与工具编排)。正式环境继续按既有 R81 验收。真实端到端工具结果、34 题同版完整分及独立新题继续按原准入门槛核对。

## 会话记忆与上下文

真实 MySQL 及 Assistant HTTP／SSE 的隔离回执见 [会话记忆验证](ASSISTANT_VERIFICATION.md#v2-会话记忆隔离验证)。正式环境变更待单独签收。

## AI 记忆、任务与本地工具闭环

个人候选、团队分享和持久化参考任务使用独立 MySQL 8.4.13。Assistant V001 至 V010 顺次完成迁移。项目续作用真实 Planning 权威修订和 Authority 撤权走查。团队通过实际 Gateway、Assistant 和 Authority 核对授权及并发撤权。任务在真实 Assistant 进程强制终止后续领，精确知识和图谱端点使用回环契约。严格复验慢正文的结束时限及拒绝状态保留。 [记忆和任务实测](AI_MEMORY.md#记忆与业务能力闭环)

APS 本地回环与 D12 R81 冻结资料补测分别留档。历史质量与模型供应商验收沿原口径，正式入口继续使用已有 R81 制品。 [工具及质量实测](AI_SPECIALTY.md#记忆与业务能力闭环评测)

## AI 实际使用与业务答案优化

开发预览实际 OIDC 与 Chromium 回归通过。候选在 Gateway 和 Assistant 使用既有安全与持久化路径，复验正式开关、个人记忆与参考任务。正式制品、候选状态和运行回执见[分批发布候选](AI_MEMORY.md#实际使用与分批发布候选)。

冻结 R81 答案复评仍为 5／34，规则 40 通过、50 缺失、9 未测。六笔独立真实模型对照和逐题故障归因见[业务答案集中优化](AI_SPECIALTY.md#r81-实际使用与业务答案集中优化)。APS 实际供应商返回用量但未生成可执行计划，截断拒绝及三个本地工具、精确原文和有向关系经受控回放验收。 [APS 复验](AI_SPECIALTY.md#aps-真实模型与本地工具复验)

## R83 正式恢复与搜索答点发布

两批部署均完成项目锁内资源预检、镜像内制品核对、身份绑定复核、原卷 UUID 与发行核对。35 项正式启动器测试覆盖资源不足、缺完整交接回执及实例变化时保留在线服务。主线代码在任务分支通过 [V2 CI](https://github.com/lirji/BizAtlas/actions/runs/48971864458) 和 [BizAtlas CI](https://github.com/lirji/BizAtlas/actions/runs/48971864459)。实际业务入口、写入验证范围、回退与观测数据见[正式回执](PROGRESS_STATE.md#r83-正式恢复和两批上线)，检索质量见[三次同题复测](SEARCH_VERIFICATION.md#r83-正式入口同题复测)。本轮沿用原验收等级。

### R83 题设试算与交接取证

本机 106 项 Assistant 测试和两条浏览器契约测试通过。对真实隔离同步回执用受控历史接口在 1440、390 像素回放，核对试算、确认条件、来源、银行回执和横向溢出。未覆盖真实登录、历史落库、模型或正式启用。[复核范围与逐题证据](AI_SPECIALTY.md#r83-题设试算与交接取证)

### R83 排程零容量与题设边界

Assistant 129 项测试通过。隔离同步及流式回执复核排程正常、零容量和缺权分支。Web 沿用已有制品回放，未重测 OIDC 或历史落库。[验收明细](AI_SPECIALTY.md#r83-排程零容量与题设边界)

### R83 发布核验与发票余量

Assistant 147 项测试通过。隔离同步和流式工具及选句逐项对照，授权撤销、跨行、不闭合数量和未知试算类型另验。Web 以受控历史接口回放真实回执，未重测 OIDC 或历史落库。[验收记录](AI_SPECIALTY.md#r83-发布核验与发票余量)
