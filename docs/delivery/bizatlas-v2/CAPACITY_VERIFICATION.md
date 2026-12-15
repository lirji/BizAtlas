# 搜索容量预演

在本机 Elasticsearch 9.4.8、SmartCN 和单分片中，从 R81 的 175 个模块标题与摘要构造测试数据。每项有三个精确版本，写入三个独立索引。每档先预热，再以 16 个并行客户端发出 160 次 HTTP 查询，核对查询只读取指定专题的最新修订。

| 构拟知识项 | 全部版本行 | 历史版本行 | p50 | p95 | p99 |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 5,000 | 15,000 | 10,000 | 11.83 ms | 47.85 ms | 52.30 ms |
| 10,000 | 30,000 | 20,000 | 9.56 ms | 21.01 ms | 28.76 ms |
| 50,000 | 150,000 | 100,000 | 11.51 ms | 22.75 ms | 27.37 ms |

50,000 项索引写入及回读 12.21 秒，测得约 1,035 请求每秒，读压测结束时索引约 7.44 MB。节点 JVM 堆采样约 189 MB，进程 CPU 采样 11%。小样本、重复标题摘要、分片缓存和后台合并影响数字。第二轮运行的 5,000 项 p95 高于 50,000 项，验收保留两轮原始回执。用真实知识正文、媒体、图谱及 AI 混合流量与 V1 同路径对照留待部署前验收。

原始证据位于 `.runtime/bizatlas-v2/capacity-es-r81.log` 与 `capacity-es-r81-final.log`。脚本仅接受回环 Elasticsearch 和 `capacity-` 索引命名空间，使用只读短期密钥测试查询。 [容量脚本](../../../v2/scripts/rehearse-search-capacity.py)

### 三档容量复验

异常治理后的搜索容量复验使用隔离 Elasticsearch 的 5,000、10,000、50,000 个构拟知识项，每项三版。每档执行 16 并发、160 次搜索。只返回最新修订的断言均通过。三档 p95 分别为 25.77、36.42、26.24 ms，对应吞吐分别为 1,056.1、773.2、868.3 次每秒。该结果来自一台本机的直接 Elasticsearch 查询，网页网关、实时权威复核、持续压测和数据库并发另行验收。回执为 `.runtime/bizatlas-v2/l5-specialty-capacity.jsonl`。

## R81 网关混合读取

同一 R81 经隔离 Gateway 访问目录 MySQL 与 Redis 二级缓存、Elasticsearch 全文、Neo4j 两跳和 MinIO 私有 PNG。每次响应校对精确发行、模块、知识候选、路径端点或原图摘要。每档预热后交替发送四类请求，每类 64 次。隔离网关仅在测试中将每主体目录限额调到每秒 200。 [压测脚本](../../../v2/scripts/rehearse-reference-capacity.py)

| 请求 | 1 客户端 p50 / p95 / p99 | 16 客户端 p50 / p95 / p99 |
| --- | ---: | ---: |
| 目录 | 13.68 / 22.20 / 153.61 ms | 9.41 / 24.18 / 45.39 ms |
| 全文 | 182.19 / 475.44 / 854.82 ms | 188.20 / 1,218.49 / 1,262.83 ms |
| 两跳图谱 | 265.73 / 698.11 / 1,075.21 ms | 312.36 / 1,385.67 / 1,438.59 ms |
| 原 PNG | 264.27 / 714.67 / 1,233.72 ms | 315.59 / 1,372.26 / 1,441.39 ms |

两档 512 次请求均通过结果校验。测得 4.87 和 54.94 请求每秒。报告是本机短时、固定请求的观测值。容器镜像后台构建同期占用资源。测试请求完成后，共享演练 MySQL 发生内存不足，Docker 记录退出 137 并自动重启。V1 日常入口在此期间健康检查返回 200。容量门禁仍需独占资源的长时基准、V1 同路径对照、并发 AI 与批量写入。

原始回执为 `.runtime/bizatlas-v2/mixed-read-capacity-r81-1.json`、`mixed-read-capacity-r81-16.json` 和 `mixed-read-capacity-r81.log`。

## V1 和 V2 原图对照

从只读 R81 影子库启动 V1，同机启动 V2 Gateway、知识权威及 MinIO 资源投影。预热后交替请求两端的 PLM 原 PNG，保留两端各自的认证和授权。每档每端 32 次，共 128 次。每次均返回同样的 175,794 字节及原文件的 SHA-256。

| 客户端 | V1 p50 / p95 / p99 | V2 p50 / p95 / p99 |
| ---: | ---: | ---: |
| 1 | 664.47 / 1,507.89 / 2,777.42 ms | 283.43 / 1,382.15 / 4,005.90 ms |
| 4 | 1,641.95 / 3,731.01 / 4,045.30 ms | 702.69 / 1,759.75 / 2,269.98 ms |

早先与身份环境初始化重叠时，两端分别出现 V1 影子库事务超时和 V2 客户端超时。暂停该并行作业后复验，两档均通过。这组数据覆盖一张原图及本机短时延迟。完整容量仍需独占资源的长时业务混合负载和更多同路径对照。证据为 `.runtime/bizatlas-v2/v1-v2-png-capacity-r81.log` 及同名 `-receipt.json`。

## 第二阶段 R81 全文短时复验

完成候选补召回和网关配额后，以同一 R81 热点请求通过 Gateway、Elasticsearch 9.4.8 和隔离 MySQL 查 EAM 维修成本。12 次预热后，每档执行 64 次，逐条核对发行与预定知识引用。测试实例的全文限额为突发 200、每秒补 200。

| 客户端 | 通过 | 请求每秒 | p50 | p95 | p99 |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 64/64 | 5.25 | 163.43 ms | 401.58 ms | 526.94 ms |
| 16 | 64/64 | 11.31 | 864.69 ms | 1,723.30 ms | 1,795.31 ms |

每 16 次采样应用进程。知识权威、搜索与网关驻留内存采样上界约为 219、199、170 MiB，CPU 采样上界分别为 43.3%、27.8%、17.8%。本组使用共享开发机、固定查询和少量采样，索引及数据库服务资源需另测。此处保留实际延迟供复现，V1 同路径与持续容量仍待验收。证据为 `.runtime/bizatlas-v2/stage2-fulltext-capacity.log` 及 `stage2-fulltext-capacity.json`。

## 本地目标环境与容量验收

2026-12-04 起，BizAtlas V2 的正式运行及迁移验收目标为 MacBook Pro M1 Max、32 GB 内存和本机 Docker。宿主架构为 ARM64，应用容器运行平台为 `linux/arm64`，基础镜像的架构例外随制品回执登记。开窗可使用 Docker Desktop 或同机隔离 Docker 上下文。登记实际上下文、vCPU、内存、磁盘和同机其他负载，可用资源以预检回执为准。V1 日常继续在 `15173` 提供服务并持有唯一正式写入权。下列调整为同一次基线修订。

