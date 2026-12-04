# R81 影子数据库恢复及契约回放

从已恢复健康的 V1 日常 MySQL 生成新的单事务备份。压缩文件为 34575187 字节，已校对 gzip 和 SHA-256。源文件只保存在本机受限运行目录。恢复进同版 MySQL 8.4.11 的独立 V2 影子库，导入账号只能操作该专用库，导入结束后锁定。应用回放使用只读账号。

## 实际对账

- 用相同版本的 MySQL 客户端重导。35 张表的 CREATE TABLE 及有序 INSERT 数据 SHA-256 全部匹配。比较工具只输出表清单和差异。 [对账脚本](../../../v2/scripts/compare-shadow-dumps.py)
- 核对 `EXPLORE` 头为 R81，20 项项目、564 项工作台任务、2336 条存储知识版本、16 条助手回合。知识版本口径为数据库历史版本行。
- 以原 R81 Java 制品启动只读影子实例，关闭 Seed、Flyway 写入及模型外联。参考读者回放 R81 首页、PLM 搜索、R80 制造地图、精确卡片、两跳关系及原图。项目所有者回放项目列表和当前账号助手会话。八项状态、内容类型和响应内容摘要一致。JSON 忽略不透明游标的字面随机值并比较是否存在。 [HTTP 回放](../../../v2/scripts/replay-v1-shadow.py)
- 回放进程已停止，保留影子库及来源备份作为后续迁移证据。日常入口重新确认数据库及网页均为 R81，种子摘要 `7ff4a49ce487607a`。

本次验证覆盖原制品使用恢复数据的读兼容性。后续需要对 V2 领域入口分别核身份映射、实时授权与撤回、写权限、增量追平和失败补偿。日志为 `.runtime/bizatlas-v2/v1-r81-shadow-restore.log`、`v1-r81-shadow-http.log`、`v1-after-resource-recovery.log`。 [阶段门禁](MIGRATION_PLAN.md)

## R81 影子库正反向增量演练

在 896 MiB 的独立 MySQL 8.4.13 内恢复两个新命名的 R81 副本，合计 335 秒。用构拟事务变更规划、任务、工作草稿、会话及工作空间授权各一条，模拟带截止点的更新型增量。候选副本先执行事务并回滚验证，随后重跑提交，再重跑时五类均无重复变化。正向操作合计 92 秒，两份一致性重导的 35 张表结构与有序数据摘要零差异。

在候选副本另外产生两条构拟规划和会话写入，反向保全到原副本，操作及重试合计 4 秒。完整的 35 表对账再次零差异，探索发行保持 R81，容器无 OOM。样本已提交数据无损。计时分别记录恢复、数据操作与对账，正式 RTO/RPO 须在最终目标拓扑核定。当前演练覆盖同结构逻辑更新，分域转换、插入和删除增量、对象和投影位点、同窗口写入权交接继续沿原门禁验收。证据 `.runtime/bizatlas-v2/concentrated-acceptance/shadow-delta.log` 及同目录的三个正向事务回执、反向回执。

### 受限 MySQL 容器重启回读

原 R81 冻结备份校验 SHA-256 后，在新建隔离卷使用 MySQL 8.4.13 及 896 MiB 容器上限恢复。冷启动含导入实际 108 秒。首次回导附加排序，触发大 JSON 表的 sort buffer 报错。复用已恢复卷，重启后按原备份的 `--hex-blob` 等相同选项重导，35 张表的建表和数据摘要无差异。启动到逐表验算 110 秒，容器采样 568.9 MiB，无 OOM。R81、20 项项目、564 项任务及 2,336 个知识历史版本均可回读。范围为 V1 基线备份的隔离恢复。V2 分域增量和应用写权回退需要正式预演链路验证。回执位于 `.runtime/bizatlas-v2/independent-acceptance/mysql-rehearsal.log` 和 `mysql-matched-verification.log`。

## V2 首条权威读

新进程按接入、应用用例、领域值和 MyBatis 适配器实现精确成员核对。JWT 测试发行者对应显式主体绑定，影子 MySQL 查当前空间访问。验证 R81 的 PLM 成员读和 R80 无同一成员，覆盖错误受众、缺 scope、未映射、无权限、不合法编号和异版。

