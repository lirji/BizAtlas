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

## 32 GiB 本机资源预算与预演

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
