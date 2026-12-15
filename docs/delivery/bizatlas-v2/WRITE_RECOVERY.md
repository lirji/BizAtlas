# 正式写入后的数据保全与恢复

针对调度中断，区分未生成窗口与已入账任务。先按[调度排障手册](SCHEDULER_RUNBOOK.md)核对来源和实际投影，补偿复核不得替代历史结果或直接改写投影。 [调度验收](SCHEDULER_P0.md)

正式写入启用前保留完整的 V1 数据库、原制品与恢复能力。正式写入启用后，V2 即为唯一正式数据权威。故障时优先向前修复。严重故障须暂停写入，保全 V2 原生数据，并按精确候选验证恢复。V1 兼容转换保留为历史演练和取证能力。V2 启写后，用旧 V1 备份接替写入会遗失新数据，现行恢复流程不允许这一做法。

在入口关闭、全部写应用和任务停机后，先设置并核对 MySQL `super_read_only`。数据程序核对 Compose 项目、容器标签、专有卷与网络和未发布的 MySQL 端口。八库导出前后必须读到同一 MySQL 实例、二进制日志位点、策略修订及 Outbox 数量。待确认出箱、任务租约、Keycloak、生产、规划及原格式助手回合随各自全库保留。外部对象按冻结候选的精确参考素材清单逐件核对。工作稿和治理发行中的数据库图片随库保留。

正式源为 `bizatlas-v2-formal`。反向和恢复使用全新 `bizatlas-v2-cutover-*`，及不同实例、网络和卷。首次正式正向迁移及截止追平可使用现有 `init-r81` 和 `catch-up`，须附 V1 已停写快照、捕获文件和各自 SHA-256。正式源只接受有该回执的正向动作和停写备份。

## 保全与验证

1. 使用 [分域数据工具](../../../v2/scripts/rehearse-linux-data.py) 的 `backup --bundle <目录>` 导出八库。全局传入 `--project` 与 `--output`。报告包含 `manifestSha256`、MySQL 实例与停写水位。
2. 在停写前导出冻结候选登记的对象及 `manifest.json`。候选封存的对象清单摘要须与原件一致。可附同一停写快照的治理水位回执。该回执用于记录可重放的已确认事件，未确认出箱随 Authority 快照保全。
3. 使用 [写后恢复工具](../../../v2/scripts/recover-formal-data.py) 的 `seal` 生成新的独立包。全局传入 `--bundle <新目录> --output <新回执>`。传入 `--database <八库目录>`、`--database-receipt <停写备份回执>`、`--candidate <冻结候选清单>`、`--candidate-sha256 <摘要>`、`--cutoff <最终 V1 单库备份>`、`--cutoff-sha256 <摘要>` 和 `--media <含清单与 objects 子目录的备份>`。存在同源治理水位时可附 `--governance <回执>`。
4. 对保存的副本使用 `verify --bundle-sha256 <seal.json 摘要>` 复核八库分片、V1 截止快照、候选、媒体精确引用及治理水位。归档内容含有私有业务和凭据数据，目录限本机授权用户读取。

## 隔离恢复路径

使用 `restore-v2` 在新的隔离项目恢复八个原生库、逐表比较内容与结构，并复验同一浏览器提交的已确认治理事件。媒体对象以封存清单的摘要和原字节保留，投影及缓存按精确快照和事件恢复。

```bash
python3 v2/scripts/recover-formal-data.py --bundle "$bundle" --output "$evidence" \
  restore-v2 --project "$recovery_project" --bundle-sha256 "$bundle_sha256"
```

### 历史 V1 兼容演练