另用同一影子的八表测试副本重放真实 InnoDB 撤回事务。在第一次读快照时持有策略行排他锁，提交后修订改变。服务共享锁当前读等待约 1.76 秒并重新核验，最终返回 404。原 R81 影子库保持完整。证据为 `.runtime/bizatlas-v2/authority-r81.log` 和 `authority-race-r81.log`。 [成员 API](CONTRACTS.md#权威精确成员检查)

## 持久化身份绑定

Keycloak 26.8.2 使用独立 MySQL 库。浏览器经 Authorization Code + PKCE S256 登录三个隔离测试客户端，授权码错误 verifier 返回 400，访问令牌携带原始 `iss` 和稳定 `sub`。Gateway 和目录验证实际令牌，错误受众返回 401。

在 R81 副本应用外部主体绑定迁移。R81 精确成员可读，R80 无该成员返回 404。缺权限、缺 scope、同主体号仅绑定其他发行者均返回 403，请求头无法冒用工作空间账号。停用绑定与推进披露修订在同一 InnoDB 事务完成。请求等待真实共享锁约 1.81 秒后返回 403，同一签发令牌再次调用仍为 403。现有组织目录接入、用户批量绑定审批及绑定写入服务继续在迁移阶段交付。

回执为 `.runtime/bizatlas-v2/keycloak-r81-final.log` 和 `keycloak-r81-receipt.json`。浏览器回执为 `keycloak-verification/oidc-keycloak-loopback.png`。独立副本只用于演练，原影子库仍可作对照。 [迁移](../../../v2/knowledge-authority/migrations/README.md) · [Keycloak OIDC](https://www.keycloak.org/securing-apps/oidc-layers)

## 首条治理写命令

在单独的 R81 副本补一条构拟审核单，关联真实 PLM 成员和原探索清单。以已绑定的管理员调用 V2 撤回接口。读者、缺少作用域及错误命令键分别拒绝。撤回账号缺出箱 INSERT 权限时，实际 MySQL 回滚审核、知识状态、披露修订、治理决定及审计，原 PLM 成员继续返回 200。

补齐专用账号权限后，同键并发提交返回完全相同的回执，仅落一条治理决定、一条审计及一条待发事件。异参重试返回 409。提交后成员返回 404，历史清单仍保留精确引用，原 R81 影子库未变。事件实际投递与搜索、图谱消费继续实施。证据为 `.runtime/bizatlas-v2/governance-r81-final.log` 与 `governance-r81-receipt.json`。 [接口](CONTRACTS.md#审核撤回迁移演练)

## 批准与退回演练

在独立 R81 副本放入三份构拟送审快照。验证缺 scope、读者、错误命令键和找不到审核单的拒绝。作者及同一人员的另一个账号均不能批准带授权素材的审核单，独立人员可批准。素材缺失时拒绝批准。撤去审计写权限时整个决定回滚。恢复权限后，并发同键返回同一回执，异参和非法状态拒绝。使用新的命令退回后，旧命令仍回读原批准回执，冻结快照保持原版次。R81 实际成员回读通过，撤回事务回归通过。证据为 `.runtime/bizatlas-v2/governance-decision-r81.log`、`governance-decision-r81-receipt.json` 和 `governance-withdrawal-regression-r81.log`。 [契约](CONTRACTS.md#审核决定迁移演练)

## 探索发布演练

在真实 MySQL 的 R81 隔离副本登记构拟批准稿，使用原 R81 PLM 精确知识及实际词表。缺少出箱写权限时，版本、新清单、头指针、审核和披露修订在同一事务回滚。恢复权限后并发提交相同命令，只产生一次发布。生成首份在线探索清单 `1000000000`，沿用原有关系和集合，历史清单仍可读。

从该版本起草后续修订得到同一标识的第二版，较旧的精确基准被拒绝。旧清单仍能读取第一版，新清单能读取第二版。已实测从治理出箱投递 `KnowledgeVersionPublished.v1`。首次在容器内查询超时，改用本机官方命令按 UUID 和实际位点回读，主题、标签和正文与 MySQL 回执一致。运行证据为 `.runtime/bizatlas-v2/governance-publication-r81.log`、`governance-publication-r81-receipt.json` 和 `governance-publication-verification/publication-broker-body.log`。 [契约](CONTRACTS.md#探索发布迁移演练) · [事件定义](../../../v2/knowledge-authority/events/knowledge-version-published-v1.schema.json)

## 跨服务送审

在独立生产库通过工作稿接口保存，与治理库使用不同账号和数据库。治理端通过已签名的调用者读取精确工作修订以及 R81 原 PNG，图片字节、摘要与许可字段等值。错误预览或不足权限被拒。有意不给治理审计 INSERT 权限时，治理库中工作稿副本、图片和审核单均回滚。同键并发提交得到同一审核指纹。

作者通过生产接口保存第二个工作修订后，治理端仍能按冻结的第一版完成独立批准和探索发布。生产进程停止后，已经提交的命令仍返回原回执，新送审收到 503。首轮演练库缺少现有保存契约依赖的 `release_head`，补齐后复验通过。运行证据为 `.runtime/bizatlas-v2/review-intake-r81.log` 及同名 `-receipt.json`。 [契约](CONTRACTS.md#审核决定迁移演练)

使用同一演练已产生的精确回执，从治理出箱实际发送到 RocketMQ，再由搜索服务读取权威正文并建立 Elasticsearch 全文投影。索引的标识、版次、起始发行、正文摘要与冻结稿一致。中文全文查得一项，仍为作者保存第二版前已冻结并批准的内容。证据为 `.runtime/bizatlas-v2/production-release-index-r81.log` 及同名 `-receipt.json`。 [增量搜索投影](SEARCH_VERIFICATION.md#发布事件增量索引)

## 审核浏览

在独立 MySQL 副本中以 JWT 实际读取待办、历史冻结详情和审核原 PNG。已发行单从待办移除，详情保留 R81 起草基准及已发行精确引用。批准提示依实际 JWT 作用域和人员独立性变化。未绑定、只读成员和缺 scope 被拒，串用另一审核单的图返回 404。模拟当前身份绑定失效时，在途预览等待策略提交后返回 403，响应未披露字节，另一仍有权成员可继续读取。记录在 `.runtime/bizatlas-v2/review-read-r81.log` 及同名 `-receipt.json`。 [契约](CONTRACTS.md#审核决定迁移演练)

## 当前探索发行

用同一网关及 JWT 连续读取真实探索指针。初始为 R81，缺出箱写权限的发布事务回滚后仍是 R81。恢复权限并提交发布，指针立即返回 `1000000000`，第二次发布返回 `1000000001`。旧的精确版本仍可读。响应禁止缓存，未绑定、缺 scope 及未登录被拒；模拟权威停止返回受控 503。证据为 `.runtime/bizatlas-v2/release-head-r81.log` 及同名 `-receipt.json`。 [契约](CONTRACTS.md#权威精确成员检查)

## 规划与历史修订

从已核对的 R81 副本复制项目、项目快照及四张身份和授权依赖表。规划服务专用 MySQL 账号仅获 SELECT。真实项目所有者通过隔离 JWT 访问 V2，同一人的 20 项列表与 V1 接口完全一致，抽取项目历史修订 1 和当前修订 2 的 JSON 上下文等值。

缺令牌、缺作用域、未绑定身份及无权工作空间分别拒绝，其他所有者和缺失修订返回 404。并发停用外部身份并推进策略修订后，正在读快照的请求等待约 1.47 秒并返回 403。V1 同一所有者列表复读一致。实测保存在 `.runtime/bizatlas-v2/planning-r81-final.log` 及 `planning-r81-receipt.json`。 [接口](CONTRACTS.md#规划与历史修订)

## 规划创建与修订演练

用真实 R81 发行和 20 个 V1 项目在独立 MySQL 副本演练。写账号只能持有规划表的必要权限。故意缺少快照 INSERT 后，创建返回 503 且项目头回滚。补齐后用 PLM 精确业务模块创建并重放，校验跨所有者隔离与同键异参拒绝。两条并发修订返回 200 和 409，原快照与新快照逐项回读。

首轮按全发行施加基准撤回超出本机请求时限。将演练收敛到所选模块的准确成员，并为规划连接设置有界锁等待。复验在撤回提交后拒绝新的选型修订，已存修订保留。V1 原列表与两版历史的保存上下文对照一致。实测为 `.runtime/bizatlas-v2/planning-write-r81.log` 和 `planning-write-r81-receipt.json`。 [契约](CONTRACTS.md#规划创建与修订演练)

## 生产工作草稿

从同版 R81 恢复点把真实草稿、附件和同工作空间的权限及基准复制到独立数据库。用 SELECT 账号启动 V2，比较 V1 的列表、详情、精确基准和许可元数据，均等值。原图为 49690 字节，逐字节等值，摘要保存在 `.runtime/bizatlas-v2/production-r81-receipt.json`。

读取角色返回 403，模拟授予同一账号管理员权限后列表仍为空，他人草稿及附件仍返回 404。演练库撤回真实草稿的基准并推进策略修订后，已开始的图片请求等待约 1.51 秒并返回 404。V1 原稿和图片复读相同。演练证据为 `.runtime/bizatlas-v2/production-r81-final.log`。 [接口](CONTRACTS.md#生产工作草稿)

## 工作草稿保存演练

独立生产写入副本装入真实 R81 草稿、旧版精确基准及当前分类。V1 与 V2 复用同一份正文规则。以无审计 INSERT 权限的账号提交实际草稿编辑，返回 503，原修订、正文和附件全部保持原值。允许写入后，同一修订的两个不同命令并发返回 200 和 409，仅落一次新修订及一条审计。重放成功请求返回同一内容，创建与重放也只存一条审计。错误基准、分类、正文键、读者及缺作用域均被拒绝。

在实际 MySQL 事务撤回基准时，保存等待约 1.46 秒后返回 404。已存修订保留，V1 草稿和图片等值。写入开关与只读命名空间组合时启动失败。实测为 `.runtime/bizatlas-v2/production-write-r81.log`、`production-write-r81-receipt.json` 和 `production-write-guard.log`。 [契约](CONTRACTS.md#工作草稿保存演练)

用当次 V1 源码在独立验收库恢复完整 R81 备份。原 `AtlasMysqlTest` 在该副本验证草稿创建、审核、发行、授权、历史及项目，执行通过。共享开发 MySQL 在两个补充回归同时启动时触发容器内存限制并自动恢复。停止并行回归后确认共享副本 R81 和日常入口均可回读。记录为 `.runtime/bizatlas-v2/v1-shared-draft-acceptance.log` 与 `v1-after-shared-mysql-oom.log`。
