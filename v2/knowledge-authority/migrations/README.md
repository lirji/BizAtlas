# 知识权威增量迁移

`V001__external_identity.sql` 应用于指定 V2 影子副本。执行前确认已有 `account` 与 `policy_clock`，以及独立的迁移账号。服务凭据只授予 SELECT，应用启动不自动改变影子结构。

待绑定记录来自已核对的受信 OIDC 发行者及稳定主体。以原始 UTF-8 字节保存，不从令牌中的显示名、用户名或邮箱推导平台账号。真值是绑定对应的账号和当前工作空间权限。

录入或停用绑定时使用同一事务。先排他锁定 `policy_clock` 的当前行，再写绑定并推进 `epoch`，查验影响行数后提交。提交后重读实际成员访问回执。历史绑定保留用于追溯。正式迁移计划需单独提供审批与审计入口。

`V002__governance_outbox.sql` 用于独立撤回演练库。迁移后用单独账号授予所需的 SELECT，以及 `policy_clock`、`editor_review` 与 `knowledge_version` 的 UPDATE 和 `governance_record`、`audit_event`、`governance_outbox` 的 INSERT。设置 `BIZATLAS_V2_AUTHORITY_GOVERNANCE_ENABLED=true` 后用带作用域的空间管理员测试撤回。 [契约及状态](../../../docs/delivery/bizatlas-v2/CONTRACTS.md#审核撤回迁移演练)

`V003__governance_relay.sql` 增加出箱领取和重试时钟。给投递账号仅授予 `governance_outbox` 的 SELECT、UPDATE 及 `workspace` 的 SELECT。构建后用 `java -jar v2/knowledge-authority/target/knowledge-authority-2.0.0-SNAPSHOT.jar relay-governance` 单次领取一条，可附加 1 至 25 的条数上限。每条确认后立即输出持久化事件 ID。批次出错退出时，已确认事件可从 `published_at` 回读，后续再按 MySQL 时钟领取。预先创建隔离 RocketMQ 主题 `bizatlas_v2_knowledge_governance`，通过 `BIZATLAS_V2_ROCKETMQ_NAMESERVER` 指定回环地址。 [失效事件契约](../events/knowledge-version-withdrawn-v1.schema.json)

探索发布复用同一出箱。发布演练账号还需在目标副本对 `knowledge_item`、`knowledge_version`、`version_facet`、`search_document`、`release_manifest`、`release_card`、`release_relation` 和 `release_collection` 授予 INSERT，对 `release_head` 授予 UPDATE。发布事件中的 `originSequence` 是新版本首次纳入的探索清单编号。 [发布事件契约](../events/knowledge-version-published-v1.schema.json)

跨服务送审演练还需要治理库 `knowledge_draft` 的 INSERT、UPDATE，`draft_illustration` 和 `editor_review` 的 INSERT，以及现有审核审计权限。这里的草稿及插图行为审核冻结副本，工作稿由独立生产库持有。启用 `BIZATLAS_V2_AUTHORITY_REVIEW_INTAKE_ENABLED`，在 `BIZATLAS_V2_REVIEW_PRODUCTION_ORIGIN` 指定生产服务的回环入口。

`V006__governance_outbox_compensation.sql` 在 `V005` 之后为权威出箱增加自动补投时点、持久人工处置标记和失败编码。全新目标随现有权威迁移依序应用。已载入的目标先保持 Authority 停写，核对原出箱记录与迁移前备份，再执行一次 V006。字段兼容原有记录，并依原事件 ID 和租约继续处理。启动后按[耗尽补投回读](../../../docs/delivery/bizatlas-v2/RECONCILIATION_VERIFICATION.md#治理耗尽补偿)核对。

`V007__exploration_batch_review.sql` 增加冻结批次、送审幂等键和具名复核记录。隔离环境可为 Authority 账户增加该表的 SELECT、INSERT 与 UPDATE 权限，并开启 `BIZATLAS_V2_AUTHORITY_BATCH_REVIEW_ENABLED`。隔离装配演练还使用权威域原有知识、关系、目录、集合与治理等表，沿隔离目标配置授权并显式开启 `BIZATLAS_V2_AUTHORITY_BATCH_REHEARSAL_ENABLED`。两项开关默认为关闭。现行 R81 正式运行继续按原冻结清单管理。 [批次接口](../../../docs/delivery/bizatlas-v2/CONTRACTS.md#探索批次预览与审核)


`V008__exploration_batch_delivery.sql` 为发行清单增加整批撤回披露标记，并增加候选发行号保留、冻结投影输入、组件确认及批次出箱。新 Authority 读取路径使用该标记，因此须先将 V007 和 V008 应用于目标 Authority 库，再启动新版制品。已存在 V007 时只应用待执行的 V008。保留原数据库备份和变更前后 DDL 回执。分域新建库由现有迁移工具按顺序应用全部迁移。 [原生发行契约](../../../docs/delivery/bizatlas-v2/CONTRACTS.md#探索批次预览与审核)
