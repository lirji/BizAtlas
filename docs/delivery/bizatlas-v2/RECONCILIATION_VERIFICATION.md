# R81 搜索投影对账与可靠消息验证

## 目录对账的 Broker 位点确认

新目录对账执行器在 MySQL 持久化业务结果或死信后，按 `topic`、Broker 和物理队列计算下一个读取位置，等待 Broker 同步返回。CLI 与 XXL-JOB 沿用单轮处理数。分配改变及依赖异常沿原请求幂等重试。

使用隔离 MySQL Schema、唯一 RocketMQ 主题和消费组、独立 R81 Elasticsearch 副本。剥除死信写权限时批次失败且两类收件记录均为 0。Elasticsearch 不可用时保留业务请求，两个终态坏消息只留下原始正文摘要。恢复后，同组重拉核对 175/175 模块，真实 Broker 持久位点 3/3、积压为 0。再次启动消费组，结果仍为两个死信及一个业务收件记录。原始结果为 `.runtime/bizatlas-v2/batch-validation/mq-reconciliation.log` 和 `reconciliation-dead-letter/receipt.json`，同目录留有 Broker 位点原文。正式治理多副本和缓存、助手共同水位继续在完整拓扑验证。

## 正式运行的常驻治理与共同位点

正式运行器给 Authority 配置 `BIZATLAS_V2_GOVERNANCE_RELAY_CONTINUOUS`，给 Search 与 Graph 配置 `BIZATLAS_V2_GOVERNANCE_PROJECTION_CONTINUOUS`。三个服务复用现有在线 JVM。Search 与 Graph 各占用两个后台线程，按发布与撤回继续使用各自消费组。开启常驻投影时由当前 Keycloak 通过客户端凭据续签令牌。Search 请求 `knowledge.projection.read`，Graph 另请求 `knowledge.membership.read` 和 `knowledge.graph.rebuild`，两个服务主体分别按既有参考空间授权核对当前 `issuer/sub`。