1. 用分域工具的 `restore --bundle <封存包/database> --manifest-sha256 <八库 manifest 摘要>` 将八库恢复到不同的空隔离项目。封存包的 `database-source.json` 记录该摘要。逐表复核行内容、表结构及权限数据库。外部媒体以原清单导入独立对象桶。搜索、图谱、Redis 及消费者按其既有恢复步骤从权威知识、元数据和事件恢复。 [整套恢复验证](TECH_ACCEPTANCE.md#本地目标验收与签收)
2. 同一个已恢复项目在应用停机期间运行 `prepare-v1 --project <恢复项目> --bundle-sha256 <seal.json 摘要> --v1-archive <新目标.sql.gz>`。该命令复核封存摘要和全部八库，加载原 V1 截止表结构，在新的 V1 恢复 Schema 构造 35 表。接口不操作正式库或入口。
3. 回读报告中的表数、历史图片引用及异构数据计数。Authority 保留精确发行、知识、撤回及权限状态。Planning 保留项目和不可变修订。Production 与 Authority 合并当前稿及审核保留的原附件。Production 新审计在 V1 候选中使用新编号，原编号仍保留在原库备份。新版助手会话和已提交问题进入 V1 候选，V2 原回答和执行记录留在独立包及可恢复的助手原库。

V1 恢复候选没有 V2 专有登录、细粒度权限、助手答案格式或草稿图替换语义。遇到这些写入，报告列出实际受影响数量。此时先恢复同一 V2 数据模型和冻结制品，核对新写入、角色及撤回后再决定写入权交接。V1 候选保留在隔离区供业务回读。没有获得精确业务、权限和新写入读回证据时保持写入栅栏。 [正式窗口](MIGRATION_PLAN.md#正式窗口)

## 同一次浏览器写入的恢复验收

在本机隔离候选用不同的作者、审核人与发布人实际完成保存、送审、发行与撤回。两份浏览器回执保留 `project`、`reviewId`、`sequence`、`eventId`、成功阶段与候选清单 SHA-256。发布一并记录 `draftId`。运行制品按真实 Compose 健康回执核对 OCI ID。进入停写前检查这两个事件已获 Broker 确认，搜索和图谱均到达本次事件水位。

在前述 `seal` 命令增加 `--browser-publish <发布回执> --browser-withdraw <撤回回执>`。停写源的只读查询验证相同草稿、审核、精确发行成员和撤回状态，并核对两个确认后事件 UUID。取证前后的 MySQL 实例、日志位点与停写状态必须和八库备份一致。包内绑定两份回执及查询摘要。随后在准备好的空隔离 MySQL 执行一次恢复及候选验证。该命令不负责启停服务。

```bash
python3 v2/scripts/recover-formal-data.py --bundle "$bundle" --output "$evidence" \
  prepare-v1 --restore --project "$recovery_project" --bundle-sha256 "$bundle_sha256" --v1-archive "$v1_archive"
```

查看 `databaseRpoRows`、`verifiedTables`、`browserRecovery` 与 `formalWriteHandoff`。通过的浏览器样本须恢复两条原生 V2 Outbox，V1 兼容候选保全同一精确版本的撤回状态，其回执保持不可交接 V1 写权。正式启用仍取决于受控窗内实际目标的权限与撤回、Search 和 Graph 位点、缓存权限及媒体回读证据。恢复路径若保留 V2 原生语义，应重新启用绑定原数据库模型的 V2 冻结制品。


## 原生知识批次恢复

批次使用 Authority 原生库内的冻结审核、精确清单、撤回标记、候选编号保留、投影输入、出箱及分阶段确认。保全上述数据及媒体原件，按相同发行编号和策略水位核对当前头与历史。已经使用整批撤回标记后，恢复制品须支持该披露规则。

保留批次审核模式、实际具名账号及本人确认的 AI 辅助材料。启用个人审核的恢复制品须识别 Authority V009 的审核字段。配置切回企业模式时，冻结审核及已发行历史仍可读，未完成发行的个人批准停止用于准备及发布。按已发布批次的原撤回或原事件重排命令恢复当前头及投影，不删除审核材料。

待确认出箱从原 UUID 和租约继续，重复消费回读同一事件。发送自动补偿耗尽时由发布职责通过同批 `delivery/{eventId}/retry` 具名重排。已确认事件的确认仅适用于其实际 Broker 和投影存储现场。切到全新 Broker 与空投影时，须按当前可见的精确发行重建投影并重新核对共同水位；现有重排命令仅接受尚未获 Broker 确认的事件。 [出箱与回执契约](CONTRACTS.md#rocketmq-事件契约)