正式切换以候选在本机持续支撑必要读写、治理、消息和授权为验收范围。下表及长时测试里的 600 ms P95、增长档和企业扩展继续作为技术验收目标，实测差异保留在技术账中。 [正式稳态门禁](PROGRESS_STATE.md#正式切换门禁统计)

| 验收维度 | 修订前的集中验收 | 当前本地验收 |
| --- | --- | --- |
| 目标主机 | 专用 Linux，起点 8 vCPU、24 GiB 可分配内存和 100 GiB 磁盘 | 本机 Mac 和 Docker。核对 VM 实际分配、候选硬限额、其他容器工作集、宿主余量和备份空间 |
| 同时运行范围 | 28 容器完整拓扑 | 21 个必要容器一起实测。观测组件及额外副本依专项分组启用 |
| 稳态持续时间 | 120 分钟 | 30–60 分钟连续混合业务。记录实际时长，故障和恢复另计时 |
| 数据规模 | 5 千、1 万、5 万构拟知识项，另跑真实知识 | 使用当前冻结的真实知识全量和带历史的 1.5 倍增长样本。构拟增量明确标记并与真实质量评测隔开 |
| 并发及负载 | 10、20、50 并发逐档校准 | 以 4 个客户端、目标 8 次读取/秒稳定混跑，另测 8 客户端短时峰值与过载恢复。每 5 分钟执行真实路径的构拟治理回合 |
| 工程质量 | 权限、版本、事务、消息、缓存、搜索、AI、文件、完整业务、灾备及回退 | 在本地目标实测同一业务不变量和现有质量门槛。真实领域核验、独立评审和外部授权沿现行签收 |
| 企业部署扩展 | 专用主机、全量拓扑、大并发、两小时、五万项和集群容量/高可用为迁移前置 | 保留在企业部署扩展范围，当前待验。扩展结果按当时实际节点、架构和部署形态记录 |

必要拓扑包括九个 HTTP 服务、Projection Reconciliation 执行器、Web、MySQL、Redis、Elasticsearch、Neo4j、RocketMQ NameServer 和 Broker、MinIO、Nacos、Keycloak 及 XXL-JOB Admin。Elasticsearch 的默认词法检索及 Neo4j 的业务图谱属于必要依赖。百炼向量、重排试验等按批准用途在分组窗口验收。观测组件 OpenTelemetry Collector、Prometheus、Loki、Tempo、Grafana 可集中开窗。双实例路由、回源与同次撤回用额外副本专项复验。本地部署和演练均不引入 Ollama 或重量级本地模型。构拟混跑使用确定性计算或受控模型。真实模型、数据字段、处理区域及调用费用按授权表单独留回执。 [模型授权](MODEL_AUTHORIZATION.md)

### 本地启动及资源预检

用已冻结的候选配置同一业务拓扑。保留 V1 和其他项目的服务、卷、端口及当前工作集，使用独立的 V2 项目、回环绑定、数据卷、凭据和证据目录。根据内存及磁盘用量预留 Docker VM、恢复件和日志空间。先校验 Compose 实际启用角色、依赖、宿主绑定和每服务硬限额，再查 Docker 余量。资源不足则停在预检，记录实测缺口。各组可分时继续。分组回执写明实际启用的服务、版本与副本，只覆盖该组已验业务与失败处置。

候选资产和私有配置沿 [候选与环境](#候选与环境) 准备。令 `$project` 为本窗专用项目名，`$window` 为本窗私有目录。以下命令分别检查必要拓扑、双副本和观测附加组。各组按实际预算分时运行并保存各自的清单。

```bash
runtime() {
  python3 v2/runtime/linux-acceptance.py --profile local --project "$project" \
    --env-file "$window/window.env" --evidence-dir "$window/evidence" "$@"
}
runtime plan
runtime preflight
runtime --supplement replicas plan
runtime --supplement observability plan
```

全拓扑预检通过后，用同一配置执行镜像读取及构建、基础依赖启动、R81 隔离快照恢复、投影及身份配置、必要服务启动、就绪和业务回读。应用运行时的 CPU 分配、JVM 堆、连接数和缓存限额以实际 Compose 和容器探针为证。业务路径依赖均在清单中点名。先运行具代表性的同候选角色与故障用例，再进入稳态。 [运行和回退命令](#分域追平写入保全与目标启动)

本地 Docker 上下文已有可信依赖时，可在 `runtime images` 增加 `--reuse-dependencies`，按精确引用、镜像架构和摘要登记复用来源。MinIO ARM64 使用启动器登记的固定上游 OCI 配置摘要校验。只提供 amd64 的 XXL-JOB Admin 3.5.0 使用固定摘要制品，由本机 Docker 提供兼容执行。SmartCN 拉取受阻时，可用 `--smartcn-dist` 提供官方 9.4.8 ZIP，构建前核 SHA-512。 [SmartCN 官方摘要](https://artifacts.elastic.co/downloads/elasticsearch-plugins/analysis-smartcn/analysis-smartcn-9.4.8.zip.sha512)

### 本地稳态、规模及恢复

1. **真实规模与增长。** R81 的目录基线为 2,327 张卡。对当期发布重新读取真实快照、数据库行数、历史版本、关系、对象数和字节摘要。真实全量用于权限、版本、召回和正式候选对照。增长档以覆盖约 1.5 倍的有效知识项为目标，用独立引用和有效版本补足。R81 对应基线至少 3,491 项。同步记录历史深度、文档字节、媒体和投影规模，以及哪些路径使用了简化数据。小型对账种子和引擎直连样本各记各自的分母。
2. **稳定读写。** 预热后运行 30–60 分钟。使用 Gateway 同源路径覆盖目录、关键词及分面、图谱、原图和助手 SSE，正式混跑含起草、送审、批准、权限变更、发行、撤回和对账。默认 4 个读客户端、目标 8 次读请求每秒，每 300 秒启动一次治理回合。8 客户端短时峰值另存样本。逐路记录实际吞吐、P50/P95/P99、错误及业务断言，搜索各关键词路径的 P95 继续严格低于 600 ms。稳态通过要求零非预期 HTTP 失败、零业务不变量违规、零非计划重启和 OOM。预期的越权拒绝、限流和故障期降级随用例单列。
3. **资源和水位。** 至少每 15 秒采集实际容器 CPU、工作集、限额、线程或 PID 与重启数，结合 JVM 堆和 GC、数据库连接/等待、Redis 命中与逐出、RocketMQ 堆积、ES 和 Neo4j 指标复核。至少每 30 秒读取 Broker 实际位点和 Search、Graph 消费尾部。对同一操作核对权威修订、Outbox 确认、投影处理、缓存失效与披露结果。保留样本覆盖、实际硬限额与资源峰值，定位资源不足后的最小受影响范围。
4. **故障和灾备。** 在候选隔离项目依次验证关键依赖中断、重启、原位点保全、回补和权限复验。数据库与媒体用独立卷和专用桶恢复，重建可重建投影并核精确历史。记录备份、增量、同一水位下的恢复时间与缺失量，继续以 RTO 30 分钟为恢复目标，正式迁移用停写水位、可追溯业务回执和已提交数据 RPO 0 验收。源、恢复环境可分时运行，同一候选复验业务和回滚。

稳态脚本入口为 `python3 v2/scripts/rehearse-linux-load.py --local-minutes 30`，传入实际拓扑、私有测试身份、治理配置和原图摘要。短时峰值增加 `--calibrate 60 --workers 8`。构拟增长独立运行 `python3 v2/scripts/rehearse-search-capacity.py --local-reference-items 2327 --workers 4 --compose-project "$project"`，并传入专用 ES 端点、命名空间和快照。该入口构建 2,327 与 3,491 个不同引用各三版的构拟索引。真实索引计数和权限精确查询由上一步另取回执。故障、恢复工具沿下面各节读取。记录候选版本、Compose 实际服务清单、身份范围、样本规模、每路观测和故障窗口。无法完成的阶段按实测状态登记。 [逐项技术范围](TECH_STACK.md#剩余技术验收分类) · [正式切换门禁](PROGRESS_STATE.md#正式切换门禁统计)

汇总当前窗口时使用 `python3 v2/scripts/summarize-linux-acceptance.py --profile local`，并传入主项目、恢复项目和具名回执。汇总检查本地必要服务清单、健康与稳态拓扑摘要、实际负载时长和共同位点。正式业务签收、领域评审及切换授权另有门禁。

## 32 GiB 本机资源预算与预演

本节至独立 Linux 规程保留此前的规模、资源阻断和预演设计。当前正式验收依据 [本地目标环境](#本地目标环境与容量验收)。

2026-12-04 宿主 32 GiB、10 逻辑 CPU。Docker 虚拟机约 11.67 GiB、4 vCPU。空闲点 32 个正在运行的容器合计报告约 9.05 GiB，距 Docker 总内存约 2.62 GiB，该差值尚未扣除虚拟机与文件缓存开销。初次采样宿主 swap 已用约 7.18 GiB。V1 日常、开发和验收三个 MySQL 同时运行，每个约 0.51–0.59 GiB。验收库没有独立容器上限，前次已记录 OOM。其他项目仍有 Flink、Kafka 和 ClickHouse，搜索采样中后两项分别有约 52% 和 253% Docker CPU 用量。待配对试验区分各负载对尾延迟的贡献。 [运行与启动说明](LOCAL_RUNTIME.md)

| 组件 | 现状与隔离预算 |
| --- | --- |
| Java 与连接池 | 短测 Authority、Search 分别约 304、284 MiB RSS，测试 JVM 256 MiB 堆、识别 2 个 CPU。运行中的 RSS 和线程数按实际进程采集。现有回环启动器默认 256 MiB 堆及 2 CPU 基数，三进程均通过 JVM flags 实读，显式 192 MiB 与 1 CPU 覆盖也通过。容器基线 Gateway/Catalog 各 448 MiB。初始预算给业务 JVM 384–512 MiB RSS，Authority、Production、Planning 各最多 6 个池连接，Catalog 8 个，对账 4 个；Assistant 历史写库池 4 个。按各服务副本叠加计算。分页、批量和工作线程按入口测量；Assistant 两个 SSE 入口使用每任务虚拟线程，需跟踪在途请求、取消和连接等待。 |
| MySQL | 复用一套 V2 独立专用实例，服务使用分库和独立账号。新增隔离 Compose 默认 896 MiB、128 MiB InnoDB Buffer Pool、80 连接。V1 日常库持续运行。每批回读活动连接、连接峰值、容器退出原因及 SQL 等待。恢复库和测试框架新库按窗口串行。 [隔离 Compose](../../../v2/compose.yaml) |
| Elasticsearch / Neo4j | 复用既有各 1.5 GiB Compose 上限。ES 的初值固定 512 MiB 堆。Neo4j 初始堆 256 MiB、最大堆 512 MiB、Page Cache 256 MiB。按快照记录文档、历史、规则和图片体量，观测合并、页缓存、GC、查询占用。 |
| RocketMQ / Redis / 身份 | 治理 Broker 隔离容器限 850 MiB，采样约 228–244 MiB。共享 Redis 上限 384 MiB，实读约 1.48 MiB、`maxmemory=0`、`noeviction`，本轮沿专用命名空间及短 TTL 复用。共享实例有其他项目依赖，淘汰参数由基座所有者核定。Keycloak 既有容器上限 640 MiB。 |
| 观测 | 复用现有 Prometheus/Grafana 与 OTLP，按隔离窗保存每进程 RSS、CPU、JVM 堆、GC、线程，及每容器 limit、使用率、重启和 OOM。关联搜索阶段、DB 池等待、Broker 积压及角色失败。空闲和搜索已有采样，批量发行和模型评估仍需统一采样。 |

### 共享环境诊断

通过实际 Search、Authority、MySQL、Elasticsearch，在 Authority 前加回环计时探针。R81 运行 1、10、20 并发，每档每路 30 次，360 次查询。按关键词三条路径计，P95 最大值依次为 115.40、148.14、298.68 ms。384 次 Authority 分面调用 P95 为 190.90 ms，无非 200 回执。旧留出仍为 0/4。14 项真实 HTTP 行为核对通过，其中依赖停机按预期返回 503。该窗口为短时诊断，经过探针直连搜索服务，正式网关、双快照和长时混合负载分别验证。日志位于 `.runtime/bizatlas-v2/independent-acceptance/search-resource.log`，请求与资源数据在同目录的 `search-resource-ef268c21/`。

实际 Gateway 至 Search、Authority、MySQL 和 Elasticsearch 的双快照对照，R80、R81 每发行使用 1、10 并发，各跑 120 轮四路请求，共 1,920 次。普通 BM25，结构候选和远程向量关闭。单测试主体的网关配额仅在该窗口放宽，以免限流掩盖搜索时延。

| 发行 | 并发 | 聚焦关键词 P95 | 宽词 P95 | 条件筛选 P95 |
| --- | ---: | ---: | ---: | ---: |
| R80 | 1 | 158 ms | 226 ms | 172 ms |
| R80 | 10 | 403 ms | 432 ms | 394 ms |
| R81 | 1 | 207 ms | 199 ms | 197 ms |
| R81 | 10 | 390 ms | 372 ms | 347 ms |

28 个断言全部通过，含所有路径零错误及 12 个关键词档位严格低于 600 ms。同一窗口同时存在其他 Docker 工作负载，且一段与独立恢复库重导重叠。保留此前共享环境 1.72–2.29 秒的异常证据。此次短测表明默认链路可在当前采样达到目标，波动归因及长时混合场景仍需实测。逐路 P99、吞吐及容器状态见 `.runtime/bizatlas-v2/independent-acceptance/gateway-search-116e5356/`。

### 预演安排与核定项

1. 日常入口保留 15173。记录 V1 发行、当前服务、Docker 资源、其他 Compose 项目及冻结制品。只启动当档 V2 依赖。镜像构建、全量导入、大批写入、在线读压测和冷备恢复错峰。需要全容器长时混合时使用具备余量的独占窗口或另一台主机。
2. 隔离拓扑登记 V2 独立库、MQ 主题与消费组、索引别名、图谱命名空间、对象桶、身份 realm、备份目标和观测标签。使用相同候选制品和同一发行。当前 Compose 已实际支持 Gateway 和 Catalog，治理 CLI 及部分业务依赖仍约束回环地址和隔离数据库命名。全容器预演需确认这些路径的身份、寻址和故障回执。 [运行拓扑](LOCAL_RUNTIME.md)
3. 建议按 5,000、10,000、50,000 项及 10、20、50 并发递增。每档先预热，再测稳定读、批量发行、对账和权限撤销。长时窗口先按至少 2 小时规划。模型压力由受控模型模拟，获准小样本单独核真实调用。正式普通搜索保持原 P95 严格低于 600 ms，并记录 P99、错误率和授权通过率。
4. 建议初始恢复目标 RTO 30 分钟。正式迁移维持 V1 唯一写入，停写后记录边界并追平，已提交正式数据的迁移 RPO 为 0。按原门禁核对身份、项目、历史、对象、索引、图谱及未完成消息。切换前失败时回读 V1，产生正式 V2 写入后先保全 V2 增量再回退。RTO、容量和资源窗口仍需按实际业务确认。 [正式门禁](PROGRESS_STATE.md#正式切换门禁统计) · [预演与回退顺序](MIGRATION_PLAN.md#切流预演与回退顺序)

### 全拓扑采样与两小时混合窗口

候选拓扑包含 Gateway、Catalog、Search、Authority、Graph、Resource、Assistant、Planning、Production、对账执行器和 Web，以及隔离 MySQL、Redis、Elasticsearch、Neo4j、RocketMQ、Nacos、Keycloak、MinIO、XXL-JOB 和观测链路。应用起始堆预算分别为 Gateway/Catalog/Search/Graph/Resource/Assistant/Planning 各 256 MiB、Authority/Production 各 320 MiB、对账 192 MiB。对应容器起点是 448/512/384 MiB，连同非堆、线程栈、直接内存和启动峰值进行复核。十个 Java 实例按该上限合计 4.44 GiB。单套 MySQL、Redis、ES、Neo4j、RocketMQ、Keycloak 叠加上文上限约 5.70 GiB。还需给 Nacos、MinIO、XXL-JOB、Web、观测和系统留出容量。开窗前核对实际 Docker CPU、内存、磁盘与副本数。所有估算须与采样回执分别保存。

按拓扑为每个角色登记实际容器名数组，每个应用使用其独立且与实际 Compose 服务一致的容器。脚本绑定容器 ID、镜像、启动时间与配额，复查专用网络、回环端口和硬限额，每次采样计算同一时刻工作集总量，保留 CPU、PIDs 和容器退出或重启的影响。输出最后一行为 `complete` 且 `isolationVerified=true` 才满足隔离资源采样。故障注入单独留阶段回执，恢复后重新冻结稳定采样窗口。在取样同时验证业务状态、延迟与中间件积压。 [采样脚本](../../../v2/scripts/sample-runtime-topology.py)

```sh
python3 v2/scripts/sample-runtime-topology.py --topology /path/to/runtime-containers.json \
  --isolated-project bizatlas-v2-rehearsal --duration-seconds 7200 \
  --interval-seconds 15 --output /path/to/steady-topology.jsonl
```

逐级回放 5千、1万及5万项，并验证 10、20、50 并发，逐档保留样本体量、热键、命中率、错误率、吞吐和 P95/P99。选定规模后连续混跑目录/搜索、图谱、原图、授权变更、草稿写入、发行撤回、对账和本地助手流式回合。模型质量单独在获准额度内运行。常态搜索按各关键词路径保持 P95 严格低于 600 ms。另记录受控断开 Redis、消息、索引及观测链路后的回源、积压、消费追平和恢复时间。最终在冻结记录中核对权威交易与对象摘要，登记中止、重试、回退的时点及最后成功回执。

本机 Docker VM 的总内存约 11.67 GiB。本批恢复期间实际完成 33 容器的同轮采样，Docker 报告工作集合计约 8.97 GiB，名义差额约 2.70 GiB。隔离 MySQL 在该采样中为 686.5 MiB，配置上限 896 MiB。此回执来自共享宿主，包含其他项目。当前可验证 Java 放置形态为两服务容器和九服务宿主运行，隔离应用仍有回环 JDBC、HTTP 及对象服务端点要求。全拓扑资源峰值和两小时验收保持待测。采样保存于 `.runtime/bizatlas-v2/concentrated-acceptance/docker-ambient.jsonl`。 [运行拓扑](LOCAL_RUNTIME.md#容器基础入口)

本批开窗前再次测得 32 个容器的同时工作集合计约 9.11 GiB，Docker VM 为 11.67 GiB、4 vCPU，名义余量约 2.56 GiB。宿主 32 GiB，swap 占用约 7.01 GiB。十个 Java 实例及六个已登记基础依赖的起始上限合计约 10.14 GiB，另需 Nacos、MinIO、XXL-JOB、Web、观测和系统余量。由该差额决定本机继续使用串行制品及分段恢复窗口。数据来自 `.runtime/bizatlas-v2/batch-validation/` 的 `docker-ambient.jsonl`、`host-swap.txt` 和 `host-pressure.txt`。共享中间件及 V1 保持原运行配置。

只读预检持有候选总内存和宿主保留预算。首次运行拓扑前先核对下界，随后用完整候选限额重新运行。启动后以候选容器清单及 `--isolated-project <项目>` 替代 `--planned-memory-mib`，检查容器硬限额、专用 Compose 网络和启动配置漂移。本机第二次独立采样预检实际要求约 20.33 GiB、8 vCPU，较 Docker 可用资源缺 8.66 GiB、4 vCPU。此次尚未计入部分服务，作为下界。回执为 `.runtime/bizatlas-v2/batch-validation/topology-preflight.jsonl`。

```sh
python3 v2/scripts/sample-runtime-topology.py --preflight \
  --planned-memory-mib 10384 --reserve-mib 1024 --minimum-cpus 8 \
  --output /path/to/preflight.jsonl
```

建议确认一台独立 Linux 预演主机，起点 8 vCPU、24 GiB 可分配内存、100 GiB 可用磁盘，安排 4 小时。前 30 分钟完成制品、资源与身份核对，再按 5 千、1 万、5 万项和 10、20、50 并发逐档校准。稳定混跑单独计 120 分钟，灾备、回退和资源清点在剩余窗口单独计时。保留全体应用和依赖的现有预算，按实际峰值调整独立实例的堆、连接、缓存和消息并发，若内存余量、CPU 或磁盘不足先停止进档。混合阶段使用本地确定性和受控模型。双方继续按现有 600 ms 关键词 P95 门槛、建议 RTO 30 分钟、正式迁移已提交记录 RPO 0 签收。正式 RPO 通过停写边界及完整增量核对，容量预演按各阶段的恢复缺口实测。以上为环境起点，需开窗实测确认。 [正式门禁](PROGRESS_STATE.md#正式切换门禁统计)

### 本机分时与独立 Linux 窗口

| 场地 | 资源与运行方式 | 验收范围和费用 |
| --- | --- | --- |
| 现有主机分时 | 继续使用共享 Docker 的 11.67 GiB / 4 vCPU，保留至少 1 GiB 给 Docker 并逐窗重测余量。角色窗口使用 1 套已有隔离验收 MySQL 和 4 个限堆宿主 JVM，数据库窗口使用 1 个 896 MiB / 1 vCPU 的隔离 MySQL 和 2 个 192 MiB 堆的 Catalog JVM。配置中心窗口只使用隔离 Nacos 和 Gateway 进程。素材用回环 MinIO 进程和一个 128 MiB 堆的 Resource CLI，分窗口启动、记录及回收。 | 覆盖真实浏览器角色、热刷新与故障、池保护、消息组件及素材回灌。每个回执保存实际运行组合。新增基础设施租用费为 0，运行取证不覆盖整套峰值和两小时连续负载。 |
| 独立 Linux | 优先现有可专用 Linux。收集到完整容器限额后重跑预检，最低起点为 8 vCPU、24 GiB 可分配内存、100 GiB 可用磁盘。受限租用规格可对照 8 个专用 vCPU、32 GB、240 GB NVMe。部署同一冻结制品，使用独立 Compose 项目、数据库、索引、媒体桶与观测网络。 | 依次验启动、用户混合业务、两小时负载、分域追平、灾备及回滚。已有专用主机没有新增租用费。Hetzner CCX33 德国/芬兰调整价为 €0.2219/小时、€138.49/月封顶，4 小时主机计费估算约 €0.89，未计税、额外 IP、备份和流量。以实际地域、配额和报价为准。 [实例规格](https://www.hetzner.com/cloud/general-purpose/) · [公示价格](https://docs.hetzner.com/general/infrastructure-and-availability/price-adjustment/) |

本地每窗开跑前读 `scripts/mvp-local status --require-current` 和 Docker 预检结果，挂载隔离库与候选输入，只回收本窗登记的进程、容器和账户。Linux 开窗从同一候选的本地镜像摘要、专用配置、密钥注入和套件清单开始。先将实际 `docker compose config --format json` 送入计划校验，按启用角色和副本数核算总限额。原预览实际只有 Gateway 与 Catalog，合计 896 MiB，缺少其余 23 个角色并连接共享网络，预检按预期拒绝。待完整拓扑就绪后再次校验网络隔离和硬限额，再启动 `7200` 秒采样。两小时稳定段、故障与灾备段独立记录。超出 4 小时时以真实阶段结果及用时重新核算。当前服务器租用、上传原始材料和正式迁移的授权均为 0。 [执行命令](LOCAL_RUNTIME.md#独立拓扑采样验收) · [素材恢复验收](RESOURCE_VERIFICATION.md#冻结发行的整批素材迁移) · [迁移与回退](MIGRATION_PLAN.md#切流预演与回退顺序)

三容器只读规划方案的 Compose 静态核对通过，MySQL、Authority、Planning 硬内存上限合计 1,856 MiB。实际开窗预检使用同期 33 个容器工作集和 1 GiB 保留项，内存差约 736 MiB。此窗口只完成结构和资源检查。待独立窗口再验证实际身份、冻结读取、证据回查以及权威失联。 [只读规划演练](LOCAL_RUNTIME.md#只读规划容器演练)

## 独立 Linux 集中验收

本节保留原专用 Linux 运行和 120 分钟企业级扩展规程，以及可供本地复用的资产、数据和恢复命令。扩展能力当前待验，本地正式迁移按 [本地基线](#本地目标环境与容量验收) 取证。

使用一台专用 Linux 主机。预检按 Docker 可分配的 8 vCPU、24 GiB、100 GiB 空闲磁盘规划。Compose 的 28 个服务实例包括十个 Java 制品、Web、两个读侧副本、RocketMQ 的 NameServer 与 Broker，以及各项已选基础设施和观测组件。主拓扑与备用恢复拓扑分时运行，分别使用自己的项目名、子网、数据卷和证据目录。源演练项目停稳后，备用恢复拓扑复用原 Keycloak 发行地址及 Web 回跳端口，以回读同一主体、既有绑定和封存环境。中间件内存可在受限环境文件内调整，调整后复查总限额、进程堆和实测峰值。原 V1 继续使用 R81 与 `15173`。

### 候选与环境

在已提交的候选 checkout 内执行。主机需要 Docker Engine 与 Compose、Java 21、Maven、Node 24 与 Python 3.11+。把获准的 R81 冻结 MySQL 备份、已登记 SHA-256、冻结的 R81 图谱和媒体放入专用目录。候选工具从版本化配置和当前源码打包十个 JAR 及 V2 Web，并封存摘要。下载已登记版本的基础制品，使用 CLI 内置摘要校验 XXL-JOB SQL 与 RocketMQ 发行 ZIP。固定图谱、媒体与所有运行输入应和候选清单一致。Linux 预检还核查 Elasticsearch 所需的 `vm.max_map_count >= 1048576`。候选输入的宿主目录保持私有，用 ACL 给予运行 UID 精确读权限。应用 UID 为 10001，Keycloak 的 `realm.json` 给 UID 1000，Web 制品给镜像内 Nginx worker UID。

```bash
umask 077
window=$(realpath /path/to/private-window)
assets="$window/assets"
candidate="$window/candidate"
project=bizatlas-v2-acceptance
mkdir -p "$assets" "$window/evidence"
cp v2/runtime/acceptance.env.example "$window/window.env"
chmod 600 "$window/window.env"
# 填写专用值。准备 Realm 时从同一私有配置提供 ACCEPTANCE_WEB_CLIENT_SECRET。
python3 v2/scripts/export-reference-directory.py 81 "$assets/catalog.json"
cp "$assets/catalog.json" "$assets/search.json"
python3 v2/scripts/export-reference-media.py 81 "$assets/media"
# 将已冻结的 R81 精确图谱复制到 "$assets/graph.json"。
python3 v2/scripts/verify-rehearsal-governance.py prepare-identities \
  --config "$window/identities.json" --realm-output "$assets/realm.json"
curl -fL https://raw.githubusercontent.com/xuxueli/xxl-job/3.5.0/doc/db/tables_xxl_job.sql -o "$assets/xxl-job.sql"
curl -fL https://archive.apache.org/dist/rocketmq/5.5.1/rocketmq-all-5.5.1-bin-release.zip -o "$window/rocketmq.zip"
python3 v2/scripts/freeze-linux-candidate.py --assets "$assets" --output "$candidate"
```

在 `window.env` 中使用绝对 `ACCEPTANCE_ASSETS_DIR`、`ACCEPTANCE_WEB_DIST=$candidate/web` 的实际值、`graph.json` 的 `graphSha256` 和 `media/manifest.json` 的文件 SHA-256。凭据仅存私有文件或受控环境变量。Web/OIDC 固定使用配置的回环端口，远端查看通过 SSH 端口转发。此处 `plan` 只校验 Compose，`preflight` 执行宿主和实际 Docker 预算，先读回执再启动。

```bash
runtime() { python3 v2/runtime/linux-acceptance.py --project "$project" \
  --env-file "$window/window.env" --evidence-dir "$window/evidence" "$@"; }
data_check() { local receipt=$1; shift; python3 v2/scripts/rehearse-linux-data.py \
  --project "$project" --output "$window/evidence/$receipt.json" "$@"; }
governance() { python3 v2/scripts/verify-rehearsal-governance.py --project "$project" \
  --env-file "$window/window.env" --config "$window/identities.json" "$@"; }
runtime plan
runtime preflight
runtime --candidate-dir "$candidate" --rocketmq-dist "$window/rocketmq.zip" images
runtime up-infra
data_check initial init-r81 --dump "$window/source-r81.sql.gz" --sha256 "$source_sha256"
```

### 分域追平、写入保全与目标启动

在治理和身份绑定开始前，运行下列停写窗口。工具按业务归属检查逐表内容与外键。若没有第二份获准的截止快照，使用构拟截止点覆盖规划新增、助手更新、任务删除。将两次相同快照应用的回执分别保存，第二次的影响行数要求为零。然后写入三个构拟回退业务提交，验证反向保全。正向截止点和反向恢复库均位于独立 Docker 项目。

```bash
data_check cutoff make-cutoff-fixture --archive "$window/cutoff.sql.gz"
cutoff_sha256=$(sha256sum "$window/cutoff.sql.gz" | cut -d' ' -f1)
data_check catch-up catch-up --dump "$window/cutoff.sql.gz" --sha256 "$cutoff_sha256"
data_check catch-up-repeat catch-up --dump "$window/cutoff.sql.gz" --sha256 "$cutoff_sha256"
data_check rollback-fixture make-rollback-fixture
data_check reverse reverse
runtime configure
runtime up-authority
governance bind-identities --output "$window/evidence/identities-bound.json"
```

先用 `rebuild-reference-search.py "$assets/catalog.json" --origin http://127.0.0.1:29200 --namespace acceptance` 建立目录别名。再按 [精确全文投影](SEARCH_VERIFICATION.md#参考知识全文基线) 运行 `rebuild-reference-cards.py --authority http://127.0.0.1:28814 --origin http://127.0.0.1:29200 --namespace acceptance --sequence 81 --expected 2327 --compose-project "$project" --env-file "$window/window.env" --fixture-config "$window/identities.json"`。两命令使用本项目 Elasticsearch 管理凭据，全文回填按私有身份文件取得当前 `projection` 令牌。输出记录精确发行、索引别名、文档数量、策略修订和正文摘要。导入项目 Neo4j 和 MinIO 后再启动整个拓扑。确认所有服务健康，并将完整拓扑的最新清单与运行回执一起封存。默认 Web 入口 `127.0.0.1:28800`。

```bash
runtime seed-projections
runtime up
runtime health
governance round --run-id "$(cat /proc/sys/kernel/random/uuid)" --output "$window/evidence/governance-initial.json"
governance positions --output "$window/evidence/positions-initial.json"
```

运行精确目录、Elasticsearch 目录数量及来源摘要、Neo4j、在线原图与活跃对象桶对账。工具使用身份文件中的 `baseline` 从当前项目 Keycloak 换取短期令牌。另以当前独立身份走通同源登录、历史、规划、助手、送审、发行、撤回、失权和恢复。全角色用例与实际结果随窗口封存。 [独立工程角色](LOCAL_RUNTIME.md#独立团队工程验收)

```bash
python3 v2/scripts/verify-reference-release.py --compose-project "$project" --fixture-config "$window/identities.json" \
  --gateway http://127.0.0.1:28811 --catalog "$assets/catalog.json" \
  --module module.manufacturing.plm-change --graph "$assets/graph.json" \
  --resources "$assets/media/manifest.json" --resources-sha256 "$media_sha256" \
  --backup-resources "$window/object-backup" > "$window/evidence/projections.json"
```

### 容量、故障与恢复

准备专用 Elasticsearch 管理环境变量，通过 `rehearse-search-capacity.py` 使用 `--items 5000 --workers 10`、`--items 10000 --workers 20`、`--items 50000 --workers 50` 三档。每档用 `--compose-project "$project" --origin http://127.0.0.1:29200 --namespace capacity-acceptance` 与 `$assets/catalog.json`，输出构拟索引条数、历史修订、吞吐、P95/P99 与资源。选择可持续档位前，在实际 Gateway 分别用 `--calibrate 60 --workers 10`、20、50 走查同一业务读混合。构拟索引和网关混跑是两组回执。

```bash
png_sha256=$(python3 -c 'import json,sys; print(next(row["sha256"] for row in json.load(open(sys.argv[1]))["assets"] if row["assetId"]=="plm-engineering-change-v1"))' "$assets/media/manifest.json")
python3 v2/scripts/rehearse-linux-load.py --project "$project" \
  --topology "$window/evidence/topology.json" --credentials "$window/identities.json" \
  --governance-config "$window/identities.json" --env-file "$window/window.env" \
  --png-sha256 "$png_sha256" --workers 20 --requests-per-second 30 \
  --output "$window/evidence/steady"
```

稳定段要求连续 7,200 秒且实际容器未重启或 OOM，读取覆盖目录、各关键词及分面、图谱、PNG 和本地助手 SSE，定期执行起草、审批、权限变更、发行、撤回和投影对账。每 30 秒读取 Broker 物理共同队列水位，记录物理位点距离及相同事件类型的尾部追平。每 15 秒记录 CPU、PIDs 及同时工作集。程序分别报告各路 P95/P99 与失败数，关键词 P95 要求严格低于 600 ms。JSON 回执与长时拓扑使用同一候选。调用真实模型沿独立批准窗口。

故障段单独运行 `governance cache-failure --output "$window/evidence/cache-failure.json"`。只有确认候选身份后，按同一回合分别中断并恢复独立 RocketMQ、Elasticsearch 与观测接收端，记录待发事件、Search/Graph 处理位点、回执、响应尾延迟、恢复时间与日志/追踪回读。对受控停机仅操作该项目的指定服务。容错回执区分失败窗口和恢复稳态。

灾备从此窗口停写，先冻结任务及持久水位，完成对象备份，用 `runtime stop-writes` 停下候选应用和身份/调度写方，再运行 `governance seal-events --output "$window/evidence/sealed-events.json"`。使用 `data_check backup backup --bundle "$window/database-backup"`，保留清单摘要。停止源演练项目后，用第二套项目名和子网配置在私有证据目录启动空存储，运行 `restore --bundle "$window/database-backup" --manifest-sha256 "$database_sha256"`。按相同冻结候选初始化依赖、恢复 MinIO 字节与权威来源、重建索引和图谱。恢复窗口继续使用原身份文件、issuer、UID 与域库映射。运行 `runtime up-recovery` 仅启恢复所需读取和投影进程，然后运行 `governance restore-events --checkpoint "$window/evidence/sealed-events.json" --checkpoint-sha256 "$sealed_events_sha256" --output "$recovery_evidence/restored-events.json"` 时，`governance` 须使用恢复项目、端口和身份配置。成功后用 `runtime up`、`runtime health`，回读同角色和历史，验证投影与共同水位。报告从停止到业务回读的实际耗时，已提交回执与缺失量分别计量。目标为 RTO 30 分钟，正式已提交记录的 RPO 0 要在独立切流窗口按最后有效水位核对。反向工具只保全 V1 能表示的字段和交易。治理、素材替换、新版助手等超出 V1 表达范围时，保留隔离原库和回执，记录待补偿项目。

存量检索恢复由两次独立重建组成。使用目标项目的 Elasticsearch 回环地址和 `acceptance` 命名空间，从冻结目录运行 `v2/scripts/rebuild-reference-search.py`，再通过已恢复的 Authority、固定发行和原验收身份运行 `v2/scripts/rebuild-reference-cards.py`。在业务回读前核对两个实际别名、目录 175 项、全文 2,327 项以及冻结发行。治理事件按封存顺序恢复对应投影与墓碑。 [R81 同机实测](TECH_ACCEPTANCE.md#本地目标验收与签收)

### 集中窗口与门禁

| 窗口 | 可以共同验证的维护单元 | 对应正式门禁 |
| --- | --- | --- |
| 同一候选全拓扑与全角色浏览器 | Java、Boot、Cloud、Discovery、Gateway、HTTP 客户端、Keycloak、Spring Security、前端交互、Node/Vite、Playwright、Docker | 全功能与角色浏览器、全服务依赖和业务闭环。真实团队签收另取 |
| 稳态读写、容量及共同位点 | Resilience4j、Bucket4j、MyBatis、HikariCP、Caffeine、Redis、RocketMQ、Elasticsearch、Neo4j、SSE、Micrometer、Prometheus、Python 和 Docker | 长时负载、尾延迟及恢复。提供搜索/助手相关的性能证据，质量和授权另取 |
| 单次发布撤回与依赖恢复 | RocketMQ、Redis、Caffeine、Elasticsearch、Neo4j、S3、HTTP 客户端、SLF4J、Loki、OpenTelemetry、Grafana、Tempo，与业务权限回执同事件关联 | 全服务业务闭环、增量与唯一写入方前置、故障恢复。JSON Schema 跨版本另需真实下一版契约 |
| 灾备、对账和回退 | MySQL、S3、目录与双投影、Docker、身份、调度、跨服务权限和恢复 | 全量及历史精确对账、目标分域追平、备份恢复、切流预演及回退。已收敛的工程证据可申请签收 |
| 独立评审与获准外部模型 | 搜索质量、独立 Lucene、图谱业务、Spring AI、DeepSeek、百炼、Tool Calling 和业务答案 | 按各项技术目标保留独立质量结果，实际模型外发继续按许可执行 |

一个 Linux 集中窗口主要覆盖七项待验门禁中的目标环境工程验证。真实材料和独立角色签收、正式业务数据的 RPO 和写权转移、外部模型费用和质量，以及正式切换授权分别记录。

最后用 `python3 v2/scripts/summarize-linux-acceptance.py --help` 查看所有具名回执参数。通过 `--recovery-seconds` 登记实际停写到恢复业务回读的总秒数。至少传入实际的预检、健康、基线、两次增量、回退、原环境对账、稳态、缓存恢复、停写事件封存、备份、恢复、事件恢复及恢复后投影。汇总校验储存、截止点和素材三组前后摘要，确认实际稳态与共同位点，独立记录缺失或失败。输出为技术签收所用工程材料。正式门禁继续沿[正式切换统计](PROGRESS_STATE.md#正式切换门禁统计)核验。

## R83 第六批分组容量实测

2026-12-13，制品基线 `6aa28d2`，复算脚本 `188f9a3`。本轮回答两个问题。当前搜索在多主体、热点交错和策略修订时能否达到目标吞吐，以及知识量增至 1.5 倍后哪些代价增加。范围限于隔离分组，不作为全拓扑放行依据。

### 环境与分母

本机 32 GiB、10 核，Docker Desktop 4 vCPU、11.67 GiB。预检时共享的 34 个容器约占 6.3 GiB。按[既有技术验收](TECH_ACCEPTANCE.md)的必要容器硬限合计至少 10.84 GiB 和 1.25 GiB 预留量，现有 VM 即使空载也不足以再起完整拓扑。全程保留正式入口和其他工作负载。

分组使用本机回环 Gateway、Search、Authority、Graph、Assistant、Elasticsearch、Neo4j、构拟 OIDC 和独立 MySQL 8.4.11 容器。MySQL 限额 900 MiB、2 核，服务 JVM 各限堆 320 MiB，ES 400 MiB。正式数据只用冻结副本。授权仅操作本次新建的构拟账号。未启用真实模型及向量外发。旧 V1 状态脚本的 R81 未就绪输出未用于判定正式 V2 状态。

| 数据指标 | 冻结 R83 | 增长档 |
| --- | ---: | ---: |
| 当前精确知识项 | 2,407 | 3,611 |
| 参考空间版本行 | 2,416 | 4,824 |
| 分面与公开来源行 | 5,230 | 7,858 |
| 声明行 | 3,028 | 4,547 |
| 当前搜索文本字节 | 1,224,600 | 1,869,000 |

增长档按原标识摘要排序取 1,204 项，使用独立构拟 ID、已废弃 v1 和可读 v2，复制正文、分面、声明与来源，标题、摘要和搜索文本标注构拟。新增历史版本仅入隔离库。新 ES 索引逐条回读并核对原 2,407 份文档不变。网关空词浏览返回 3,611 项，标记词查询首页 20 项均为构拟 v2。未扩增图谱、媒体、事件历史或实际行业内容，增长档不得用于质量评价。

### 请求与断言

- 4 名独立读者，每人每秒 2 个普通读时隙，另外 1 名用户每 4 秒发一次本地助手 SSE。每人至多一个在途请求，超时隙不追发。每档先跑 32 秒预热，再跑 30 分钟稳态、60 秒 8 读者峰值、60 秒 4 读者恢复。各段重新计数。早期将 SSE 纳入普通读取的预跑已排除。
- 普通读取经网关，16 个时隙中有 5 次发行头、3 次图谱、空词浏览、聚焦词、宽词、筛选词各 1 次，另 4 次在开发题前八题间轮转。SSE 固定询问 APS 排程负荷率。每次核对发行、页内精确引用和总数、路径端点或最终证据，按同档预热时冻结的条目与分面、路径或证据摘要检查漂移。不同数据档的结果分别校验。
- 每档预热前和稳态第 5、10、15、20、25 分钟，独立管理账号调用 Authority 读者资格接口，撤销并恢复一个专用账号，每次用相同幂等键重放。验证无权读取 403、仍有权的读者获得新水位、跨账号和旧水位游标 409。增长档额外检查每次变更前新游标可由原账号续读。两档水位均从 83 经预检至 85，最终到 95。治理探针独立计数，未覆盖发布审批、正式发行撤回、消息追平和对账。
- 计时含本机 HTTP 往返与业务检查。各路径成功请求按近秩统计，失败与漏发另计。SSE 计至最后一条证据经核验，未计入普通读取吞吐。每次授权变动的探针也会经过分面缓存，计量分母与稳态业务请求数不同。

### 各阶段回执

两档各 16,584 次业务请求，四阶段均无漏发、非预期 HTTP 失败或业务断言失败。下表的普通读取和 SSE 次数按每档列出，吞吐包含末次等待，搜索列取各搜索路径 P95 的最大值，单位 ms。

| 阶段 | 普通读取 / SSE | 原规模读取每秒 | 增长档读取每秒 | 原规模最高 P95 | 增长档最高 P95 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 预热 | 256 / 8 | 8.000 | 7.995 | 195.12 | 616.26 |
| 稳态 | 14400 / 450 | 8.000 | 8.000 | 108.07 | 170.26 |
| 峰值 | 960 / 15 | 16.000 | 15.989 | 133.91 | 215.51 |
| 恢复 | 480 / 15 | 8.000 | 8.000 | 340.80 | 193.58 |

稳态、峰值和恢复阶段各条关键词路径均低于 600 ms。增长档预热时 D02 只有 8 个样本，其中最大值 616.258 ms，按近秩也是该组 P95。该次超线保留在预热组。增长档 960 次峰值读取实际用时 60.042 秒，吞吐略低于每秒 16 次的计划速率。

### 稳态分路径耗时

每格为 P50 / P95 / P99，单位 ms。D01–D08 为既有 R81 开发题集前八个可答问题，在 83 号发行上查询。同一阶段的每条请求归入一行。

| 路径 | 每档样本数 | 原规模 | 增长档 |
| --- | ---: | ---: | ---: |
| 发行头 | 4500 | 10.84 / 24.26 / 53.03 | 11.13 / 26.48 / 65.43 |
| 图谱 | 2700 | 32.40 / 60.15 / 127.77 | 31.09 / 61.00 / 128.59 |
| 无词浏览 | 900 | 19.30 / 65.83 / 106.42 | 20.51 / 83.44 / 103.17 |
| 聚焦词 | 900 | 19.29 / 38.50 / 72.50 | 19.20 / 41.67 / 112.20 |
| 宽词 | 900 | 23.55 / 59.85 / 127.92 | 23.92 / 68.40 / 85.34 |
| 筛选词 | 900 | 21.95 / 71.74 / 94.37 | 22.84 / 76.09 / 122.89 |
| D01 | 449 | 43.66 / 101.41 / 139.12 | 61.23 / 137.12 / 206.75 |
| D02 | 450 | 43.25 / 101.62 / 141.44 | 109.07 / 170.26 / 280.42 |
| D03 | 451 | 44.00 / 98.96 / 147.41 | 101.24 / 147.16 / 209.30 |
| D04 | 452 | 48.27 / 107.31 / 174.25 | 98.87 / 160.29 / 241.32 |
| D05 | 451 | 45.31 / 104.25 / 151.60 | 62.23 / 146.60 / 196.09 |
| D06 | 450 | 42.94 / 102.78 / 150.04 | 108.49 / 159.11 / 243.26 |
| D07 | 449 | 44.12 / 99.58 / 140.90 | 105.36 / 151.59 / 234.74 |
| D08 | 448 | 66.86 / 108.07 / 225.78 | 100.57 / 160.65 / 239.26 |
| 助手 SSE | 450 | 51.02 / 92.70 / 149.73 | 57.96 / 110.84 / 175.60 |

### 缓存与资源

| 稳态观测 | 原规模 | 增长档 |
| --- | ---: | ---: |
| 分面选集查找 | 7,240 | 7,263 |
| 主缓存命中 | 5,565 | 4,560 |
| 最近结果补充命中 | 307 | 0 |
| 执行成员核验与分面重算 | 1,368 | 2,703 |
| 合计复用率 | 81.11% | 62.78% |
| 成员核验平均耗时 | 15.67 ms | 18.95 ms |
| 分面重算平均耗时 | 28.90 ms | 45.17 ms |

增长档增加了游标正向检查，策略变动也可能触发事务重读。分段均值按本阶段累计计时差除以实际执行次数计算。复用率为主命中与补充命中之和除以主查找次数，分母含首次加载和策略变更，不能直接等同于纯热点命中率。可确认增长后复用减少、分面重算增多。单次宽词权重、交错访问和策略修订各自的影响需分开验证。暂不扩大缓存，也不放宽撤回检查。

两档各采集 75 个 MySQL 容器样本，最长采样间隔分别 27.09 和 26.84 秒。工作集采样峰值 788.4 / 900 MiB、813.0 / 900 MiB，增长档约 90.3%。样本中无重启或 OOM 标记，峰值不代表持续占用或整机峰值。临时服务已退出，临时容器及匿名卷回收已核验。下一步对照增长档选集权重分布、未准入原因和 MySQL 内存组成。保留全拓扑治理与恢复验收。

### 回执复算

原机受限目录为 `.runtime/bizatlas-v2/r83-mixed6/`。两档使用相同的五个应用 JAR，摘要在各自 runtime.json。requests.jsonl 逐次记录路由、时隙与耗时，phases.jsonl 为阶段读数，policy.jsonl 和 resource.jsonl 为权限与资源样本。增长档另有 growth.json 与 growth-readback.json。以下[离线复算脚本](../../../v2/scripts/summarize-r83-mixed.py)只读本机回执，不启动服务或签发全拓扑结论。

```sh
python3 v2/scripts/summarize-r83-mixed.py .runtime/bizatlas-v2/r83-mixed6/run-a106601c1079
python3 v2/scripts/summarize-r83-mixed.py .runtime/bizatlas-v2/r83-mixed6/run-7d1228f13cad
```

## R83 第七批增长档观察

2026-12-15，在同一 3,611 项增长档用既有分组拓扑和请求组合复验 72 秒稳态及两轮读者资格变更。候选使用 Authority `f262b23`，其余应用沿用第六批制品。已核对授权撤销与恢复、不同主体续页拒绝、旧水位游标拒绝和读侧结果摘要。临时输入保持构拟标记。

候选稳态记录 558 个实际请求，漏发 36，非预期响应为 0。基线记录 371 个实际请求，漏发 223，HTTP 503 三次。两组实际发出量和共享宿主负载均有差异，不能据此计算端到端提速或判定容量通过。

候选稳态 139 次分面重算中，112 次进入宽词备用准入检查，均超过 6,000 单项上限。平均权重 7,597，观测最大值 7,806，备用命中仍为 0。其余重算包含浏览及较小候选。分面 MySQL 查询平均 121.83 ms，Java 聚合平均 5.67 ms。该窗口证实宽词超限是本次稳态零备用命中的直接原因，尚未验证提高上限对交错访问及原规模热点的影响。

基线与候选私有回执位于 `.runtime/bizatlas-v2/r83-cache-search-next/` 的 `run-822dc65fed5c` 与 `run-ff0475bdfbf0`。正式上线、完整拓扑容量及固定预算下的方案对照分别待验。 [分面冷载优化](PERFORMANCE_PLAN.md#第七批--分面冷载与缓存准入)
