# BizAtlas V2 开发指南

[Project overview](../README.md) · [项目首页](../README_CN.md) · [贡献指南](../CONTRIBUTING.md)

[技术栈与完成度](../docs/delivery/bizatlas-v2/TECH_STACK.md) · [系统架构与实现手册](../docs/delivery/bizatlas-v2/ARCHITECTURE.md) · [服务目录](../docs/delivery/bizatlas-v2/SERVICE_CATALOG.md) · [技术验收](../docs/delivery/bizatlas-v2/TECH_ACCEPTANCE.md)

[正式本机环境与分步发布](runtime/FORMAL.md)

## 本机启动

只需验证目录搜索时，可先运行[免数据库的冒烟测试](../README_CN.md#快速开始)。需要 Gateway、精确目录及浏览器时，按本节准备数据库和身份。

V2 使用独立的 Maven 根、服务端口和目录投影。首条路径从网关查询 R81 的模块标题和定义。服务使用 OAuth2 JWT，网关和目录服务都校验 `aud=bizatlas-v2` 以及 `catalog.read`。参考目录来源是现有 V1.x 的固定发行文件。

| 入口 | 本地默认地址 |
| --- | --- |
| Gateway | `127.0.0.1:18811` |
| 精确目录服务 | `127.0.0.1:18812` |
| 参考目录搜索进程 | `127.0.0.1:18813` |
| 隔离 MySQL profile | `127.0.0.1:33337` |
| Nacos 控制台、HTTP 及 gRPC | `18808`、`18848`、`19848`，绑定回环 |

命令从仓库根目录执行。准备 JDK 21、Maven、Python 3.12+。需要在容器中启动 MySQL 或 Keycloak 时安装 Docker Compose。浏览器联调使用 Node.js 24（CI 版本，前端最低要求为 22.12）和 npm。

优先使用 dev-infra 上已配置独立库和读写账号的 MySQL。运行开发实例可使用 `isolated-db` profile，填入 `.env.example` 的数据库、OIDC 和目录快照。若使用真实 Nacos，先在独立命名空间完成管理员初始化，创建业务用户并启用 `SPRING_PROFILES_ACTIVE=nacos`。本机显式静态地址用默认 `local-static`，可测试下游连通性及回退。

启用容器 MySQL 时，根据 [环境变量模板](.env.example) 在本地创建 `v2/.env`，为隔离实例设置数据库账号和密码。启动服务前，在当前 shell 中设置 `BIZATLAS_V2_JDBC_URL`、`BIZATLAS_V2_DB_USER`、`BIZATLAS_V2_DB_PASSWORD` 和 `BIZATLAS_V2_ISSUER`。

```sh
mkdir -p .runtime/bizatlas-v2
python3 v2/scripts/export-reference-directory.py 81 .runtime/bizatlas-v2/catalog-r81.json
mvn -f v2/pom.xml verify
docker compose --env-file v2/.env -f v2/compose.yaml --profile isolated-db up -d --wait mysql
```

隔离 MySQL 默认容器 896 MiB、InnoDB Buffer Pool 128 MiB、连接上限 80。环境高峰、恢复和大批导入按专用窗口执行。 [资源预算](../docs/delivery/bizatlas-v2/CAPACITY_VERIFICATION.md#32-gib-本机资源预算与预演)

从受限本地配置注入环境变量后，分别运行 `java -jar v2/catalog-service/target/catalog-service-2.0.0-SNAPSHOT.jar` 和 `java -jar v2/gateway/target/bizatlas-gateway-2.0.0-SNAPSHOT.jar`。将 `BIZATLAS_V2_CATALOG_SEED` 指向导出的快照即可装载。相同版本和摘要可重启复用。用 [浏览器目录预览](../docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器目录预览) 联调页面，或设置 `BIZATLAS_V2_CATALOG_TOKEN` 为受信任发行者签发的只读令牌，用 HTTP 验证目录。

```sh
curl --fail --silent --show-error \
  -H "Authorization: Bearer ${BIZATLAS_V2_CATALOG_TOKEN}" \
  http://127.0.0.1:18811/api/v2/catalog/releases/81/modules/module.manufacturing.plm-change
```

成功时返回 `sequence` 为 `81`、对应的 `moduleKey`、标题和源目录摘要。 [目录 HTTP 契约](../docs/delivery/bizatlas-v2/CONTRACTS.md)

本机可使用 `python3 v2/scripts/run-local.py start` 启动三服务配置，或加 `--profile reference` 启动含权威、图谱和资源的六服务配置。在 `local-static` 下，六服务模式同时通过 18811 暴露 R81 搜索、图谱与正式登记的参考插图读取。键入 `status` 检查就绪，`stop` 停止该实例。 [运行前置与实测](../docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md)

`--profile assistant` 在参考配置上启动助手，经同一网关提供业务解释。DeepSeek 与 OpenAI 由 Spring AI 统一接入。真实调用需要独立账户凭据、地域、用途、载荷和费用审批，并匹配调用者的外发作用域。浏览器 OpenAI 和 AI 管理中心分别使用 `BIZATLAS_V2_WEB_ASSISTANT_OPENAI_ENABLED` 与 `BIZATLAS_V2_WEB_ASSISTANT_ADMIN_ENABLED`，仅在专用身份客户端为具名角色配置并批准对应 scope 后开启。缺少授权或供应端不可用时继续返回本地可复验的依据。 [模型部署与审批](../docs/delivery/bizatlas-v2/MODEL_AUTHORIZATION.md#v2-双模型部署)

`--profile full-read` 再启动规划与生产，共九个回环 HTTP 服务。配置各自的隔离库及 OIDC，按独立端口访问规划和生产。业务写入开关关闭，目录仍在启动时按同摘要安装固定投影。对账执行器使用独立 CLI。 [本机拓扑](../docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#九服务只读演练)

本机观察网关和目录时可复用 dev-infra 的 Tempo、Prometheus 与 Grafana。桥接器、看板及实际故障回放见 [V2 请求链路与运行指标](../docs/delivery/bizatlas-v2/OBSERVABILITY_VERIFICATION.md)。

`identity-local` profile 提供回环 Keycloak 联调，使用 `docker compose --env-file v2/.env -f v2/compose.yaml --profile identity-local up -d keycloak` 启动。专用 MySQL 用户只可管理自身库，导入文件、登录凭据及启动配置由操作者从受限本机文件注入。浏览器客户端使用 Authorization Code + PKCE S256、精确回调 URI、受众 `bizatlas-v2` 和约定 scope。保留 Keycloak 的 `basic` 主体映射，使访问令牌携带稳定 `sub`。将与发现文档一致的 realm 发行者设置为各应用的 `BIZATLAS_V2_ISSUER`。

## 业务服务与权限

启用知识权威库前，在目标 V2 影子副本按审批应用 [身份绑定迁移](knowledge-authority/migrations/V001__external_identity.sql)。服务使用 SELECT 账号按完整发行者与主体查绑定。仅原始影子回放可显式开启 `bizatlas.authority.fixture-bindings` 和 `bizatlas.authority.subjects`。

规划读取使用 `java -jar v2/planning-service/target/planning-service-2.0.0-SNAPSHOT.jar`。准备回环 `bizatlas_v2_planning_*` 库和 SELECT 账号，导入同版身份、授权、项目及快照，应用同一份身份绑定迁移。持 `planning.read` 令牌调用默认端口 18822。 [接口与实测](../docs/delivery/bizatlas-v2/CONTRACTS.md#规划与历史修订)

规划写入演练需设置 `BIZATLAS_V2_PLANNING_WRITE_ENABLED=true`，使用 `bizatlas_v2_planning_write_*` 同版副本。库内补齐固定发行及其成员。写入账号增加项目 INSERT/UPDATE、快照 INSERT 及策略行锁所需的 UPDATE 权限。 [规划写入契约](../docs/delivery/bizatlas-v2/CONTRACTS.md#规划创建与修订演练)

工作草稿、基准和插图读取使用 `java -jar v2/production-service/target/production-service-2.0.0-SNAPSHOT.jar`。在独立回环 `bizatlas_v2_production_*` 库恢复同版草稿、附件、基准、身份及授权，应用身份绑定迁移以及 Production 的 [V001 图片替换](production-service/migrations/V001__draft_media_replacement.sql) 和 [V002 新发行基准](production-service/migrations/V002__authority_draft_base.sql)，再启动当前制品。以 SELECT 账号运行，持 `production.draft.read` 令牌调用默认端口 18824。 [接口与实测](../docs/delivery/bizatlas-v2/CONTRACTS.md#生产工作草稿)

验证保存时显式设置 `BIZATLAS_V2_PRODUCTION_DRAFT_WRITE_ENABLED=true`，另用 `bizatlas_v2_production_write_*` 回环副本。把当前发行分类与历史精确成员纳入同版数据。验证 Authority 新发行基准需配置 `BIZATLAS_V2_AUTHORITY_ORIGIN` 指向当前回环知识权威，并在两库为同一 OIDC 主体绑定 `reference` 工作区管理员。账号补草稿及 `draft_illustration` 的 INSERT/UPDATE、审计 INSERT 和 policy clock 行锁所需的 UPDATE 权限。 [保存契约](../docs/delivery/bizatlas-v2/CONTRACTS.md#工作草稿保存演练)

正式复核及发行沿用显式开启的 Authority 治理及 Gateway 浏览器治理配置。通过 `knowledge.review.decide` 执行独立复核，通过 `knowledge.review.release` 提交发行，两者均按当前参考空间授权检查。隔离首发需要 Authority 为 `release_head` 执行 INSERT 的权限，沿用已有的清单成员、知识版本、治理和审计权限。候选及来源仍由知识权威持有。 [正式治理契约](../docs/delivery/bizatlas-v2/CONTRACTS.md#正式复核与发行演练)

验证 V2 批量导入前，在尚无回执表的 Production 写入副本应用 [V003 批次与回执](production-service/migrations/V003__draft_exchange_import.sql)。恢复副本已带同结构回执表时沿用原表及其主键。账号增加这两张表的 SELECT、INSERT、UPDATE。配置 V2 知识管理后，在 `/manage/imports` 预览带当前发行词表的 JSON 或 Markdown 交换件，确认选集并下载同作者的 JSON 回执。导入产生独立工作草稿，后续在知识管理送审。

工作台验证使用同一个 Production 写入副本。若副本缺少 `content_task`，应用 [V004 任务表](production-service/migrations/V004__content_task.sql)。来自 V1 同结构的恢复表可沿用。Production 账号需该表 SELECT、INSERT、UPDATE，并复用现有审计权限及回环 Authority 地址。启用 V2 知识管理后从 `/workbench` 或 `/manage/tasks` 使用。团队成员可经 `/account` 进入获授空间，按照当前分类目录登记本人获授领域的任务。 [工作台验收](../docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#组织账号与-production-授权)

工作台 DeepSeek 起草默认关闭。隔离验收设置 `BIZATLAS_V2_PRODUCTION_REMOTE_DRAFT_ENABLED=true`、`BIZATLAS_V2_ASSISTANT_REMOTE_DRAFT_ENABLED=true`，并将 `BIZATLAS_V2_PRODUCTION_ASSISTANT_ORIGIN` 指向同环境的回环 Assistant。作者逐次许可本次材料，结果作为 E0 工作草稿人工送审。 [模型契约](../docs/delivery/bizatlas-v2/CONTRACTS.md#deepseek-候选草稿)

将已保存助手回合交给知识生产时，设置 `BIZATLAS_V2_PRODUCTION_ASSISTANT_ORIGIN` 为已启用会话历史的回环 Assistant。调用沿原用户的 `assistant.history.read`、`knowledge.membership.read`、`knowledge.assistant.history` 及 `production.draft.write` 复核。默认不配置助手来源。 [交接实测](../docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器本机起草)

账号目录使用 `VITE_BIZATLAS_V2_ACCOUNT=true`、`BIZATLAS_V2_WEB_ACCOUNT_ENABLED=true`、已绑定的 Keycloak 主体和 `knowledge.membership.read` 权限，从 `/account` 查看当前空间。参考空间读者管理另启用 `BIZATLAS_V2_WEB_WORKSPACE_READERS_ENABLED=true`，为客户端登记可选 `identity.workspace.manage`。Authority 独立库账号另外具备 `workspace_grant` INSERT、DELETE，`policy_clock` UPDATE 和 `audit_event` INSERT。 [账号验收](../docs/delivery/bizatlas-v2/LOCAL_RUNTIME.md#浏览器账号与参考空间权限)

团队管理员沿同一账号管理开关浏览角色。团队角色写入需要 Authority 隔离治理开关。网页建档还需 `BIZATLAS_V2_WEB_ORGANIZATION_REGISTRATION_SCOPE_ENABLED=true`、由身份方按运营角色授予可选 `identity.organization.manage`，及隔离库账号对 `account`、`external_identity_binding` 的 INSERT 权限。 [角色契约](../docs/delivery/bizatlas-v2/CONTRACTS.md#组织账号和应用角色)

## 缓存与读侧投影

目录默认使用有界 Caffeine 和 MySQL。启用 Redis 共享层时，设置 `BIZATLAS_V2_REDIS_ENABLED`、独立的 `BIZATLAS_V2_CACHE_NAMESPACE` 和连接地址。需测试跨进程回读与断连时，在独立库和 Redis 上运行 `v2/scripts/smoke-foundation.py --verify-cache` 并传入快照和日志目录。

已提交发行中的缺失模块在 Caffeine 中短暂保留。通过 Spring 配置键 `bizatlas.catalog.cache.missing-module-ttl` 调整缺失项时长，默认两秒，受本地正项 TTL 和统一容量限制。未装载的发行继续回查 MySQL。

参考检索进程读取和目录相同的快照。设置 `BIZATLAS_V2_SEARCH_SEED` 与 OIDC 发行者，运行 `java -jar v2/search-service/target/search-service-2.0.0-SNAPSHOT.jar`，或运行 `v2/scripts/smoke-foundation.py --search-only` 加快照与日志目录完成本机回归。

目录向量默认关闭。获准处理指定目录后，只向 Search 和重建进程注入 `DASHSCOPE_API_KEY`。通过 `v2/scripts/rebuild-reference-search.py --embedding-origin https://dashscope.aliyuncs.com` 在隔离索引生成 1024 维目录向量。Search 使用相同 `BIZATLAS_V2_SEARCH_EMBEDDING_ORIGIN`，并启用 `BIZATLAS_V2_SEARCH_EMBEDDING_ENABLED`。在线查询需要 `search.embedding.external`，浏览器 scope 由 `BIZATLAS_V2_WEB_EMBEDDING_EXTERNAL_ENABLED` 启用，并由发行方限定角色。配置指纹用于隔离旧向量。 [检索证据](../docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md)

选择 `BIZATLAS_V2_SEARCH_PROVIDER=mysql` 可通过目录服务对照真实 MySQL。配置 Elasticsearch 时启用 Compose 的 `search` profile，使用 `v2/scripts/rebuild-reference-search.py` 在独立命名空间构建，等待发行别名切换回执。应用进程传入 `elasticsearch`、选定别名和该别名的读 API Key。权威目录仍由 MySQL 保存。 [搜索实测](../docs/delivery/bizatlas-v2/SEARCH_VERIFICATION.md)

图谱投影读取 V1 权威关系接口返回的快照。通过本机读者凭据运行 `v2/scripts/export-reference-graph.py 81 cap.plm.engineering-change@1 <snapshot>`，在回环 Neo4j 用 `java -jar v2/graph-projection/target/graph-projection-2.0.0-SNAPSHOT.jar load <snapshot>` 装载，再用 `paths <snapshot> scn.p2m.bom-route@1` 对照两跳路径。 [图谱实测](../docs/delivery/bizatlas-v2/GRAPH_VERIFICATION.md)

`status <snapshot>` 核对实际 Neo4j 中的已登记发行、节点与逐条关系，并输出该快照观察到的撤回修订。 [图谱对账](../docs/delivery/bizatlas-v2/GRAPH_VERIFICATION.md#图谱精确对账)

## 治理事件隔离与回放

在隔离治理库审核应用 [V004](knowledge-authority/migrations/V004__governance_replay.sql)，向维护账号授予该库必要的读权限及 `governance_replay` 的 INSERT、UPDATE。按[映射](elasticsearch/governance-projection-journal-index.json)预创建 `<投影索引>-journal`，为搜索消费者增加该索引的 `create_doc` 和 `read`。图谱消费者需要同命名空间的写权限和唯一约束 `governance_dead_letter_id`。两个消费者可用 `BIZATLAS_V2_GOVERNANCE_JOURNAL_ENABLED=true` 启用。升级时保留原消费组，可在审核部署开关后继续读取原 Broker 位点。

人工回放先核对消费者的死信摘要、物理队列及原 Outbox 的发布确认。使用隔离主题和既有权威投递配置，执行下列命令。命令 UUID、原事件、目标主题、原因及 Broker 回执写入 MySQL。使用相同 UUID 和参数重试可取得已有确认。Broker 接收后数据库确认失败时可能再次投递，消费者按原事件 UUID 幂等处理。

```sh
java -jar v2/knowledge-authority/target/knowledge-authority-2.0.0-SNAPSHOT.jar \
  replay-governance "$EVENT_ID" "$COMMAND_ID" '回放依据及审计记录编号'
```

消费者只将解码及契约拒绝记入治理死信，记录 SHA-256、事件键与物理坐标。权威或中间件失联保留可恢复的原位点。 [验收与排查](../docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#治理死信与权威原事件回放)

未确认出箱达到普通投递上限后，在隔离库应用 [V005](knowledge-authority/migrations/V005__governance_outbox_recovery.sql)。运维账号需有该审计表的读写权限及原出箱更新权限。使用 `recover-governance "$EVENT_ID" "$COMMAND_ID" '已核对恢复依据'` 重新安排一次投递，再用原 `relay-governance` 确认 Broker。命令会保留原事件标识及恢复前的尝试数。 [真实补投回执](../docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#未确认出箱耗尽补投)

同一制品用 `consume-withdrawal` 读取撤回事务的已确认消息。命名空间需要与图谱读取一致，演练使用独立值。Neo4j 写入消费回执和版本失效标记后确认 MQ 位点。在线披露继续调用知识权威的精确路径校验。 [撤回消费](../docs/delivery/bizatlas-v2/GRAPH_VERIFICATION.md#治理事件与重建)

用图谱制品的 `serve` 参数启动回环读取服务。配置权威服务地址、同一 JWT 发行者、核对过的源快照及摘要。AI 制品的 `graph <sequence> <root@version> <target@version>` 接受标准输入的问题，配置 `BIZATLAS_V2_AI_GRAPH_BEARER` 后可验证两次取证与模型回执。 [在线图谱契约](../docs/delivery/bizatlas-v2/CONTRACTS.md#在线图谱)

资源制品的 `serve` 参数启动 PNG 回读。登记清单包含 `assets` 数组，每项保存 `sequence`、`knowledgeId`、`version`、`assetId` 与 `sha256`。配置清单及摘要、同一 JWT 发行者、权威地址和已有对象存储。 [资源契约](../docs/delivery/bizatlas-v2/CONTRACTS.md#在线参考插图)

从投影向调用者提供目标路径时使用 `verified-path <snapshot> <target-ref>`。它在返回前调用回环知识权威，使用进程环境的 `BIZATLAS_V2_AUTHORITY_TOKEN`，核对刚刚请求的精确发行和全部端点。影子权威使用受信任发行者和显式主体映射。 [权威接口](../docs/delivery/bizatlas-v2/CONTRACTS.md#权威精确成员检查)

参考素材投影使用 `java -jar v2/resource-projection/target/resource-projection-2.0.0-SNAPSHOT.jar store <png>` 返回内容摘要，`read <sha256> <new-file>` 回读并复核。提供本地对象目录或者回环 S3 专用桶。 [素材实测](../docs/delivery/bizatlas-v2/RESOURCE_VERIFICATION.md)

批次迁移使用 `export-reference-media.py` 从指定发行打包原始 PNG，再按清单摘要执行 `import-manifest`、`backup-manifest` 和 `verify-manifest`。回灌前逐件核对本地包，结束回执登记实际对象数及字节数。 [批次操作](../docs/delivery/bizatlas-v2/RESOURCE_VERIFICATION.md#冻结发行的整批素材迁移)

搜索对账使用 `projection-reconciliation` 制品。通过 `enqueue <request-id> <snapshot>` 登记实际目录，`dispatch` 投递，`consume` 读取、核对并保存回执。`status <request-id>` 查询持久化回执和当前投递状态。投递耗尽可用 `replay <request-id> <command-id> <reason>` 记录补投决定。各操作使用同一专用库，消息使用隔离 RocketMQ 的 `bizatlas_v2_reference_reconciliation`。 [可靠消息验证](../docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md)

`v2/scripts/verify-reference-release.py` 只读检查同一固定发行在目录 MySQL、Elasticsearch、Neo4j 和素材存储中的实际回执。提供登记的目录、图谱和素材文件，使用当前 JWT 读取网关。 [运行参数与实际回执](../docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#固定发行跨存储核对)

Graph 的 `consume-withdrawal` 使用 `BIZATLAS_V2_GRAPH_REBUILD_BEARER` 中的 `knowledge.projection.read` 读取当前权威撤回回执。图谱撤回标记及 Inbox 在 Neo4j 同一事务完成后确认消息。权威不可用时以原位点续读。 [撤回与恢复验证](../docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#治理投影逐批确认与恢复)

以 `serve` 启用 XXL-JOB 执行器。在私有网络命名空间中启动调度中心和执行器，配置同一组应用令牌。调度中心用自动注册应用 `bizatlas-v2-projection-reconciliation`，绑定 `referenceReconciliationDispatch` 与 `referenceReconciliationConsume` 两个 BEAN 任务。选择丢弃后续重叠调度，重试由持久化投递租约控制。测试时可使用两个任务或对应 CLI，消费任务只运行一个实例。执行器监听端口不映射到宿主机。 [调度配置与实测](../docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#实际调度)

## 助手与 MCP

`assistant-service` 可用已授权的精确目录执行任务分类。运行 `java -jar v2/assistant-service/target/assistant-service-2.0.0-SNAPSHOT.jar 81 module.manufacturing.plm-change < question.txt`，以只读目录令牌取得冻结资料。外部分类需显式启用 `BIZATLAS_V2_DEEPSEEK_CLI_EXTERNAL_ENABLED`、配置 DeepSeek 凭据，并确认输入及目录资料可发送。 [模型验收](../docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md)

同一制品的 `calculate <sequence> <knowledge-id> <version> <label>` 从标准输入接收 JSON 数值字段，使用 `BIZATLAS_V2_AI_FORMULA_BEARER` 查权威公式。V1 与 V2 构建共用仓库 `backend/src/main/java/bizatlas/formula` 的十进制运算源码。 [计算实测](../docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#确定性计算)

用 `mcp` 参数将助手制品接入本机 MCP 客户端的 STDIO。领域、能力地图、精确知识、关系、系统概览、缺口和知识包工具使用本机 Authority 与带 `knowledge.membership.read` 范围的个人令牌 `BIZATLAS_V2_MCP_BEARER`。知识包预览及 JSON 导出还需当前参考空间的全域管理员权限。领域和能力地图可省略 `release`，其余知识工具须传入精确发行。续页需使用同一进程、发行、选集和当前授权状态下返回的 `nextCursor`。

全文 `search_knowledge` 使用同一 MCP 用户令牌并要求 `knowledge.search.read`，通过 `BIZATLAS_V2_SEARCH_ORIGIN` 访问回环搜索。可选 `topic` 由 Authority 按精确发行复核。游标还绑定当前 Search 进程及完整结果顺序，过期或结果变化时重新发起查询。图谱与公式分别使用 `BIZATLAS_V2_AI_GRAPH_BEARER`、`BIZATLAS_V2_AI_FORMULA_BEARER` 及对应回环服务。 [MCP 工具实测](../docs/delivery/bizatlas-v2/ASSISTANT_VERIFICATION.md#mcp-只读工具)

用 `explain-graph <sequence> <root@version> <target@version>` 取得指定路径的业务解释。用 `serve` 启动回环 HTTP 18825，设置 `BIZATLAS_V2_ISSUER` 和 `BIZATLAS_V2_AI_GRAPH_ORIGIN`。HTTP 凭据按次使用 JWT。CLI 需明确启用 `BIZATLAS_V2_DEEPSEEK_CLI_EXTERNAL_ENABLED` 并限于获准输入。 [HTTP 契约](../docs/delivery/bizatlas-v2/CONTRACTS.md#助手图谱解释)

启用助手历史写入的隔离库按序应用 [Assistant 数据迁移](assistant-service/migrations)。V008 增加自动个人记忆，V009 增加参考任务，V010 增加团队分享。先升级 Assistant 读写库和流量内的 Assistant、Gateway，再开放对应能力。隔离环境设置 `BIZATLAS_V2_ASSISTANT_AUTOMATIC_MEMORY_ENABLED=true` 后，由个人在 `/assistant` 开启候选提取和本地匹配。团队分享、参考任务和浏览器任务入口有各自的默认关闭开关。回退顺序和读写历史围栏见专项。 [隔离开关与回退](../docs/delivery/bizatlas-v2/AI_MEMORY.md#隔离开关与回退)

[首条契约](../docs/delivery/bizatlas-v2/CONTRACTS.md) · [迁移进度](../docs/delivery/bizatlas-v2/PROGRESS_STATE.md)

## 本地验收空间管理

在仓库根目录运行 `python3 v2/scripts/runtime_storage.py` 查看 `.runtime` 占用。默认超过 50 GB 时提醒，可用 `--warn-gb 30` 调整本次检查。向项目运行目录冻结候选前也会检查容量。告警不会自行删除备份或中止构建。

- 冻结的 JAR 只读。使用 `freeze-linux-candidate.py --reuse-build` 时，同卷私有只读制品通过硬链接共享，跨卷或旧版可写制品独立复制。不要原地改写冻结包，修改源码后请重新构建。
- 本地非正式验收在 `images` 成功后登记 `.runtime/bizatlas-v2/` 下的 `candidate-*` 目录。同一父目录按成功时间保留最近两套，旧包仅回收摘要一致的十个 JAR，保留回执、日志和 Web。已回收的版本需重新构建才能再次打镜像。
- 需要长期保留时，在候选目录放置 `.keep` 文件。正式包、未登记的旧包、校验异常或仍由冻结及镜像脚本读取的包不回收。其他程序直接读取时请先放置 `.keep`。
- 团队角色浏览器验收结束后回收临时 Keycloak，证据目录保留截图和日志。
