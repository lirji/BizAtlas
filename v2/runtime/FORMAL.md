# V2 本机正式运行

正式启动器使用已验 Apple Silicon 容器拓扑。项目 `bizatlas-v2-formal` 的日常入口为 `http://127.0.0.1:15173`。同候选隔离预演使用 `bizatlas-v2-cutover-<后缀>` 和独立 Web 端口。两个模式使用各自的 Docker 网络、命名卷、凭据、Realm 数据库与证据目录。两个项目按运行预算分时使用。

复制 [正式环境示例](formal.env.example) 到本机专用目录，补齐绝对资产路径及独立秘密后设置权限 `600`。预演另设 Web、OIDC 及各宿主端口和网段。业务配置、Web、镜像及 SQL 迁移沿同一冻结提交核对。全部 HTTP 端口绑定在回环。MySQL 仅在项目内部可达。独立字段的值保存在私有配置文件中。

以 Python 3.11 或更高版本在受限证据目录执行以下入口，环境变量指向当前受控部署窗口。按[正式切换计划](../../docs/delivery/bizatlas-v2/MIGRATION_PLAN.md)保全并迁移数据。

```sh
formal_runtime() {
  python3.11 v2/runtime/formal-runtime.py --project "$project" \
    --env-file "$formal_env" --evidence-dir "$evidence" "$@"
}
formal_runtime plan
formal_runtime prepare-realm
python3.11 v2/scripts/freeze-linux-candidate.py --formal --assets "$assets" --output "$candidate"
formal_runtime --candidate-dir "$candidate" --rocketmq-dist "$rocketmq_dist" \
  --smartcn-dist "$smartcn_dist" --reuse-dependencies images
formal_runtime up-infra
formal_runtime configure
formal_runtime up-identity
```

私有资产包括目录、图谱、素材清单与对象、XXL-JOB 固定发行 SQL、本次 Realm 和冻结 Web。Realm 放在权限为 `0700` 的操作者私有资产目录。生成器保证 Keycloak 可读取单独挂载的 Realm 文件，冻结器也为 Nginx worker 保证静态挂载内部的读取权限。目录、图谱以及素材挂载允许应用 UID 读取，XXL-JOB SQL 沿宿主私有文件读取。初始化的 Keycloak Realm 没有测试用户，部署后可从该实例账号控制台创建同名登录。私有冻结清单和 Realm 位于当前窗口的受限目录。首次候选构建后让 `ACCEPTANCE_WEB_DIST` 指向对应的 `$candidate/web`。

## 日常 Web 制品回退

正式 R81 前端 `5f78dbc` 的私有发布回执为 `.runtime/bizatlas-v2/ui-web-deploy-5f78dbc/web-release.json`。该回执记录当前和原 Web 绑定目录、静态文件摘要及正式项目。本次仅重建 `web` 容器，发布后正式生成环境档通过 `ACCEPTANCE_WEB_DIST` 持久指向新制品。初次切换使用的 `publish-web` 对应只读窗口。

回退时在同一项目锁内由运行负责人核对当前绑定、容器身份和两份 Web 资产。恢复生成环境档中的原 Web 绑定后，仅以 `up -d --no-deps --pull never --wait web` 重建该服务。核对 `/healthz`、首页及原有静态资源摘要、同源登录、R81 读回和其余容器身份。保留两份资产与回退回执。业务库及写权沿正式配置继续运行。

运行命令使用本次环境回执对应的冻结启动器、配置和迁移文件。首次 R81 切换的后端候选为 `46b80cc`，当前制品以现场回执为准。使用带新增迁移的工作树执行正式重启前，须先按既有规程完成候选和运行证据匹配。新版启动器在停止服务前校验冻结资产与镜像身份。

## 探索批次送审与复核