Authority 保留八次有界投递及补投审计。正常投递从持久化出箱领取，收到 Broker 应答后才确认。失败按数据库时间退避，达到上限按[治理耗尽补偿](#治理耗尽补偿)处置。消费失败时重建客户端，从最后已确认的位点接续。格式无效的消息先保存物理定位和正文摘要。权威、索引、图谱或网络失败时保留事件待重试。有效事件的搜索回执和图谱 Inbox 持久化以后才确认对应物理位点。撤回继续保留精确墓碑。读侧按权威最新策略修订访问精确引用，分面和结构缓存随该修订换键。固定发行目录的两级缓存仍按原快照键读取。

可在主线隔离预演中执行草稿、独立审核、发行及撤回后，以原事件 UUID 运行如下只读核对。观察命令按实际部署标记、主题、索引及图谱命名验证项目，覆盖 Authority 确认、Broker 物理位置、Search 持久回执与 Graph Inbox。执行尾部核对时，要求待确认出箱为零，并按相同事件逐组验证。标签过滤产生的物理水位差单独保留。

```sh
python3 v2/scripts/verify-rehearsal-governance.py monitor --daily-observe \
  --project "$cutover_project" --event-id "$event_id" --output "$event_receipt"
python3 v2/scripts/verify-rehearsal-governance.py positions --daily-observe --verify-tail \
  --project "$cutover_project" --output "$tail_receipt"
```

### 治理耗尽补偿

Authority 应用 V006 后，在租约和退避到期时检查耗尽事件。发送结果未确认或最后一次租约到期时，同一事件自动重新排队一次，保留原 UUID 和自动处置时间。再次耗尽时写入人工处置时间。确定的事件格式错误也进入人工处置。日志记原事件 UUID 与失败编码，运维核对故障后使用原有 `recover-governance` 审计命令恢复领取。

在隔离预演用实际治理请求产生新事件。令当前项目 Broker 暂不可用至首轮耗尽，回读原出箱行的 `attempt_count`、`auto_requeued_at`、`manual_required_at`、`last_failure_code` 和 `published_at`。恢复 Broker 后以原事件 UUID 执行 `monitor --daily-observe`，验证两组确认及投影回执。另对构拟事件保持故障直至第二轮耗尽，回读人工处置时间、稳定失败编码和相同的自动处置时间。修复依赖后，以审计补投确认原事件收敛。两组用例均保留 MySQL 回执与脱敏运维日志。

## 独立验收批次的撤回补发

上次隔离 MySQL 因内存不足退出，Authority 的领取事务不能取得连接。MySQL 恢复后，原正式撤回事件 `ba4279a8-b121-4878-834a-2db812e0eafb` 仍有一次尝试且待确认。用原隔离库、原主题和本轮 Authority 制品执行 `relay-governance`。RocketMQ 成功应答后，MySQL 登记 `published_at` 并释放租约，尝试数为 2。随后的空批次回读无变化。

Broker 按原 UUID 查到同一队列的原消息和补发各一条。用各自原持久化投影和原消费组续读，Search 和 Graph 在队列 1 的共同下一位点由 1 到 2。Elasticsearch 单一完成回执的版本仍为 1，撤回文档内容一致且无索引正文。Neo4j 重启后按同一 UUID 回读一个 Inbox，保留发行 `1000000000`、策略修订 103。双 Authority 和助手失权继续沿用同一事件的原回读证据。长时、多副本、队列失联后的连续对账单独验证。

证据目录 `.runtime/bizatlas-v2/independent-acceptance/`，见 `outbox.json`、`rocketmq-event.log`、`projection-final.log` 和 `projection-resume-77d23059/common-watermark.json`。

独立执行器从冻结 R81 目录接受精确发行、来源摘要和 175 个模块的预期总数。MyBatis-Plus、Mapper XML 与 Flyway 管理专用 MySQL。对账请求和 `ReferenceReconciliationRequested.v1` 在一个事务登记，事件使用同一个稳定 UUID 作为业务键及消费幂等键。该事件只携带发行定位、摘要和数量。

- 投递用 InnoDB 行锁和租约领取，提交后才发送。收到 RocketMQ 确认再落回执。断连按递增时间重试，最多八次。租约丢失后旧执行者不能确认，允许下游看到重复消息。
- 消费时核对消息键、事件版本和数据库中的原请求。Elasticsearch 在一次搜索响应返回总数量与精确发行及摘要的命中数量。对账结果和 Inbox 一次提交，再确认 MQ 位点。
- 实际 RocketMQ 5.5.1、MySQL 8.4.11、Elasticsearch 9.4.8 联调通过。重复登记和变更来源用例验证原记录只保留一份。消息服务失联后恢复发布，搜索失联时保留未消费位点，搜索恢复后核对 175/175，重复消息只保留一个业务结果和 Inbox 回执。

使用发布的 RocketMQ 二进制，校对官方 SHA-512。隔离 Docker 容器只映射必要的回环端口。治理发行和跨存储水位继续实施。运行证据见 `.runtime/bizatlas-v2/reconciliation-r81-retry.log` 和 `reconciliation-r81-final.log`。 [Apache RocketMQ 发布](https://rocketmq.apache.org/download/)

## 投递耗尽与人工补投

第八次发送失败记录 `DISPATCH_ERROR`，最后一次领取在没有确认的情况下过期记为 `LEASE_EXPIRED`。轮次次数、累计次数和最近失败均可用 `status <request-id>` 查询。`replay <request-id> <command-id> <reason>` 仅接受耗尽且尚未入账的请求。命令与补投审计在同一事务提交，同键同理由返回原回执，同键异参拒绝。每轮继续使用同一消息业务键。出现确认丢失后到达的原事件时，已入账业务回执优先。

真实 MySQL 从 V001 升级后保存已有的八次尝试，并确认最后一次租约耗尽。另一个 R81 请求实际调用 RocketMQ 八次，使用回环未监听端口验证失联。演练只推进隔离库的下次可领时间，以较短时间覆盖八次发送。故意去掉审计写权限，验证更新和审计一并回滚。两个进程并发使用同键只提交一个回执。恢复实际 RocketMQ 后第九次领取完成发送，Elasticsearch 核对 175/175，仅一条 Inbox。模拟发送确认丢失后，已有业务回执仍为 `COMPLETED` 并拒绝新补投。证据为 `.runtime/bizatlas-v2/reconciliation-replay-r81.log` 及同名 `-receipt.json`。

`ReconciliationMysqlTest` 在 Maven 验证中通过 Testcontainers 启动一次性 MySQL 8.4.11。实际覆盖 V001 升级、两类失败、并发同键补投、拒绝过期租约确认及最终消费。具备 Docker 的机器随 `mvn -f v2/pom.xml -pl projection-reconciliation -am test` 执行。缺少 Docker 时该项会显示为跳过。首次本机实测一项通过、零跳过，日志为 `.runtime/bizatlas-v2/reconciliation-testcontainers.log`。 [Testcontainers MySQL](https://java.testcontainers.org/modules/databases/mysql/)

## 首次投递前的任务控制

执行器支持 `control <request-id> <command-id> <pause|resume|cancel> <reason>`。`status` 返回 `PAUSED` 或 `CANCELLED`。首次领取前可暂停，恢复后沿用同一请求和事件标识。暂停中或尚未领取的活跃请求可取消。领取后由原投递租约和失败补投规则处理。控制变更和审计在同一 MySQL 事务提交，同键同参回读原回执，同键异参拒绝。

真实 MySQL 从 V001 升至 V004，原八次尝试保留为 `ACTIVE` 并沿既有规则报告租约过期。并发暂停只提交一条审计，撤去审计写权后状态回滚。暂停期间实际未领取。恢复后经真实 RocketMQ 和 Elasticsearch 核对 175/175。另一个请求取消后，向隔离的实际队列投递相同的迟到事件，消费位点推进，业务 Inbox 与对账结果仍为空。证据为 `.runtime/bizatlas-v2/reconciliation-controls-r81.log`、同名 `-receipt.json` 和 `reconciliation-controls-upgrade-r81.log`。

## 消费死信

消费时区分 `MALFORMED_EVENT` 和 `REQUEST_MISMATCH`。死信保存在 MySQL，包含物理消息定位、正文 SHA-256 和失败编码。`failures` 返回最近 100 个回执。相同物理消息重拉复用原回执。只有死信已落库、正常消息已完成时才确认批次。依赖暂时失联时保留批次供重拉。演练可用 `BIZATLAS_V2_RECONCILIATION_TOPIC` 追加小写字母和数字后缀，生产者及消费者组随之隔离。

同一真实 RocketMQ 队列依次投放重复字段、精确来源不符、合法 R81 对账。撤去死信表写权时，实际消费报错且两类回执均为零。开启写权并令 Elasticsearch 失联时，两个死信已持久化，业务 Inbox 仍为零。恢复后重拉复用原两条死信回执，正确请求核对 175/175，仅有一条业务 Inbox。一次性 MySQL 的 V001 至 V003 升级及租约回归同时通过。证据为 `.runtime/bizatlas-v2/reconciliation-dead-letter-r81.log` 及同名 `-receipt.json`。

## 实际调度

从 XXL-JOB 3.5.0 官方标签构建 Admin，以独立 MySQL 库启动。在同一私有网络命名空间启动 BizAtlas 执行器。Admin 用应用令牌核验自动注册，执行器只装载固定 BEAN 任务。Admin 和执行器端口均无宿主映射，GLUE 禁用。

通过 Admin 的管理接口建立两个周期任务。先定时投递 R81 请求并核对 Outbox 已确认，再定时消费，用同一 Elasticsearch 别名核对 175/175。实际 SQL 回读一条 Inbox。任务表保存两个任务的触发和回调状态 200。一次重叠投递按配置记为丢弃，且没有额外发布。验证后停用两个任务并停止执行器。回执见 `.runtime/bizatlas-v2/xxl-r81-final.log` 和 `xxl-r81-receipt.json`。 [XXL-JOB 3.5.0](https://github.com/xuxueli/xxl-job/releases/tag/3.5.0)

### 日常两项定时对账

日常写权启用后，`referenceReconciliationDispatch` 每 30 秒按原分片投递，并在每个 UTC 15 分钟窗从挂载的 R81 快照幂等登记一次请求。`referenceReconciliationConsume` 每 45 秒从原消费组继续。已确认或已入账的请求沿同一 UUID 收敛。消费持久化差异或死信并确认位点后，以稳定错误码回报任务失败。下游异常正文及堆栈留在应用边界内，调度日志与回调使用稳定编码。两项周期在调度锁内一起切换，转入停写后保留任务记录及历史。

隔离验收从实际两项 Admin 作业记录开始，等待自然触发，核对同一 R81 请求的发布时间、释放租约、175 个已索引与已匹配模块、唯一 Inbox，以及两项新调度日志的触发和回调状态。空批次回调不能代替这组业务证据。短时切断隔离搜索后复查消费失败回调、原队列位置和未完成请求，恢复后用原 UUID 核对持久化结果。停写后再等待一个定时间隔，验两项任务已停、下次触发值为零，且现有业务回执继续可读。日志只保留时间、任务名、错误码与需要关联的事件 ID。

### 按调度分片投递和继续处理

在隔离调度组登记制品自带的 BEAN `referenceReconciliationDispatch`，选择 `SHARDING_BROADCAST` 和 `DISCARD_LATER`。每次调用只领取一条本分片的待处理请求。每个请求按原 UUID 的 CRC32 对当前执行器数取模，领取和耗尽扫描使用同一个分片条件。扩缩容后，下一轮可接手其他分片到期的请求。MySQL 原租约、退避和确认规则继续生效，Broker 仍按原 UUID 接收消息。单执行器及 CLI `dispatch` 都覆盖全部待办。调度回执包含分片位置和实际确认的事件 ID。

`referenceReconciliationConsume` 仍可按单执行器定时触发，物理队列分配和位点由 RocketMQ 消费组管理。处理失败可用 `status <request-id>` 查询退避、尝试和租约。周期任务到期后续办。尝试耗尽的人工补投继续使用带审计的 `replay` 命令。生产导入仍由原作者当前授权下的 Production 用例续办，质量任务保留既有人工审核，投影重建沿现有精确快照和调用凭据。上述三类作业尚待调度接入与独立验收。

本机候选 `2c711a1` 的对账模块 Maven 验证 7 项通过、零跳过。真实 MySQL 核对两分片各自领取和耗尽扫描，有效租约在缩容后仍受保护，过期后由单执行器领取并拒绝旧令牌确认。

另开 ARM64 Docker 隔离窗口验证 Admin 3.5.0。实际 `/auth/login` 返回 200，隔离专用库应用四项迁移并登记两条 R81 请求，RocketMQ 单独建主题。首次执行器启动超过 Docker API 等待预算。后续检查时执行器容器进入 running 状态，未发生 OOM。复用原输入恢复时，Admin 未在就绪窗口内响应。同时观测到宿主 swap 使用约 10.8 GiB。两次均停止了验收进程，真实双执行器回调、缩容续投及 Broker 对账待复验。本轮 XXL-JOB 保持 L4。证据位于 `.runtime/bizatlas-v2/local-target-acceptance/xxl/`，其中 `maven-verify.log` 为通过结果，`live-admin.log` 和 `live-admin-worker-start-timeout.log` 为实测边界。

## 治理撤回事件投递

真实治理事务已撤回 R81 演练库中的精确知识版本。单次投递命令以 MySQL 时间领取一条，RocketMQ 确认前保留待投递状态。断开消息服务后尝试计数为 1 且未确认。恢复后两进程并发，数据库总尝试为 2，只有一个进程写入确认，消息服务可以按同一事件 UUID 查到实际消息。初跑发现共享数据库默认使用 UTC+08，修复后以 UTC 初始化可领取时间并重新演练。证据为 `.runtime/bizatlas-v2/governance-relay-r81.log` 与 `governance-relay-r81-receipt.json`。 [事件 Schema](../../../v2/knowledge-authority/events/knowledge-version-withdrawn-v1.schema.json)

`relay-governance [条数]` 保持单条默认值，并支持至多 25 条的有界批次。批次共用一个 MQ Producer，逐条在领取事务提交后发送。完成条件同时包括 RocketMQ 成功和 MySQL 当前未过期租约的确认。迟到执行者的确认和退避更新均受租约令牌与 MySQL 时间约束。命令遇到错误即退出，已确认事件保留，剩余事件按到期时间交由后续执行。Broker 接收后租约过期的事件可按原 UUID 再投，消费侧沿用稳定事件标识。

在隔离 MySQL 使用已演练治理事件的副本，设置五条出箱记录，验证真实 RocketMQ 投递。批次首条已确认，第二条在故意过期后无法落库确认，未领取的记录仍保留。后续重新领取，以三个原业务键从 Broker 回读的消息条数分别为 1、2、1。三个事件最终都持久化确认，已耗尽和未来才可领取的记录保持原状态。单条调用、空批次及 26 条参数拒绝均有回执。原始证据位于 `.runtime/bizatlas-v2/stage2-relay-batch-proof.log`、`stage2-relay-batch-receipt.json` 及对应日志。本组验证出箱侧的可恢复投递，连续投影消费水位和重复副作用仍按各投影验收。

## 事件 Schema 运行校验

V2 用 V1 已接入的 networknt 3.0.7 执行 Draft 2020-12 校验。治理出箱、搜索、图谱和目录对账执行器从各自制品加载同一组版本化 Schema。保留原消息标签、业务键和正文结构，治理数值沿用既有消费者的边界。四项单元回归覆盖在线发布、历史撤回、错类型、越界数值、重复字段、尾随 JSON 和对账整数编码。

真实 MySQL 8.4.11、RocketMQ 5.5.1 和 Elasticsearch 9.4.8 重跑目录对账。死信写权限缺失时两类回执均为零。恢复写权限后注入 ES 失联，两种错误已归档而正常对账继续等待。恢复 ES 后重拉，死信仍为两条，业务收件回执为一条，R81 目录核对 175/175。证据为 `.runtime/bizatlas-v2/l5-schema-reconciliation.log` 和 `l5-schema-reconciliation-r81-receipt.json`。

V2 十个制品及 Maven 运行依赖清单构建通过。归档日志为 `.runtime/bizatlas-v2/l5-reactor.log`。治理消息持续消费、水位、跨版本演练及死信恢复继续单独验收。 [事件契约](CONTRACTS.md#rocketmq-事件契约) · [Neo4j 实测](GRAPH_VERIFICATION.md#图谱发布消费回执)

## 治理投影逐批确认与恢复

Search 与 Graph 的 `consume-publication [轮数]`、`consume-withdrawal [轮数]` 保留原单轮调用，指定 2 至 120 轮时输出逐批 JSON 回执。单次拉取最多四条，空轮最多等待五秒。沿用各投影自己的发布、撤回消费组。每批先验证事件并完成全部业务处理，再按实际收到的物理队列推进 Broker 位点。Broker 响应后输出 `poll`、`acknowledged` 和 `positions`，空批次无位点可提交。批处理失败结束本次调用，已经写入的效果可依原事件键幂等重放。多队列的 Broker 位点确认逐个完成，重启从每个队列各自已确认的位点续读。 [RocketMQ 客户端实现](https://github.com/apache/rocketmq/blob/rocketmq-all-5.5.1/client/src/main/java/org/apache/rocketmq/client/impl/consumer/DefaultLitePullConsumerImpl.java)

复验使用隔离主题和发布消费组。用已落地的精确发行事件分段投递，保持消费者进程不退出。每次用 `mqadmin consumerProgress` 比较 Broker 尾部及两个消费组的确认位点。在后续消息前令回环权威代理返回 503。恢复后启动原组，复查待处理消息、ES 文档版本及 Neo4j 回执。本轮发布路径使用真实 RocketMQ、Elasticsearch、Neo4j 和 Authority/MySQL。使用一个物理队列、同一发行事件的十二次投递及从真实发行抽取的隔离图谱，共 188 个节点、240 条关系。两个消费组在各自同一进程内从位点 4 继续推进到 8。注入权威 503 后 Broker 尾部为 12，确认位点仍为 8。恢复后两组只处理剩余四条，强制停止后位点仍为 12。ES 精确文档版本为 1，Neo4j 只有一条发布回执，默认单轮空批输出沿用原格式。消费回执为 `.runtime/bizatlas-v2/l5-closure-consumers/receipt.json`，同目录保留 Broker 位点原始输出。多分区重平衡、隔离环境长时负载、撤回多轮和跨投影公共水位仍需验收。

补做单进程双物理队列续读。两个消费组的队列 0 先齐平至 4，队列 1 再齐平至 4。503 后只有队列 1 累积 4 条，恢复后两组均收敛为队列 0 位点 4、队列 1 位点 8。ES 和 Neo4j 保持一份业务效果。独立消费者实例重平衡、长时负载和跨投影对账仍按完整专项门禁验收。 [进度](PROGRESS_STATE.md#核心技术集中验收) · 本机回执 `.runtime/bizatlas-v2/l5-closure-consumers-multiqueue/receipt.json`。

在受控 R81 影子库的三个已批准草稿修订上实际发布并撤回。撤回前 ES 三个精确文档各为物理版本 1。拒绝 Outbox 写入时发布回滚，普通读者尝试撤回得到 403。管理员同键重试返回既有业务回执。每次撤回后，原精确成员接口均返回 404。

实际 RocketMQ 在权威返回 503 时，Search 和 Graph 撤回组均保留在位点 0，队列尾为 6。使用原组恢复后均追至 6。三个 ES 墓碑均为物理版本 2，三个 Neo4j 失效标记及各自 Inbox 均已落库。额外重投旧撤回及迟到的首次发布后，发布组均追至 8，墓碑未恢复正文，Neo4j 失效标记仍为三条。回执保存于 `.runtime/bizatlas-v2/l5-specialty-governance-rounds-retry/receipt.json`，同目录保留命令及 Broker 原始回执。部署并行改写同一路径的第一次迟到重验失败，最终重验固定制品副本并续用原 Broker 位点。治理死信回放、缓存和 AI 订阅、HTTP/MQ 全追踪，以及持续高并发对账仍需验收。

## 治理死信与权威原事件回放

Search 启用独立 Elasticsearch 日志索引后，先登记事件声明，再处理投影，完成后追加持久回执。Neo4j 沿用原投影事务及 Inbox，另行持久化解码失败。两个消费者按消费组、主题、Broker、队列和物理位点派生死信键，只保留已校验的事件 UUID、错误编码与正文摘要。只有成功落库的解码失败可确认位点。权威、事务和网络异常留在原消费路径。Search 回执索引使用创建语义和内容复核，重复确认复用同一记录。 [RocketMQ 消费重试](https://rocketmq.apache.org/docs/featureBehavior/10consumerretrypolicy/) · [Elasticsearch 创建操作](https://www.elastic.co/docs/api/doc/elasticsearch/operation/operation-create)

真实 RocketMQ 5.5.1、MySQL 8.4、Elasticsearch 9.4.8 及 Neo4j 5.26.34 通过撤回演练。旧制品先提交位点 1，新制品复用同一消费组进到 2。随后在旧 Tag 上送入未知 `.v2` 正文，搜索日志索引无写权限时提交位置为 2，队尾为 3。恢复权限并回放原 Outbox 后，Search 和 Graph 在该队列均确认到 4，各落一条同摘要死信。同一回放命令重复执行得到相同 Broker 回执，改写原因被拒绝。MySQL 已确认 Outbox 仍为 6 条，ES 精确墓碑版本为 1，Neo4j 对应撤回 Inbox 一条。 [操作步骤](../../../v2/README.md#治理事件隔离与回放)

另用双物理队列和每组两个实例实测重平衡。起跑至首轮投递结束为 96.9 秒，两组均各提交队列位置 80/80。停止每组消费队列 0 的实例后，幸存实例接管，同两队列均追到 84/84。该演练实际投递 168 条已确认撤回事件的物理副本，ES 精确墓碑和 Neo4j Inbox 仍各一份。

回放与重平衡回执分别保存在 `.runtime/bizatlas-v2/l5-close-governance-93cee95e/` 与 `.runtime/bizatlas-v2/l5-close-governance-317c1c10/`。未来契约版本共存、全业务共同水位、关联补偿和长时间混合负载继续验收。

## 未确认出箱耗尽补投

隔离治理库应用 `V005__governance_outbox_recovery.sql` 后可执行 `recover-governance <eventId> <commandId> <reason>`。只有未确认、已达到普通投递尝试上限且领取或退避期限结束的事件才能恢复。原事件保留 UUID 和业务数据。恢复领取资格及保存原尝试数同事务提交，同命令重复执行复用回执。实际发送和确认继续由 `relay-governance` 负责。

真实 MySQL 与 RocketMQ 联调中，普通投递任务跳过已耗尽事件，仍持有效租约时拒绝人工恢复。拒绝更新审计表时，出箱保持八次尝试及未确认。恢复权限后两个进程并发使用同一命令，持久化一次重排队。普通投递器随后以原事件 UUID 收到一次 Broker 确认。同命令确认后再次执行未增加消息。回执 `.runtime/bizatlas-v2/product-model/outbox-recovery/receipt.json`。

## 浏览器发行事件跨投影恢复

从隔离 R81 副本的真实浏览器操作新建草稿、提交审核、批准及探索发行。Authority 在 MySQL 提交在线发行 R1000000000、策略修订 82 及对应的 `KnowledgeVersionPublished.v1` 出箱。受限执行器向独立 RocketMQ 主题投递，Search 消费后 Elasticsearch 保存精确知识版本，分区 0 的下一位置为 1。

Neo4j 首次取权威拓扑时因演练库缺少 `relation_version` 收到 503。Broker 回读该图谱消费组仍为位置 0。补齐同一 R81 的关系表，恢复投影调用凭据并延长有界拉取窗口后，使用同一主题、原消费组和原事件完成消费。Neo4j 保存 2,196 个节点、2,661 条边的发行拓扑，Inbox 回读的发行号与策略修订均与权威一致。图谱下一位置同样为 1。此次恢复核对单次发布，浏览器撤回后的权威拒绝另有回执。同一笔撤回的跨投影对账、知识缓存联动及连续混合负载仍需验收。

证据位于 `.runtime/bizatlas-v2/full-delivery/browser-1647a9cf/` 的 `publication-relay.log`、`publication-search-service.log`、`publication-graph-projection.log`、`graph-recovery-broker-offset.log`、`graph-recovery-consume.log` 和 `browser-publication-recovery.json`。 [浏览器知识管理](LOCAL_RUNTIME.md#浏览器知识管理)

### 同一次发行及撤回的跨投影水位

用 `2409097` 制品在两套独立 R81 MySQL 库和真实 Keycloak、Gateway、Production、Authority 上执行作者草稿、PNG 上传、送审、独立审核员批准、探索发行和撤回。发行 R1000000000/v1 的策略修订为 82，撤回为 83。浏览器在治理发行后回读精确 V2 知识标题，当同一版本撤回后得到 404。真实 RocketMQ 在同一物理队列登记该次发布和撤回，源 Outbox 每条只确认发送一次。

初次启动撤回消费者时，四轮拉取均未取到消息。由 Broker 按原事件 UUID 查到队列 1 偏移量 1，使用原主题、原消费组和原索引继续，沿用源库已有结果。Search 连接未监听的 ES 地址时没有确认消息。回到隔离 Elasticsearch 后，Search 与 Graph 各确认原事件一条，队列 1 的下一位置均为 2。Elasticsearch 留下同版本的 `WITHDRAWN` 标记并移除索引正文，Neo4j 的撤回记录与 Inbox 同时返回修订 83，精确发行和事件与权威记录一致。

回执为 `.runtime/bizatlas-v2/business-closure/governance-80922d74/common-watermark-resumed.json`，同目录保留 Broker 查询、失败日志及两组确认日志。此证据覆盖同一笔真实发行、撤回、搜索断连及原位点续读。长时混合负载、缓存及助手订阅仍待联合验收。 [业务进度](PROGRESS_STATE.md#业务迁移集中收尾)

### 正式联合发行撤回的跨投影回执

隔离 MySQL 中构拟联合发行撤回后，第一次 RocketMQ 发送超时。保留同一 Outbox UUID，核对尚未确认后续投。Search 的索引连接失败时确认数为零，恢复后与 Graph 在原队列 0 各确认一条，下一位点均为 1。重启 Elasticsearch 和 Neo4j 后读回同一 UUID、R81/v1 及策略修订 103。Search 核对历史发行完成日志，Graph 核对撤回标记和 Inbox。Authority 对撤回卡片返回 404，并隐藏触及该精确端点的正式关系。该历史发行测试沿既有权威过滤路径。后续验证在线正式来源使用的 Search 墓碑、缓存及助手共同水位。回执 `.runtime/bizatlas-v2/business-closure/remaining-four/formal-projected-retry-001bd7f0/persisted-watermark.json`。 [正式治理](LOCAL_RUNTIME.md#正式关系与集合联合复核)

在线探索来源序号 `1000000000` 纳入正式发行后，在隔离环境撤回。Authority 即时停止披露该精确卡片及其关系。重启 Elasticsearch 与 Neo4j 后，Outbox、Search 墓碑和日志、Graph 墓碑和 Inbox 均回读同 UUID `9454ffb9-4062-4aa4-987f-9327ffba6789`、版本 1、策略修订 103。两个消费组各自在队列 1 确认至位点 1。Search 在索引不可用时保留位点，恢复后完成一次持久化确认。证据 `.runtime/bizatlas-v2/business-closure/final-acceptance/formal-projected-506029c3/persisted-watermark.json`。缓存和助手的共同水位仍待验。

### 正式撤回的双实例缓存和助手回读

新一轮构拟正式联合发行完成独立复核、变更后审批失效、回执重放和原子回滚。两台 Authority 实例在策略修订 102 分别预热同一授权分面。策略修订 103 的一次正式撤回后，两台实例都停止披露该精确知识，助手真实 MySQL 历史回放仅保留原问题。正式活跃读入口同时拒绝卡片并移除对应关系。回执 `.runtime/bizatlas-v2/business-closure/final-acceptance/formal-projected-cd3f0e7f/readside-watermark.json`。

原事件 `ba4279a8-b121-4878-834a-2db812e0eafb` 在 RocketMQ 队列 1、偏移 0 已查到。发送方等待 Broker 确认超时，Outbox 仍保留待确认状态。Search 索引断连后，从原位置接续。Graph 在权威超时后保留位点，权威恢复后串行消费原事件。两组均确认至队列 1、下一位置 1。分别重启 Elasticsearch 和 Neo4j 后，读回同 UUID、发行 `1000000000`、版本 1 和策略修订 103 对应的失效记录。Search 移除索引正文，Neo4j 的 Inbox 与失效记录一致。 [运行环境](LOCAL_RUNTIME.md#集中收尾的隔离环境复验)

本次复核使用 Broker 已存在的消息，没有再提交撤回。联合回执 `.runtime/bizatlas-v2/engineering-closure/formal-common-watermark.json`，保留两个投影的消费日志及回读记录。持续混合运行和未确认 Outbox 的后续处理按原门禁执行。

## 固定发行跨存储核对

在参考服务已就绪时注入当前 JWT `BIZATLAS_V2_RELEASE_READ_BEARER`，包含 `catalog.read`、`knowledge.membership.read` 和 `resource.reference.read`。同时配置现有只读 Elasticsearch API Key、明确索引命名空间及 Neo4j 凭据。`check <snapshot>` 直接读取 Elasticsearch 的实际发行别名，不需要 MySQL 对账账号。

```sh
python3 v2/scripts/verify-reference-release.py \
  --catalog /path/to/catalog-r81.json --module module.manufacturing.plm-change \
  --graph /path/to/plm-r81-graph.json \
  --resources /path/to/asset-registry.json --resources-sha256 "$BIZATLAS_V2_RESOURCE_MANIFEST_SHA256"
```

测试在一次本机 R81 演练中实际核对 MySQL 目录的精确发行与源摘要、Elasticsearch 175/175、Neo4j 图谱 9 个节点与 8 条关系，以及 MinIO 参考 PNG 的 175794 个字节和完整摘要。缩减预期目录条目或去掉令牌的素材范围时，命令均失败退出。该命令覆盖登记的固定发行与指定图谱、素材。连续的发行事件水位和增量补偿继续实施。证据为 `.runtime/bizatlas-v2/cross-store-reference-r81.log` 与同名 `-receipt.json`。