已启用正式业务写权的窗口可以设置 `ACCEPTANCE_DAILY_BATCH_REVIEW=true`，单独开放预览、冻结送审、清单回读和具名复核。只读窗口继续关闭批次审核。审核候选绑定原始清单 SHA-256，并实时核对送审与复核角色及自然人独立性。准备投影、发行、撤回及技术消费者继续由 `ACCEPTANCE_DAILY_BATCH_RELEASE` 管理。 [批次契约](../../docs/delivery/bizatlas-v2/CONTRACTS.md#探索批次预览与审核)

启用前核对 Authority V007、当前探索头、已冻结的清单和具名人员，并保留原 Authority 制品和配置。启用或关闭审核候选只需重新创建 Authority。复验既有入口、写权、当前探索头及批次开关。关闭该开关后，已冻结的原始清单和审核记录继续保存在权威库。

审核模式默认 `ACCEPTANCE_DAILY_BATCH_REVIEW_MODE=ENTERPRISE`。启用个人建设模式前，由本人确认，先备份并核对 Authority V009、实际授权和冻结审核单。将模式设为 `PERSONAL`，在私有环境档设置 `ACCEPTANCE_DAILY_BATCH_PERSONAL_OWNER_PERSON_KEY`，其值使用已绑定的全域管理员、且为该批原送审人的真实稳定人员标识。写端 Authority 使用同一配置，进入模式切换窗口前停止接收治理写入。只读窗口以企业模式渲染。

管理界面的探索批次入口可按编号回读原清单，个人复核与发布分别由本人显式确认。准备投影和发布仍须有原生发行能力及四组消费者的有效预装回执。正式 R82 继续使用批次 `1`。关闭个人模式时恢复 `ENTERPRISE` 并清除个人标识，已存审核及材料继续留档。未发行的个人批准停止用于准备及发布，已发行批次的撤回及投影恢复沿原权限执行。 [审核与发行契约](../../docs/delivery/bizatlas-v2/CONTRACTS.md#企业与个人批次审核模式)

目录和媒体消费者通过正式容器内的回环中继接入 Broker。定向修复这两项制品时可在私有环境档以 `ACCEPTANCE_BATCH_PROJECTION_IMAGE_TAG` 固定两者的镜像标签，并在冻结清单登记相应 OCI 标识。下一次统一构建和部署时清除这个临时设置，两者即可沿应用通用镜像标签接续既有消费位点。

## 助手本地能力分批启用

| 独立开关 | 启用条件 |
| --- | --- |
| `ACCEPTANCE_DAILY_ASSISTANT_AUTOMATIC_MEMORY` | Assistant V008 已应用，Assistant 与 Gateway 使用支持记忆披露围栏的候选。用户在助手页自行开启本地候选提取及匹配。 |
| `ACCEPTANCE_DAILY_ASSISTANT_REFERENCE_TASKS` | Assistant V009 已应用，Assistant 与 Gateway 使用同一任务候选。试点账号的实际浏览器令牌按既有授权取得 `assistant.tools.read`。 |

两个开关默认关闭，启动器仅在 Assistant 使用业务写账号时推导实际启用值。参考任务的服务、API 路由和浏览器入口共同使用同一实际值。两批均沿当前会话、源权限和数据归属复核。团队记忆分享和外部模型、向量各自沿现有审批。

正式窗口按已批准的能力逐项验收读写、刷新和撤权，并保存现有历史数据的回读。单项异常时关闭对应开关，按当前窗口的冻结配置更新相关服务，保留历史及迁移。若需降级到 V007，先隔离助手历史读写，防止经旧制品披露被撤回的记忆。 [任务与记忆回退](../../docs/delivery/bizatlas-v2/AI_MEMORY.md#隔离开关与回退)

### R83 正式恢复与发布窗口

2026-12-12 在专用 Colima `bizatlas-v2-local` 查到两次独立的 cgroup OOM。Catalog 在 12 月 11 日 17:47 达到 384 MiB 上限附近，MySQL 在 12 月 12 日 18:38 用满 1,280 MiB，内核同时终止 mysqld 与同容器 mysqldump。两者退出码均为 137。故障时数据库连接峰值和各查询分配量缺失，无法把增量全部归于备份。Docker Desktop 是隔离副本所在环境。

按 A、B 授权先锁定项目和 V1 交接，保全停机卷全量归档、冻结配置及镜像身份。原实例各启动一次，MySQL 完成 XA 恢复。原卷 UUID 与交接一致，R83 批次 2 的正文摘要、83/83、2,407 卡、2,790 关系及八份投影回执匹配。7 个权威账号、18 个助手会话和 20 个项目可读。该次读回只验证存量和入口。私有证据在 `.runtime/bizatlas-v2/r83-resume/`。冷副本导出的 Authority SQL 仅用于隔离核验。

正式 MySQL 和 Catalog 分别使用 1,792 和 640 MiB。MySQL 保留启动参数 192 MiB 缓冲池（实际读回 256 MiB）、512 MiB redo、128 MiB TempTable、80 连接。正式 21 项合计 12,384 MiB，另留 1,280 MiB，至少需 Docker 可见 13,664 MiB。预演仍沿原轻量配置。重型构建、隔离恢复、批量验证与日常发布分时执行。备份客户端单独限额，监测服务端内存、连接和临时表，遇到 OOM 停止对应操作。不要在正式 MySQL 容器里并发执行大表导出。

全栈 restart 会在停机前核对资源、冻结配置、写权交接、身份和运行库 UUID。原切换回执绑定首次候选，分批版本沿实际运行指针、对应冻结清单与身份回执分批维护。分组预检包含仍在运行的服务。回退先换回旧 Web，再依次恢复 Gateway、Assistant、Search、Authority 的冻结镜像与开关，复验数据库 UUID、R83、水位、授权及历史。保留恢复后的资源上限和所有业务卷。

### R83 搜索与本机答案候选

正式私有配置的 `ACCEPTANCE_DAILY_FOCUSED_LEXICAL=true` 映射到 Search 的 `BIZATLAS_V2_SEARCH_FOCUSED_LEXICAL_RANKING`，默认关闭。第一批由 `ACCEPTANCE_LEXICAL_IMAGE_TAG` 绑定 Authority 和 Search，第二批由 `ACCEPTANCE_ANSWER_IMAGE_TAG` 绑定 Assistant 和 Gateway，Web 使用同版完整功能构建。未指定分批标签时使用原公共标签。各批先核对镜像内 JAR、身份和全部配置差异，再用冻结启动器按服务执行 `up -d --no-deps --pull never --wait`，复核健康和浏览器读回后记录活动指针。

在正式应用更新获批后，按冻结制品记录先更新 Authority 的规则反例区间，再更新 Assistant 和候选 Search，确认精确阅读、历史引用和写权。最后搭配既有候选 Gateway 与 Web，核对首页搜索、精确版本交接和本机问答。正式当前 R83 全文及投影别名沿现有配置，应用候选不触发 R83 再发行。长问句词法开关默认关闭，外部模型、装载和线上查询分别沿准出及发布授权。本地镜像、变更服务、复验及回退顺序详见私有 `.runtime/bizatlas-v2/r83-quality/authorization/e-candidate-rollout.md`。 [授权入口](../../docs/delivery/bizatlas-v2/MODEL_AUTHORIZATION.md#r83-质量攻坚审阅批次)

## 原身份接续

日常入口的首页、`/login` 和受保护页面使用当前 V2 会话。未登录时浏览器经同源网关打开 `bizatlas-v2-daily` 的 Keycloak 登录页。登录后回到原页面，保留该页面的发行参数和锚点。从 `/login` 进入则回到首页。登录失败时可在 V2 入口重试。主动退出 V2 会话后，页面等待用户再次选择登录。

由受控 Realm 管理员为现有 V1 账号创建同名用户。按身份迁移审批通过私有方式设置初始凭据，登记实际 Keycloak 用户 UUID，并在该用户上仅登记已批准的 Realm 角色。浏览器运行 OAuth2 授权码和 PKCE S256。直接凭据授权及公开注册关闭。用户的原业务账号 ID、人员键、状态、空间授权与现有业务记录继续沿用迁移数据。浏览器登录仍按当前领域授权核对每个操作。目录详情和模块搜索每次都使用调用者的原令牌向知识权威核对精确发行及当前参考空间授权。

原参考库读者使用 `reader`。`author`、`reviewer`、`publisher`、`manager` 需已有适用的编辑、审核、发布或管理员权限。空间管理员只能在现有授权范围内管理成员。组织建档、外发模型和外部向量保留关闭。技术客户端的作用域按消费者分别签发，且只在知识权威库登记独立参考空间读者。初次全文重建使用独立短期维护令牌。

在权限为 `600` 的批准文件中按以下结构记录实际端口、账号与角色。示例不含可用身份。只有预演可包含 `cutover-probe-` 开头的构拟账号。拥有 Keycloak 对应 Realm 管理接口权限的短期 bearer 保存在另一份 `600` 文件中。

```json
{
  "issuer": "http://127.0.0.1:28919/realms/bizatlas-v2-daily",
  "accounts": [
    {"accountId": 123, "login": "示例", "subject": "00000000-0000-0000-0000-000000000000", "roles": ["reader"]}
  ]
}
```

```sh
formal_runtime --identity-bearer-file "$realm_bearer" grant-worker-roles
formal_runtime --identity-bearer-file "$realm_bearer" --approved-accounts "$approvals" bind-identities
formal_runtime seed-projections
```

身份绑定在只有 Keycloak 和基础存储运行的维护窗口执行。它核对已启用用户、精确发行者、主体、角色及原账号完整覆盖，在 Authority、Planning 和 Production 一次提交，拒绝重绑定、停用记录、额外授权或正式样本账号。技术主体的授予留在各技术客户端。源数据停写、最终增量及反向迁移沿正式计划单独取证。

## 停用已绑定账号

通过正式或隔离预演项目的原运行配置，指定要停用的原业务账号 ID、登录名和该 Realm 的真实 UUID。管理员令牌继续放在仅所有者可读的文件中。在已启用写权的目标执行。

```sh
python3.11 v2/runtime/disable-formal-identity.py --project "$project" \
  --env-file "$formal_env" --evidence-dir "$evidence" --identity-bearer-file "$realm_bearer" \
  --account-id "$account_id" --login "$login" --subject "$subject"
```

程序核对当前 Realm 和原身份，并保护参考空间及受影响团队中最后一个可登录的管理员。Authority、Planning 和 Production 在同一事务停用精确绑定并推进有变化业务域的策略修订。已有令牌随后也受当前业务权限约束。业务停用落盘后，程序禁用该主体的 Keycloak 登录，并退出及确认该主体的现有会话。若 Keycloak 步骤失败，`identity-disabled-*.json` 记录已停用的业务状态。用原参数重跑继续确认登录和会话。

## 分步发布

1. `up-controlled` 启动读取与依赖服务。在 Authority、Planning、Production、Assistant 强制使用各业务库独立的 SELECT 账号。检查原角色、精确读取、索引、图谱和媒体验收。该步骤保留 Web 宿主端口给现有入口。
2. 迁移指挥核对最终数据、水位及回退后执行 `publish-web`，发布仍使用只读权限的 V2 入口。此时可回归日常地址、授权码回跳和浏览器登录。隔离预演在自身 Web 端口执行同样的流程。
3. `enable-writes` 核对健康、角色证据及当前写权状态，重新部署带写凭据与常驻治理的服务。失败会停止写入并核对 MySQL 持久写栅栏。按正式计划保全新增及在途结果。
4. `status` 和 `health` 分别取得容器状态和实际冻结配置、镜像、索引凭据及就绪回执。常规 `restart` 维持原有发布及写权状态。`stop` 停进程并保留卷。切换回退使用 `stop-writes`，它停止应用和调度并核对 `super_read_only`。由迁移指挥在应用退出后执行 `unlock-db`，以便在同一隔离目标继续恢复或对账。

正式窗口发布只读入口后，使用该步生成的 `web-published-*.json` 回执和已经停写的 V1 窗口继续。

预检需要与当前停止写入快照同窗的 61 项数据回执。若上次在启写前恢复了 V1，且新的停写快照内容摘要与已追平的截止点一致，运行 `rehearse-linux-data.py verify-final` 生成新的只读对账回执。该命令逐字段复核已迁 V1 行及其外键，保留现有 V2 身份绑定。摘要或业务行有差异时停止交接。

```sh
formal_runtime --web-receipt "$web_receipt" --migration-receipt "$migration_receipt" precheck-writes
python3.11 v2/scripts/v1-cutover-source.py --bundle "$source_window" \
  --web-receipt "$web_receipt" --precheck-receipt "$evidence/write-precheck.json" handoff
formal_runtime enable-writes
```

启用写权前，启动器持有 V1 同一窗口锁，复查最终快照、候选、入口、身份及目标 MySQL 实例。源阶段为 `handoff-ready` 时，先停止 V2 只读入口，仍可用 V1 的 `resume` 恢复日常入口。提交 `handed-off` 后，同一候选可从中断处继续打开 V2 写权。需要回退时，保持 V1 停写并按[写后恢复](../../docs/delivery/bizatlas-v2/WRITE_RECOVERY.md)保全和核对数据。通过 `status` 核查源阶段和目标写权。

Elasticsearch 日常读写凭据有效期 90 天。窗口到期前在当前项目执行 `rotate-search-keys`。启动器签发同样范围的新读写凭据，回读实际身份并重建 Search 及对账服务。新实例健康后撤销旧凭据。失败时保留旧凭据，使用健康检查核对回退结果。运行环境维持词法搜索，不使用外部向量服务。

已登记的 21 容器预算包含限额 896 MiB 的 XXL-JOB Admin。其官方 AMD64 制品在 Apple Silicon 使用模拟运行。实际历史候选触及 704 MiB 限额，当前配置同时限制 JVM 堆、直接内存与代码缓存。健康与持续容量以同候选的运行回执为准。

## 调度升级与回退

2026-12-15 的 P0 版本属于待发布候选。既有正式窗口仍使用原冻结配置，不能在旧窗口套用新启动器。切换资料见 [P0 验收](../../docs/delivery/bizatlas-v2/SCHEDULER_P0.md)。获准的新窗口按以下顺序交付。

1. 核对项目锁、数据库 UUID、权威头、独立回执目录、备份可恢复性、旧任务参数及两服务镜像摘要。确认当前写权与冻结链。若缺少完整写权交接回执，禁止为了调度执行全栈重启。原环境仅升级调度时使用同一受控局部窗口，保留无关容器及业务写权。
2. 先验证 Authority 批次表已迁移、只读账号已创建。使用获准的迁移身份在目标实例单独应用冻结的 [单行视图及授权](acceptance/reconciliation-head.sql)。它以常驻的 authority_read 读取当前参考空间 EXPLORE 元数据，仅授予 reconciliation 对该视图的 SELECT。不要通过临时导入账号建立定义者视图。保存旧视图定义和授权，对预期外同名对象停止操作。普通启动不会安装视图或提权。用执行器身份读回唯一清单，检查事件、摘要、数量、水位和四份回执。对原生发行使用同环境候选 JAR 的 `check-current` 验证真实全文标记与数量，此命令禁用 Flyway，不写任务。历史导入版需另核对同版挂载目录和原生模块索引。
3. 在调度锁内调用冻结启动器的 `set_daily_schedule(mysql, False)` 停用两项作业，等待在途回调和租约结束。保留前后水位。只切换经核准的 Admin 和执行器，使用逐服务 `--no-deps --pull never`，保持原网络、挂载和凭据。Admin 限额 896 MiB，异常退出至多重试三次，HTTP 探针启动宽限 420 秒。显式停止、仅健康检查失败、重启 Docker 守护进程都不能依赖该策略自动拉起。等待登录页 200 后再接入执行器，首次启动自动应用 [V005](../projection-reconciliation/src/main/resources/db/migration/V005__publication_reconciliation.sql)，保留 V001–V004 和原队列。
4. 核实执行器 beat 与读取视图无误，使用新冻结版本的 `set_daily_schedule(mysql, True)` 恢复 `daily-current`、30 秒投递和 45 秒消费。旧参数只作升级兼容。观察两个晚于切换水位的触发码及处理码 200，验证当前清单与周期回执一致，跨下一窗口再查。缺少任一证据不得签收。首次启写仍走原交接流程，受控只读阶段不启用作业。
5. 回退时先停两项作业，保全新增任务、V005 和视图，等待租约，核对旧二进制的 Flyway 前向兼容性。旧版不识别 `daily-current`，按原冻结调度脚本在锁内恢复 `daily-r81` 后才能让旧执行器接手。旧版只能复核历史目录，须单独记录原生对账降级。不要删除迁移记录或用旧快照覆盖业务数据。回退后再次验证新日志水位与实际回执。

[调度排障与监控](../../docs/delivery/bizatlas-v2/SCHEDULER_RUNBOOK.md) · [历史缺口核验](../../docs/delivery/bizatlas-v2/SCHEDULER_GAP.md)
