# V2.0 首条服务契约

`GET /api/v2/catalog/releases/{sequence}/modules/{moduleKey}` 读取参考工作空间指定发行中的模块目录。用于选型前核对模块标题、专题、定义和源目录摘要。示例模块为 R81 的 `module.manufacturing.plm-change`。

调用者需有受信任 OIDC 发行者签发的 JWT，受众为 `bizatlas-v2`，权限为 `catalog.read`。网关和目录端独立校验。用户标识、租户或作用域请求头没有授权效力。该路径只承接参考目录元数据，访问权由发行者授予指定工作空间的读取 scope。知识正文、私有草稿、动态用途及正式发行另走权威业务检查。

200 回应含 `sequence`、`sourceSha256`、`topic`、`moduleKey`、`title` 和 `summary`。`sourceSha256` 是该发行源目录 JSON 文件的字节摘要。它可核对到 V1 工件，和全发行综合摘要具有不同覆盖范围。401 表示令牌缺失、无效或受众错误，403 表示缺 scope，404 表示未登记的精确发行或模块。429 表示该主体已达到目录预算。默认实例独立限流，使用 Redis 时同命名空间各实例共用预算。依赖失联或熔断时网关返回 503 与 `CATALOG_UNAVAILABLE`。每个请求最多发起一次下游读取。

受控的快照导入由运维设置外部文件。相同发行和内容摘要的重启复用原数据。已登记版本摘要冲突、目录缺字段、同一模块重复或数据不全时终止导入。V2 库只保留目录投影表，数据图、索引和授权动态变更在后续阶段按依赖上线。 [迁移 DAG](MIGRATION_PLAN.md)

## 多服务 OpenAPI

完整服务基线从启用条件接口的八个运行制品采集。网关参考转发同时核对下游契约、HTTP 方法与最低权限。基线保留操作归属、参数、请求体、响应和组件。CI 检测已有操作移除和结构变化。 [本轮验收](TECH_ACCEPTANCE.md#工程验收集中收尾)

启用 `BIZATLAS_V2_OPENAPI_ENABLED=true` 后，Catalog、Search、Graph、Resource、Knowledge Authority、Assistant、Planning、Production 在各自的 `/internal/v2/openapi` 提供 Springdoc 生成的 OpenAPI 3.1 JSON。需要有效的 V2 JWT、受众 `bizatlas-v2` 和 `openapi.read` scope。各业务操作继续按自己的 scope 验权。采集关闭时持相应 scope 请求返回 404。

`v2/scripts/aggregate-openapi.py` 只从明确的回环端口读取服务描述，将组件及操作标识按服务命名，生成标准 OpenAPI JSON。HTTP 操作保留服务归属、当前端口和 Bearer 认证信息。缺失基线操作、已有请求、响应或组件结构变化会使检查失败。

```sh
python3 v2/scripts/aggregate-openapi.py \
  --service catalog-service=http://127.0.0.1:18812 \
  --service search-service=http://127.0.0.1:18813 \
  --baseline v2/contracts/openapi-reference-read.json
```

在采集进程环境中注入 `BIZATLAS_V2_OPENAPI_TOKEN`。当前自动比较冻结到目录与搜索的参考读取面。扩展到其他服务时继续使用各自实际启动配置。 [实测范围](TECH_ACCEPTANCE.md#多服务-openapi-实测) · [Springdoc 配置](https://springdoc.org/properties.html)

## 浏览器目录预览

启用 `browser-preview` 的独立参考网关可通过 `/oauth2/authorization/bizatlas-v2-web` 发起登录，回调为 `/login/oauth2/code/bizatlas-v2-web`。登录成功后进入 `/dev/v2-reference`。浏览器应用通过当前同源会话请求 `GET /api/v2/web/session`。已登录返回 `headerName` 和 `csrfToken`，用于 `POST /api/v2/web/logout`。会话缺失或访问令牌过期返回 401。注销清除本端会话并返回 204。

`GET /api/v2/web/catalog/releases/{sequence}/modules/{module}` 使用同一浏览器会话，经网关原目录路由读取上一节的六个字段。网关核对服务器持有的 access token 和目录 scope，原发行语义及 400、401、403、404、429、503 沿用。成功结果禁止缓存。浏览器接口不接受用户提交的令牌，业务 API 继续使用标准 Bearer。 [页面及身份架构](FRONTEND_ARCHITECTURE.md)

## 参考目录搜索

`GET /api/v2/search/reference/releases/{sequence}/modules?q={text}&topic={topic}&limit={limit}` 属于独立搜索进程。接受同一 `catalog.read` 用途，查询长度为 1 至 128，默认返回至多 10 个模块，上限 25。专题过滤使用稳定码。

返回 `sequence`、`sourceSha256` 和按相关性组织的 `moduleKeys`。调用方可据此访问精确目录，确认同一来源摘要。未装载发行返回 404，无授权返回 401 或 403，无候选返回空数组，后端不可用返回 503。Lucene、Elasticsearch 与 MySQL 对照查询同一冻结目录。同分按稳定键排序。知识卡正文、动态可见性、事件触发索引同步及 Gateway 路由随下一批投影实施。 [检索证据](SEARCH_VERIFICATION.md)

## 权威精确成员检查

`GET /api/v2/knowledge/reference/releases/{sequence}/membership/{id}/{version}` 在 V2 影子权威库判断参考空间探索发行的一个精确成员。令牌受众为 `bizatlas-v2`，权限为 `knowledge.membership.read`。知识权威在同一策略快照确认令牌发行者、原始主体、启用绑定、账号活跃状态和工作区权限。查询同时匹配发行频道、编号、知识稳定标识、修订和撤回状态。

200 只返回核对通过的 `sequence`、`knowledgeId`、`version`。无效令牌返回 401，缺作用域、主体未绑定或无工作区访问权返回 403，成员缺失或已撤回返回 404。无效的精确标识返回 400，权威库不可用或策略修订持续变化返回 503。回执随本次查验有效，正文、媒体、关系及正式用途还需要相应的业务授权。

`GET /api/v2/knowledge/reference/releases/head` 可经参考网关读当前探索发行。要求 `knowledge.membership.read` 和参考空间成员授权。返回 `workspace`、`channel`、已提交的 `sequence` 及 `policyEpoch`，响应禁止缓存。客户端可据此选择后续查询的精确发行；各投影视图仍有独立的安装和对账。 [真实发布指针](SHADOW_VERIFICATION.md#当前探索发行)

`POST /api/v2/knowledge/reference/releases/{sequence}/paths/verify` 使用相同作用域，接受由 `id@version` 组成的 `nodes` 和 `relations`，支持一至三条有向关系。事务同时核对节点成员、关系成员、端点、撤回和有效时间，并确认同一策略修订。通过时返回 `sequence` 和 `hops`。任一项缺失返回 404。图谱消费路径在权威通过后才输出。业务条件解释和正式用途仍按各自权威读取。

`GET /api/v2/knowledge/reference/releases/{sequence}/search-documents/{id}/{version}` 给已绑定且拥有 `knowledge.projection.read` 的投影主体使用。`reference`、`policyEpoch` 和 `document` 由同一个策略快照出具。`document` 包含权威索引 `inputSha256`、标题和至多 65536 字符的索引文本，超过时标记 `truncated`。响应禁止缓存。普通成员 scope 不足以读取。精确版本不存在或已撤回返回 404。 [投影取证实测](SEARCH_VERIFICATION.md#精确卡片取证)

`GET /api/v2/knowledge/reference/releases/{sequence}/search-documents` 要求独立的 `knowledge.projection.rebuild` 作用域及当前空间成员授权。回执包括 `sequence`、`policyEpoch` 和最多 20 条 `documents`，按知识稳定标识排序，过滤已撤回版本。下一页使用最后一个 `knowledgeId` 作为 `after` 并带首段的 `policyEpoch`。修订变化返回 409，成员缺少派生正文返回 503，成功响应禁止缓存。 [全文基线](SEARCH_VERIFICATION.md#参考知识全文基线)

`GET /api/v2/knowledge/reference/releases/{sequence}/withdrawals/{id}/{version}` 使用同一投影 scope。只有精确版本曾纳入该清单且已撤回时返回 `reference` 和 `policyEpoch`。无权返回 403，成员仍有效或未登记返回 404。 [搜索撤回实测](SEARCH_VERIFICATION.md#已发布版本的索引撤回)

`POST /api/v2/knowledge/reference/releases/{sequence}/memberships/verify` 要求 `knowledge.membership.read`，请求体 `references` 最多 25 个 `id@version`。在一次权威策略快照中按调用者及请求发行过滤。返回 `sequence`、`policyEpoch` 和有权读取的 `members`。即使候选为空也核对发行和授权。旧版或撤回候选不出现在结果中。无权返回 403，发行不存在返回 404，权威失败返回 503。

## 已发布知识检索

默认保持全文候选及现有分面协议。隔离启用 `BIZATLAS_V2_SEARCH_STRUCTURED_CANDIDATES_ENABLED` 后，Search 可在内部 `/search-facets` 请求附加 `phrase`。Authority 在同一发行的授权事务中解析明确系统或知识包意图，可在返回的完整 `order` 前附加最多四项 `promoted`。候选经过同一精确成员、撤回、专题及筛选检查。旧 Authority 可按旧形态返回，网页响应保持原形态。

`GET /api/v2/search/reference/releases/{sequence}/knowledge?q={keyword}&limit={limit}` 通过搜索服务及参考网关提供精确知识版本引用。要求 `knowledge.search.read`、`knowledge.membership.read` 及当前空间成员权限。搜索从历史索引召回最多 75 个候选，在线发行的继承和增量查询一次召回最多 150 个候选，避免旧版本遮蔽当前可读结果。两条路径都用同一调用者令牌按每批至多 25 项核验，凑足 `limit` 后结束。最多三批或六批，共用五秒核验预算和同一权威策略修订。核验中发生策略变更或依赖失联时返回 503。200 返回 `sequence` 和最多 25 个 `references`。响应禁止缓存。参数错误返回 400，无权返回 401 或 403，未知发行返回 404，全文网关配额耗尽返回 429。已安装的历史发行查询自己登记的别名，并按精确发行号过滤。在线发行同时搜索指定继承基线和增量索引，再从权威核对所请求发行的精确成员。 [实际检索证据](SEARCH_VERIFICATION.md#候选补召回与授权)

浏览器分面使用内部 `POST /api/v2/knowledge/reference/releases/{sequence}/search-facets`。Search 传入可选 `offset`，Authority 在同一策略快照返回全量有序的精确 `order`、分面及当前页最多 20 个 `items` 摘要。Search 用当前授权、查询和完整成员顺序复验签名游标，并核对待返回摘要对应的精确成员。未传 `offset` 保留原内部回执。浏览器入口和响应格式沿用现有契约。 [对照验收](SEARCH_VERIFICATION.md#分面回执瘦身与词项覆盖试验)

## 在线图谱

`GET /api/v2/graph/reference/releases/{sequence}/path?root={id@version}&target={id@version}` 只接受已登记的精确来源与 JWT 读取范围 `knowledge.membership.read`。权威先查当前调用者的根节点访问，再核对 Neo4j 选出的整条路径。返回 `sequence`、`graphSha256` 及至多一条带节点与关系数据的 `paths`。关系及条件来自预先核准的快照。根节点或发行不匹配返回 404，用户无权返回 403，依赖失联返回 503，候选路径缺失或被撤回时返回空路径。 [图谱验证](GRAPH_VERIFICATION.md#在线读取)

开启 `BIZATLAS_V2_GRAPH_GOVERNED_ENABLED` 后，治理投影可读取已安装发行中任一可见根的候选。Neo4j 存储精确三元引用。`GET /api/v2/knowledge/reference/releases/{sequence}/graph-edges` 使用 `knowledge.graph.rebuild` 及当前空间授权，按精确关系分页，每页最多 100 条。`after` 和 `policyEpoch` 固定分页游标，修订变化返回 409。`POST /api/v2/knowledge/reference/releases/{sequence}/paths/describe` 使用原成员作用域和与 `paths/verify` 相同的请求格式。在一个策略快照回读当次授权的全部关系名称、理由及条件。两条权威契约的成功响应禁止缓存。 [发行拓扑](GRAPH_VERIFICATION.md#发行拓扑)

## 权威公式取证

`GET /api/v2/knowledge/reference/releases/{sequence}/calculations/{id}/{version}` 要求 `knowledge.membership.read`。负责在同一策略快照中返回精确 `reference` 和发行登记的 `definition`。缺少精确成员、规格或已撤回返回 404，失权返回 403。计算调用以结构化数值、已登记的比较约束和精度执行。数值结果携带公式名、算式、单位及 `conditionsToConfirm`。未满足的数值条件返回可识别状态。 [计算实测](ASSISTANT_VERIFICATION.md#确定性计算)

## 审核撤回迁移演练

`POST /api/v2/knowledge/reference/governance/reviews/{reviewId}/withdraw` 要求作用域 `knowledge.review.withdraw` 与当前参考空间管理员权限。请求头 `Idempotency-Key` 为 UUID，正文包含有效的 `reason`。已关联精确探索发行的审核单可以撤回。已纳入正式发行的同一知识版本同步失效，两个频道保留历史成员记录。入口通过配置显式开启，仅接受回环的 `bizatlas_v2_governance_sandbox_*` 专用库。

200 回执含 `eventId`、`reviewId`、`knowledgeId`、`version`、`sequence` 和 `policyEpoch`。同一操作者重复提交相同命令返回原回执。同键异参或非法状态返回 409，参数错误返回 400，无权限返回 403，审核单缺失返回 404，事务依赖不可用返回 503。撤回与修订推进、治理决定、审计和 `KnowledgeVersionWithdrawn.v1` 出箱在同一事务落库。提交后权威读取立即依据撤回状态判断是否披露。

## 审核决定迁移演练

`POST /api/v2/knowledge/reference/governance/drafts/{draftId}/reviews` 要求 `knowledge.review.submit`、`production.draft.read` 与当前参考空间管理员授权。启用治理和送审开关后，调用者凭 `Idempotency-Key`、`revision` 及预览的 `images` 提交。权威服务使用同一令牌向独立生产服务回读正文、精确基准和至多八张原 PNG。

200 返回 `reviewId`、`draftId`、`revision` 和 `snapshotSha256`。同键同输入重放原回执。工作修订、插图集合或活动审核冲突返回 409。无权返回 401 或 403，草稿或基准丢失返回 404，正文未满足送审要求返回 422，依赖失效返回 503。冻结正文、素材和命令审计在治理库同事务写入。 [跨服务实测](SHADOW_VERIFICATION.md#跨服务送审)

`GET /api/v2/knowledge/reference/governance/reviews`、`/{reviewId}` 及 `/{reviewId}/images/{asset}` 需要 `knowledge.review.read`、当前参考空间管理员授权和治理演练开关。待办列出最近 100 条已送审或已批准记录，详情回读冻结正文、原素材元数据、起草基准及已发行的精确版本。`mayApprove` 同时检查决定作用域、审核状态、素材完整性与人员独立性。原图只在所选审核单登记的素材范围披露。成功响应使用 `Cache-Control: no-store`，未知审核单或串用素材返回 404，授权失效返回 403，依赖不可用返回 503。 [审核浏览实测](SHADOW_VERIFICATION.md#审核浏览)

`POST /api/v2/knowledge/reference/governance/reviews/{reviewId}/decision` 使用同一演练开关，要求 `knowledge.review.decide` 及当前参考空间管理员授权。`Idempotency-Key` 为 UUID，正文包含 `action` 和 `reason`。已送审可 `APPROVE` 或 `REJECT`，已批准可用新命令 `REJECT`。批准要求送审素材仍完整，含外部授权素材时审核人与作者必须是不同人员。

200 返回 `reviewId`、`status` 和 `reason`。同一操作者用同一命令键及同一内容返回首次成功回执。非法状态或同键异参返回 409。参数错误返回 400，缺权返回 403，审核单缺失返回 404，素材审核约束不满足返回 422，事务失败返回 503。批准或退回及其审计一并入库，探索发行另由发布命令执行。 [实际审核验证](SHADOW_VERIFICATION.md#批准与退回演练)

## 探索发布迁移演练

`POST /api/v2/knowledge/reference/governance/reviews/{reviewId}/release` 要求 `knowledge.review.release`、参考空间管理员授权和已批准的送审快照。请求头 `Idempotency-Key` 为 UUID，正文为 `reason`。发布前复查素材、当前分类和精确起草基准。在线修订沿用原知识标识，基准过期时返回 409。

200 回执包括 `eventId`、`reviewId`、`knowledgeId`、`version`、`sequence` 和 `policyEpoch`。同一操作者以同一参数和命令键重试可回读原回执。错误状态或同键异参为 409，无权限为 403，缺审核单为 404，不完整内容为 422，事务失败为 503。版本、搜索文档、探索清单、指针、审计和 `KnowledgeVersionPublished.v1` 共同提交。 [实际发布验证](SHADOW_VERIFICATION.md#探索发布演练)

### 正式复核与发行演练

`GET /api/v2/knowledge/reference/governance/reviews/{reviewId}/formal-review` 需要 `knowledge.review.read` 和参考空间管理员授权，返回正式序号 `sequence`、当前证据资格、独立复核状态、可操作标记及获许可的证据定位。正式候选必须是当前探索头中的精确编辑版本。每条结构化关键陈述须已登记 E2，拥有可读支持证据，且无待处理反证或受限来源。资格查询和正式发布均按当前来源许可判定。

`POST .../{reviewId}/formal-review` 使用 `knowledge.review.decide`。审核者须与原作者的人员标识不同。命令记录审核人员、理由及精确证据指纹。`POST .../{reviewId}/formal-release` 使用 `knowledge.review.release`，复核当前审核者资格和相同证据。两端还需要参考空间管理员授权、UUID `Idempotency-Key` 及正文 `reason`。同键同载荷重放原 `reviewId` 和 `sequence`（复核为 `null`），同键异参及冲突状态返回 409，缺资格证据返回 422，越权返回 403，事务失败返回 503。

首个正式头由单项卡片的发布事务建立。事务推进版本状态、正式清单及披露策略，追加治理记录和审计。同一知识在探索清单的精确成员保持原样，继续使用原探索投影。撤回通过已有出箱传播。正式正文、媒体及设计参考按当前许可复核。浏览器通过已有同源 `/api/v2/web/governance` 路径和 CSRF 保护执行。 [治理运行](LOCAL_RUNTIME.md#浏览器知识管理)

联合候选通过 `formal-review?relation=<标识@版本>&bundle=<标识@版本>` 核对，可重复传入两类参数。一次可以联合发行一张候选卡、至多八条联系既有正式卡的新 E2 精确关系及至多八个当前探索发行内的 `SET` 集合。每条新增关系须属于本次选集。嵌套组可编排已有正式关系，沿用冻结断言、治理记录和两个精确端点的有效性核验。

`POST .../{reviewId}/formal-composition` 需要 `knowledge.review.submit` 和当前全域内容治理资格。正文包含 `reason`、`relation`、`bundle`，可选 `additionalRelations`、`additionalBundles`，并携 UUID 命令键。复核与发行须携同一完整组合。审核人与卡片作者及组合提交者须分别不同。来源许可、证据定位或编排变化使原审批失效。卡片、全部关系及集合、治理记录、审计和正式头同事务提交。原单卡及单关系单集合请求继续按原契约处理。

### 团队探索审核与发行

`/manage?workspace=<团队键>` 和同源治理请求携带团队键。Authority 的草稿送审、队列、详情、图片、决定、探索发行及撤回接受同名查询参数，省略时使用参考空间。送审查 Production 当前作者和冻结修订，并核对团队内容负责人当前领域职责。独立审核员与发布者按冻结领域获权。团队发行正文增加 `module`，在同一事务新建知识版本、更新同团队冻结模块清单、推进探索头、审计与披露修订。团队回执在 Authority 审计回放。参考空间的发布和撤回继续通过原 RocketMQ 主题向投影传播。

任务验收核对同一团队、专题、领域、模块和精确发行。已关联草稿的团队任务要求选定版本由该冻结草稿修订发行。Production 保存验收回执，读取时复核撤回与失权。编辑职责授予工作稿权限，团队任务由管理员和当前内容负责人访问。

### 探索批次预览与审核

批次使用参考空间及探索用途，令牌 scope 之外还核对当前空间职责与实际人员标识。Authority 以 `BIZATLAS_V2_AUTHORITY_BATCH_REVIEW_ENABLED` 开启预览和审核，以 `BIZATLAS_V2_AUTHORITY_BATCH_PUBLISH_ENABLED` 开启原生发行。专用隔离库才允许使用 `BIZATLAS_V2_AUTHORITY_BATCH_REHEARSAL_ENABLED`。日常环境通过现有写档及 `ACCEPTANCE_DAILY_BATCH_RELEASE` 启用相应入口和四类消费者。

从版本化内容输入执行 `python scripts/prepare_native_knowledge_batch.py 82 --output <私有目录>/r82.json`。工具返回原始字节 SHA-256 和精确差量，使用与知识校验一致的 Python 依赖。提交及核验均使用该文件原始 UTF-8 字节。每份候选上限为 8 MiB。

| 相对路径 | scope | 输入和回执 |
| --- | --- | --- |
| `POST /preview` | `knowledge.review.submit` | 清单原始字节。返回候选、基线、当前发行、摘要、各类差量计数及结构问题路径。 |
| `POST /` | `knowledge.review.submit` | 原始清单、`Idempotency-Key` UUID 和 `Batch-Sha256`。成功返回 `SUBMITTED` 审核回执。 |
| `GET /{batchId}`、`GET /{batchId}/manifest` | `knowledge.review.read` | 当前审核回执，或冻结的原始清单字节。 |
| `POST /{batchId}/decision` | `knowledge.review.decide` | UUID 幂等键，正文为 `sha256`、`action` 和 `reason`。企业决定支持 `APPROVED`、`REJECTED`，要求独立自然人。个人确认另需以下字段。 |
| `POST /{batchId}/rehearsal` | `knowledge.review.release` | `Batch-Sha256` 指定已批准、基准仍有效的清单。报告装配数量、基准策略修订和权威投影输入摘要。参数 `includeInputs=true` 提供隔离全文及图谱预装输入。只允许专用的 `bizatlas_v2_governance_sandbox_batch_rehearsal_*` 数据库，事务结束时回滚。 |
| `POST /{batchId}/prepare` | `knowledge.review.release` | UUID 幂等键及正文 `sha256`、`reason`。持权威策略锁装配候选，回滚装配数据，同事务登记供技术组件预装的冻结输入及事件。当前探索头和历史清单仍按原有权限可读。 |
| `POST /{batchId}/publish` | `knowledge.review.release` | 同样的正文和幂等键。要求适用审核资格、当前基准、预装策略修订及四类真实预装确认均有效。个人批准须本人另行确认。复算输入后一次提交完整清单、历史成员、当前指针、审计与批次出箱。 |
| `POST /{batchId}/withdraw` | `knowledge.review.withdraw` | 仅允许撤回仍是当前头的本批发行。原子封存其披露、恢复仍有效的原基线，并写同批撤回审计与出箱。 |
| `GET /{batchId}/delivery` | `knowledge.review.read` | 按准备、发行、撤回分别读取 `eventId`、策略修订、Broker 确认、尝试次数和确认的组件。 |
| `POST /{batchId}/delivery/{eventId}/retry` | `knowledge.review.release` | UUID 幂等键及正文 `sha256`、`reason`。重排已耗尽有限自动补偿且仍未获 Broker 确认的原事件，保留 UUID 和审计。 |

Authority 路径前缀为 `/api/v2/knowledge/reference/governance/exploration-batches`。同源前缀为 `/api/v2/web/governance/exploration-batches`，使用已有浏览器登录和 CSRF，代理保留原始 JSON 字节及摘要。审核输入绑定候选 SHA。重复幂等键返回同一结果，摘要、决定、基线、水位或幂等冲突返回 409，越权返回 403，缺失返回 404，超过传输预算返回 413。批准记录适用于探索用途。 [R82 签收材料](KNOWLEDGE_R82.md#具名探索复核)

#### 企业与个人批次审核模式

Authority 通过 `BIZATLAS_V2_AUTHORITY_BATCH_REVIEW_MODE` 选择部署模式。缺省 `ENTERPRISE`，既有请求继续按独立自然人决定处理。企业发布继续复核冻结复核人的当前授权、自然人独立性和原有各项发行门禁。个人模式通过部署指定一位真实自然人，Authority 复核已绑定的身份、当前全域管理员资格和业务 scope，并与冻结送审者的人员标识比对。

请求选择 `reviewMode: "PERSONAL"` 时，加入 `confirmPersonalReview: true` 与 `qualityCheck`。质量检查材料字段为 `manifestSha256`、`report` 及 `blockingIssues: 0`。由本人把 AI 辅助报告作为材料提交，并确认已核对同一冻结清单且没有阻塞问题。服务端再次校验冻结内容和摘要。记录保留实际操作账号、审核模式及个人确认的报告。材料由本人提供和签收，属于 AI 辅助意见。项目的独立自然人审核及领域签收使用各自回执。

使用个人决定完成发布时，`POST /{batchId}/publish` 另需 `confirmPersonalPublication: true`，由同一获准人员使用当前发布权限执行。准备和发布复核此批次的实际审核模式，企业部署拒绝使用个人决定启动或重放相应命令。状态读回区分当前部署模式、历史审核模式和当前个人操作权限。已发布内容按原规则披露，撤回、出箱与投影恢复沿原命令。待复核的既有批次可直接使用原批次号和摘要。


## RocketMQ 事件契约

治理出箱发送前、搜索和图谱消费解码前均验证随制品打包的 Draft 2020-12 Schema。治理消息正文的 `type` 和 Broker 标签必须一致，`eventId` 与 Broker 键必须一致。发布保持在线发行编号范围，撤回兼容历史发行。超过消息预算、重复字段、尾随 JSON、超范围数值及未知字段均拒绝。 [发布 Schema](../../../v2/knowledge-authority/events/knowledge-version-published-v1.schema.json) · [撤回 Schema](../../../v2/knowledge-authority/events/knowledge-version-withdrawn-v1.schema.json)

目录对账发送与接收复用同一校验器，保留既有标签和四字段正文。消费者继续将格式错误与权威请求不匹配分别写入死信。治理消费者遇错误时保留未确认位点，治理死信恢复另行验收。Neo4j 同一事务保存首次发布回执和对应图谱代。图谱撤回用 `BIZATLAS_V2_GRAPH_REBUILD_BEARER` 与 `knowledge.projection.read` 复核精确撤回，再在同一事务保存失效标记与完成的 Inbox。同一业务键异参拒绝。重复发布可据当前权威推进拓扑，并保留原回执。 [对账 Schema](../../../v2/projection-reconciliation/events/reference-reconciliation-requested-v1.schema.json) · [验收](RECONCILIATION_VERIFICATION.md#事件-schema-运行校验) · [图谱回执](GRAPH_VERIFICATION.md#图谱发布消费回执)

原生批次由同一治理主题分发 `ExplorationBatchPrepared.v1`、`ExplorationBatchPublished.v1` 和 `ExplorationBatchWithdrawn.v1`。消息只包含事件 UUID、批次、空间、基准、发行、候选 SHA-256 和策略修订。目录、搜索、图谱和媒体使用各自独立消费组与服务身份。内部事件输入与回执位于 Authority 的 `/internal/v2/knowledge/exploration-batches/events/{eventId}/inputs/{component}` 和其 `/receipt` 子路径。服务 scope、JWT 客户端和当前技术账号绑定须同时匹配。

GET 提供冻结数组及 `Batch-Event-Sha256`、`Batch-Input-Sha256`、`Batch-Input-Count`。消费者在执行副作用前校验事件身份和实际输入摘要。POST 以原事件、输入摘要和条目数签回。旧事件已由新策略的预装、后续发行或撤回取代时返回 410。组件实际提交和回执成功后确认 Broker 位点，中断则从原位点续读。每个阶段有独立 UUID 和确认记录。Catalog 的确认涵盖该批 MySQL 和启用的 Redis 目录，公开读取仍受精确 Authority 许可限制。 [批次 Schema](../../../v2/knowledge-authority/events/exploration-batch-v1.schema.json)

## 在线参考插图

`GET /api/v2/resources/reference/releases/{sequence}/knowledge/{id}/{version}/images/{asset}` 要求同时具备 `resource.reference.read` 与 `knowledge.membership.read`。知识权威检查调用者、精确探索成员及同发行阅读集合中该图片的原创研究用途。资源端按预先登记的 SHA-256 提取并复核字节，发送前重查权威。原生批次的内容地址由同一权威回执的 `BizAtlas-Media-Sha256` 响应头提供，沿用已发布的 JSON 回执结构。200 返回 PNG 和 `Cache-Control: no-store`。不可用依赖返回 503，授权拒绝返回 401 或 403，发行缺失、素材缺失或撤回返回 404。 [实际资源验证](RESOURCE_VERIFICATION.md#在线授权回读)

## 规划与历史修订

V2 浏览器从同源 `/api/v2/web/planning` 请求能力、项目列表和精确历史修订。开启隔离写入后，可经同路由创建或保存选型修订。浏览器写入带会话 CSRF、幂等键，保存修订还带 `If-Match`。Planning 继续校验 JWT、对应所有者、工作空间和固定发行。模块选择及链接经同源知识读取固定到项目发行。 [浏览器验收](LOCAL_RUNTIME.md#浏览器系统规划)

`GET /api/v2/planning/projects/{key}/revisions/{revision}/evidence` 返回实际 `workspace`、精确修订及设计证据，与浏览器 `/api/v2/web/planning` 路由对应。Authority 按所属空间固定探索发行的同一策略快照生成系统计数、精确参考和条件依赖。Planning 再复核项目、账号和策略修订。空间已有发行但缺冻结目录时返回 409 `PROJECT_EVIDENCE_SCOPE_UNAVAILABLE`。浏览器每次下载重新请求当前证据。个人及团队方案保留空间、发行、知识标识和版本。参考空间知识正文及研究包沿原授权入口读取。 [浏览器验收](LOCAL_RUNTIME.md#浏览器系统规划)

`POST /api/v2/planning/projects/recommendations` 接收 `release` 和项目简报 `context`。同源请求使用会话 CSRF，需要 `planning.read`。Planning 以原调用者凭证读取实际工作空间固定探索发行的推荐索引，沿用 V1 规则。目标及背景仅在 Planning 处理。`GET /api/v2/planning/projects/catalog` 返回 `workspace`、`release`、专题名称及可选模块。两个接口均支持 `workspace`。目录还可指定 `release`，省略时使用所属空间的探索发行头。个人和团队的 Authority 路径位于 `/api/v2/knowledge/planning/workspaces/{workspace}`，要求 `planning.read` 与 `knowledge.membership.read`，分别使用 `releases/{sequence}/evidence`、`releases/{sequence}/recommendation-index` 及 `recommendation-index`。 [浏览器验收](LOCAL_RUNTIME.md#浏览器系统规划)

`GET /api/v2/planning/projects` 及 `GET /api/v2/planning/projects/{key}/revisions/{revision}` 要求 `planning.read`。可传 `workspace`，缺省沿 V1 的排序优先取个人工作空间。按当前授权快照核对外部身份及工作空间，再以工作空间和项目所有者共同限定查询。

Planning 在披露个人或团队项目时，将原调用者令牌传给 Authority 的 `GET /api/v2/knowledge/planning/workspaces/{workspace}/lane`。该接口要求 `planning.read` 和 `knowledge.membership.read`。回执包含 `workspace`、当前绑定的 `account`、固定 `EXPLORE` 的 `channel`、`release` 和 `policyEpoch`。列表只复核空间资格，省略 `release`。修订使用保存的固定序号。同号其他空间及正式发行不参与匹配。账号绑定不一致或当前失权返回 403，精确发行缺失返回 404，权威不可用或回执不匹配返回 503。显式团队空间使用 Authority 的实时成员资格，本地项目读取仍按所有者限定。参考空间的列表和修订沿原读取权限链路。

列表返回最近 50 项的 `key`、`title`、`release` 及 `latestRevision`。修订增加精确 `revision` 及保存时的 `context`。知识系统概览和用途授权在后续规划集成完成。无有效访问令牌返回 401，失权返回 403，其他所有者的项目或缺失修订返回 404。权限状态持续变化或数据不可用返回 503。两个接口在本机只读副本验收。 [R81 证据](SHADOW_VERIFICATION.md#规划与历史修订)

## 规划创建与修订演练

`POST /api/v2/planning/projects` 按 UUID 格式的 `Idempotency-Key` 创建项目，正文沿用 `title`、精确 `release` 和 `context`。成功返回 201 及首个修订的保存回执。 `POST /api/v2/planning/projects/{key}/choices` 接收原项目上下文、期望修订 `If-Match` 和新的 `Idempotency-Key`。修订提交与历史快照在同一事务写入。重放同一请求返回对应历史上下文，附当前 `latestRevision`。

两个接口均要求 `planning.write`。Planning 在本地事务前通过 Authority 的 `/lane/write` 核对当前身份绑定、工作空间、固定探索发行及所选系统的可读精确知识。创建、修订和旧回执重放使用同一门禁。本地事务再确认账号映射及工作空间，按所有者写入。返回码包含 400 无效选型、403 失权、404 缺失、409 修订或重放冲突以及 503 依赖不可用。写开关默认关闭，演练只接受回环 `bizatlas_v2_planning_write_*`。 [验证结果](SHADOW_VERIFICATION.md#规划创建与修订演练)

## 生产工作草稿

`GET /api/v2/production/drafts`、`GET /api/v2/production/drafts/{id}` 和 `GET /api/v2/production/drafts/{id}/images/{asset}` 要求 `production.draft.read`。按 JWT 原始发行者和主体查绑定，核对当前工作空间管理员资格及草稿作者。工作空间由 `workspace` 选择，缺省沿用 V1 顺序。

列表返回最近 100 项的工作版次、已保存的内容及精确基准，详情增加图片许可等元数据。旧稿缺少结构化内容块时保留 `blocks: null`。图片返回源 PNG 与 `Cache-Control: no-store`。身份或工作空间失权返回 403，其他作者的草稿、精确基准撤回及缺失素材返回 404。基准状态在同版影子快照中验证。 [R81 证据](SHADOW_VERIFICATION.md#生产工作草稿)

`GET /api/v2/production/draft-catalog` 使用相同 scope 及工作区检查，返回当前探索发行可供起草的专题、领域标识和名称。分类和许可在草稿保存时按当前权威再次校验。

`GET /api/v2/knowledge/reference/governance/drafts/{draftId}/reviews` 需要 `knowledge.review.read` 与当前参考空间管理员资格。按当前作者及草稿精确标识返回近 100 项冻结记录，包含已发行及已撤回审核。其他作者无法通过草稿标识枚举其历史。

## 工作草稿保存演练

`PUT /api/v2/production/drafts/{id}` 要求 `production.draft.write` 及当前空间的管理员资格。请求沿用 V1 的 `revision`、`base` 和 `content`。按当前探索发行校验分类，从已有知识起草时固定精确基准。创建传修订 0，成功返回 1。编辑按工作修订条件更新，正文与基准相同的重放返回原保存结果。

修订冲突返回 409，工作稿或基准缺失返回 404，无效输入返回 400，事务失败返回 503。成功保存与审计一起提交。写入默认关闭，启用时要求独立 `bizatlas_v2_production_write_*` 回环库。 [R81 写入证据](SHADOW_VERIFICATION.md#工作草稿保存演练)

由 Authority 新发行的编辑知识在 Production 保存精确 `id`、`version` 和 `release`。仅 `reference` 工作区允许这类基准。Production 持原调用者凭证，经 `POST /api/v2/knowledge/reference/governance/draft-bases/verify` 一次复核最多 100 项基准。权威复核当前管理员资格、探索清单、编辑发行状态和类型。Production 在本地事务外完成远程复核，提交后和后续披露前重新检查。缺失或撤回返回 404，失权返回 403，依赖不可用返回 503。审核接收与探索发行在 Authority 独立复核基准。

`PUT /api/v2/production/drafts/{id}/images/{asset}` 需要作者的 `production.draft.write` 及工作区管理员资格。multipart 表单提交 `revision`、`file`、`caption`、`alt`、`reuse`、`permissionNote` 及适用的 `sourceUrl`。传入可选 `replaces` 时，以新 UUID 取代同一草稿中仍使用的旧 UUID。PNG 上限 2 MiB、边长 4096 像素，每稿最多八张有效图片。使用许可沿用 `ORIGINAL`、`LICENSED`，后者需要 HTTPS 来源。相同 PNG、元数据及替换关系重放返回原结果。素材标识冲突、已被并发替换或首次上传遇到修订变化返回 409。新图片、旧关联及审计同事务保存，已冻结发行继续读取其原图。送审核验当前工作修订和完整有效图片集合。

## 浏览器账号与参考空间权限

同源 `/api/v2/web/account/workspaces` 使用当前会话的主体读取 Authority `/api/v2/account/workspaces`，支持 `after` 续页。开启成员管理后，同源及 Authority 均开放相对路径 `/account/reference/readers` 的 `GET`、`PUT`。写请求提交 `Idempotency-Key`、登录标识 `login`、期望读者资格 `granted`，浏览器另外提交 CSRF。Authority 同时核对 `identity.workspace.manage` 和当前参考空间管理员资格。当前所有者、管理员及其他工作区的资格不受命令影响。 [账号验收](LOCAL_RUNTIME.md#浏览器账号与参考空间权限)

## 浏览器知识管理

隔离网关启用 `BIZATLAS_V2_WEB_GOVERNANCE_ENABLED=true` 时，OIDC 登录后进入 `/manage`。同源 `/api/v2/web/governance` 开放工作稿分类、读写和图片、批量导入、送审及作者审核历史、审核读取和图片、批准或退回、发行及撤回。浏览器写请求提交会话 CSRF 令牌，送审及治理命令还须以 UUID 作为 `Idempotency-Key`。网关向生产和知识权威转交原用户的服务端令牌，两端各校验 scope、当前身份和空间权限。参考空间批量导入和正式复核沿原入口，团队探索发行沿团队键路由。成功的 JSON 或图片响应禁用缓存，失败返回业务状态，依赖超时或连接失败返回 503。 [运行配置](LOCAL_RUNTIME.md#浏览器知识管理)

批量导入通过同源 `/api/v2/web/governance/imports` 转至 Production 的 `/api/v2/production/imports`。`POST` 上传交换 JSON 或含单一 JSON 围栏的 Markdown，输入上限为 512 KiB、50 项。`GET /{batchId}/revisions/{revision}` 读回精确预览和逐条回执。`POST .../commit` 使用原 `If-Match`、`Idempotency-Key` 和明确选集，`POST .../resume` 使用服务端冻结选集继续。`GET .../export` 下载当前作者的 JSON 回执。所有入口复核同一作者和当前空间写权限，写请求另外验证同源 CSRF。导入条目仅创建工作草稿，关系及需独立治理的内容保留逐项说明。 [批量验收](LOCAL_RUNTIME.md#浏览器批量导入导出)

工作台通过同源 `/api/v2/web/governance/content-tasks` 转发至 Production 的 `/api/v2/production/content-tasks`。支持列表、详情、单项及最多八项批次登记、修改、开始、关联草稿和完成验收。写命令使用 UUID 幂等键，已有任务携带当前修订。关联草稿须归当前作者所有。完成验收须提供探索发行序号、模块及知识的精确标识和版本，由 Authority 校验发布、模块成员及任务分类。成功后发出的详情链接仍受当前授权和撤回复核约束。 [工作台验收](LOCAL_RUNTIME.md#浏览器建设工作台)

启用本机起草时工作台同源与 Production 均提供 `POST .../content-tasks/{id}/generate`。作者提交当前任务修订、类型、专题、领域、许可材料及确认，使用原命令 UUID 幂等读取。模型在数据库事务外运行，活动任务和当前权限在落稿前复核。稿件保留 E0 待核，草稿、任务和审计一起提交。 [本机起草验收](LOCAL_RUNTIME.md#浏览器本机起草)

工作台的 `assistant-source` 接受会话、原回合和条目索引。Production 持原用户凭证从 Assistant 回读实际保存的该条记录与权限快照，任务保存指针、原发行及回执摘要。原生证据不足只交付原问题，旧 GAP 的文字沿同一原始回执判定。选取来源、模型调用前及落稿前复查精确发行和当前权限。 [助手来源验收](LOCAL_RUNTIME.md#浏览器本机起草)

## 浏览器知识使用

启用 `BIZATLAS_V2_WEB_READING_ENABLED=true` 时，同源网关在 `/api/v2/web/reading` 接受下列读取。网关把服务器会话持有的原用户令牌传给知识权威，经 `knowledge.membership.read` 和当前参考空间授权复核。响应禁止缓存。无会话返回 401，权限不足返回 403，不存在或不可披露的发行、专题和精确版本返回 404，权威或读取事务不可用时返回 503。

`/releases/{sequence}/search-page` 要求搜索权限，接受关键词 `q`、可选专题 `topic` 和原查询返回的 `cursor`。旧游标与当前结果或授权不匹配时返回 409。`/releases/{sequence}/terms` 接受可选 `q`，`/terms/{code}` 取得该发行词条详情。术语列出冻结定义、别名及当前可读的精确知识链接。 [浏览器验收](LOCAL_RUNTIME.md#浏览器首页全局搜索与术语)

请求增加 `view=facets` 时支持空 `q`、多选 `domain`、`industry`、`terminal`、`role`、`mode`、`type`、`evidence` 及 `source`。同维为并集、跨维为交集，`facets` 返回所有授权匹配的分面桶和计数。术语匹配可用首个领域条件进一步收敛。范围超出同步读取预算时返回 503，游标绑定完整筛选。 [分面验收](LOCAL_RUNTIME.md#浏览器首页全局搜索与术语)

| 浏览器路径 | 权威数据与返回 |
| --- | --- |
| `GET /maps/{topic}?release={sequence}` | `atlas` 返回该探索发行的专题索引。具体专题返回业务领域、能力层级、系统模块、流程和关联专题。缺省发行从权威头指针读取。能力节点的 `stableKey` 沿用原深链接标识。有知识引用的节点必须匹配精确清单，撤回节点与其子树隐藏。`flowOptions=true` 附带可读流程的类别和默认顺序 |
| `GET /maps/industry-solutions?release={sequence}` | 返回探索清单中有行业研究包且可核对已验深度的模块。当前授权与精确走查锚点失效时，目录移除对应方案 |
| `GET /releases/{sequence}/maps/{topic}/modules/{module}/dependencies` | 打开模块上下游时批量读取同版有效的 `REQUIRES` 关系，保留方向、强度、适用条件和原因。任一端撤回后关系收敛 |
| `GET /releases/{sequence}/domains/{code}` | 按指定发行词表返回领域标题、定义、收录专题、已登记的规划缺口和可读的精确知识。当前授权及撤回规则与能力树一致。未知领域或发行返回 404 |
| `GET /releases/{sequence}/search?q={keyword}` | 浏览器经同源会话使用参考搜索网关，要求 `knowledge.search.read` 和 `knowledge.membership.read`。复用该网关配额及权威复核，返回至多 25 个精确引用。流程页面从同版专题成员筛选可跳转流程 |
| `GET /current/{id}?purpose={purpose}&release={sequence}` | 将缺省版本链接解析为当前用途、指定或最新发行中的精确成员。未找到可读成员时返回 404 |
| `GET /releases/{sequence}/knowledge/{id}/{version}` | 固定发行与版本的正文、继承出处、有向关系、可公开来源、历史版本、结构示例及冻结媒体元数据。`representation=RAW` 仅返回自有正文。教学与原型引用只披露同用途发行中仍可读的精确成员 |
| `GET /releases/{sequence}/knowledge/{id}/{version}/diff?baseRelease={sequence}&baseVersion={version}` | 同一知识两个精确版本的标题、摘要、范围与自有文本字段差异。两端在同一用途和策略快照内复验 |
| `GET /releases/{sequence}/knowledge/{id}/{version}/media[/{asset}]` | 返回冻结媒体元数据或单个 PNG。素材 UUID、授权、精确发行成员和审核快照均须匹配，原图回传前比对 SHA-256。既有授权研读插图走同源 `/illustrations/{asset}`，由 Resource 验证 |
| `GET /design` | 按 `purpose`、`release`、`kind`、`q`、`domain`、`cursor`、`module` 浏览原型、功能或角色菜单，返回可用于精确快览的同发行引用 |
| `GET/POST /releases/{sequence}/maps/{topic}/system-pack?module={module}&purpose=RESEARCH` | GET 检查是否可用。POST 携带同源 CSRF，按精确模块、选集和适用条件预览或返回 JSON、Markdown 附件。预览及每次下载均重验全局管理角色、当前知识及来源授权、撤回和必要依赖 |

地图和流程目录读取探索发行。详情、差异、媒体和设计读取接受 `EXPLORATION`、`RESEARCH`、`DESIGN_REFERENCE`、`SYSTEM_PLAN`、`FORMAL_REVIEW`，缺省为 `EXPLORATION`。前三个用途使用探索发行。`SYSTEM_PLAN` 及 `FORMAL_REVIEW` 使用正式发行且要求成员已正式发布。同发行号的两个通道独立解析，缺少正式材料时返回 404。权威路径以 `/api/v2/knowledge/reference/releases` 为根，详情使用 `/{sequence}/read/{id}/{version}`。地图和领域百科路径分别为 `/maps/{topic}` 和 `/{sequence}/domains/{code}`。 [运行配置](LOCAL_RUNTIME.md#浏览器知识使用)

探索详情可携带冻结的 `draftClassification`。修订编辑器读取 `RAW`，并与当前 Production 分类目录校验原专题与领域。原分类失效时提示核对基准，草稿保存仍按现行基准和权限规则执行。 [起草验收](LOCAL_RUNTIME.md#从已发行知识起草)

## 本机参考网关

启用 `BIZATLAS_V2_REFERENCE_ROUTES_ENABLED=true` 时，`local-static` 网关转发上述参考搜索、在线图谱和参考插图三个 GET 契约。保留原路径及查询条件，删除三个非权威身份请求头。每个下游使用独立熔断实例，依赖失联时返回 503 和 `REFERENCE_UNAVAILABLE`，权限拒绝沿用原状态。服务地址限于回环。精确成员、关系检查及写命令继续由各内部入口负责。 [运行记录](LOCAL_RUNTIME.md)

## 助手图谱解释

`POST /api/v2/assistant/reference/graph-explanations` 接收 `sequence`、精确 `root`、`target` 与 1 至 500 字的 `question`。要求 `assistant.explain` 和 `knowledge.membership.read`，由 Graph 和知识权威复核当前调用者。回答含图谱摘要、提示版本、逐步证据、待确认的条件和本机模型实际 Token。

身份验证失败返回 401 或 403，证据缺失返回 404，生成期间证据变化返回 409。最多同时执行两个解释，超过并发则返回 429。依赖失败返回 503。此本机入口默认绑定回环 18825。 [模型与撤回验证](ASSISTANT_VERIFICATION.md#图谱业务解释与-http)

`assistant` 启动方式用同一路径从 18811 提供助手。此路由有独立的 70 秒等待预算和熔断实例，单次请求转发一次。上游失联返回 503 和 `ASSISTANT_UNAVAILABLE`。 [本机实测](LOCAL_RUNTIME.md#助手启动与故障回放)

## 助手确定性计算

`POST /api/v2/assistant/reference/releases/{sequence}/calculations/{id}/{version}` 从助手服务及网关提供同一读取契约。要求 `assistant.calculate` 和 `knowledge.membership.read`，权威端按当前主体与精确发行回读公式。JSON 正文包含 `label` 和 `facts`，上限 8 KiB 与 32 个数值字段。拒绝重复键及额外 JSON 内容。

200 回应带精确 `reference`、`label` 和 `calculation`，其中含数值、单位、算式及待确认的条件。缺输入、除数为零、数值条件冲突及结果越界由 `calculation.status` 表示。参数非法返回 400，缺权返回 401 或 403，知识或公式定义缺失返回 404，四个并发计算占满时返回 429，依赖不可用时返回 503。网关为计算保留独立的 10 秒等待预算。响应禁止缓存。 [验证](ASSISTANT_VERIFICATION.md#网关确定性计算)

## 助手自动全文取证

`POST /api/v2/assistant/reference/releases/{sequence}/answers` 接受包含 1 至 128 字 `question` 的 JSON。助手、搜索与权威使用同一调用者 JWT，要求 `assistant.explain`、`knowledge.membership.read`、`knowledge.search.read` 和 `knowledge.assistant.context`。全文召回后，通过内部 `POST /api/v2/knowledge/reference/releases/{sequence}/answer-evidence` 一次读取最多四个精确版本的标题与至多 300 字摘录。模型选择候选编号，最终返回只使用二次核验的权威摘录和精确引用。没有候选时直接返回 `INSUFFICIENT_EVIDENCE`。用户明确说明具名原件未提供且索要该原件中的具体事实时，权威检查成功后返回相同状态及 `missingEvidence` 提示，并省略相邻知识。每家生成供应商最多两个在途请求，计算单独限额。问答、流式问答、图谱解释和追问共享网关的主体模型请求配额，耗尽返回 429。 [入口配额](FOUNDATION_VERIFICATION.md#全文检索与模型入口配额)

首页搜索和知识详情可交接同一精确发行的 `knowledgeReference: {knowledgeId, version}`。字段可缺省，也适用于保存会话的回合和回合流。Assistant 将其绑定在回合幂等请求指纹，并按当前调用者复核提问与来源。旧回合继续按原指纹及已保存答复回读。不存在或不可读的引用沿现有 404／403，复核期间发生变化按原冲突或撤回契约处置。带引用的问答在本机核对。普通问答的本机回退在业务答点开关内可提供可回读的原句答点。浏览器临时问答允许在答复中展示这些点、缺证、已核计算及图谱。

同一路径加 `/stream` 使用 `text/event-stream`。`progress` 依次为 `SEARCHING`、`SELECTING_EVIDENCE`、适用时的 `GRAPH_LOOKUP` 和 `VERIFYING_SOURCES`，无候选时可直接结束搜索。成功的 `answer` 事件包含完整证据和实际 Token。证据撤回返回 409 或在已开始的流中以 `error` 事件交付 `{status,code}`。响应禁止缓存。 [实测](ASSISTANT_VERIFICATION.md#自动全文取证与进度流)

HTTP 问答和进度流先由 Assistant 获取权威证据。具备 `assistant.model.external`、对应证据用途且部署配置有效时使用 DeepSeek；无外传权限或不可用时可返回 `RETRIEVAL_ONLY` 和仍有效的精确依据。输出先聚合及复验，进度流只交付已复验的最终答复。Token 来自供应端，USD 估算采用明确配置的费率。独立只读工具入口受允许列表及当前调用者 scope 限制。 [当前模型验收](ASSISTANT_VERIFICATION.md#deepseek-统一运行与候选草稿)

普通问答设置 `BIZATLAS_V2_ASSISTANT_BUSINESS_POINTS_ENABLED=true` 后可返回至多 10 条 `points`，默认关闭。每条包含答点 `text`、从本轮权威摘录回填的 `quote` 和同发行精确 `reference`，并可携带动作、条件、异常或核验类别 `kind`。`sourceLocation` 的半开区间按权威摘录的 Unicode 码点计算，`inputSha256` 标识权威的索引输入。权威摘录可携带 `answerPointExclusions`，用于在原文位置排除规则反例。缺少可信边界时仍可披露经授权的引用和原文，派生答点留空。历史回读在限定预算内核验当前边界和原句，证据本身继续按当前授权披露。陈述的领域正确性仍需人工评分。

模型校验或调用失败时可返回 `RETRIEVAL_ONLY`、权威资料和可选 `fallbackReason`。若已收到供应商 Token 回执，失败回合通过可选 `attemptedModelUsage` 保留用量，供对账。精确权限变化仍可使整次读取或历史回放拒绝披露。

启用 `BIZATLAS_V2_ASSISTANT_TOOLS_ENABLED` 后，问答路径加 `/tools` 可执行只读工具。要求 `assistant.explain` 和 `assistant.tools.read`。默认一次选择，成功返回 `sequence`、`status`、`tool` 和 `evidence`。显式传入 `?multiple=true` 另需 `knowledge.membership.read`，执行至多三个不同的工具，返回 `sequence`、`status` 和 `results`，每项包含原工具名及对应证据。问题明确提供项目 UUID 与修订、公式与数值、精确图谱端点或单项精确知识时，由应用在本地组合读取。精确知识工具 `read_reference_version` 另需 `knowledge.assistant.context`，交付同发行的标题、权威摘录和精确引用。普通文本问题可由已获授权的模型选择搜索工具。应用使用同一 JWT 校验参数、发行及权限，知识类单次读取和多工具读取都在工具执行前后复核当前策略修订。修订变化返回 409，依赖拒绝或失败时整批交付错误。没有可执行输入时返回 `NEEDS_INPUT`。模型调用使用既有额度。 [工具验收](ASSISTANT_VERIFICATION.md#模型工具调用)

调用方可在多工具请求上显式设置 `allowPartial=true`。至少一个工具返回证据时，允许缺失或暂时不可用的工具跳过，回执提供 `PARTIAL_EVIDENCE`、已核 `results` 及 `omissions`。省略项仅含工具名与 `MISSING` 或 `UNAVAILABLE` 编码。权限拒绝、输入无效、策略修订变化及没有成功工具时仍返回原错误。工具回执只在服务端保留。

跨系统交接可依同一已授权候选组合本地检索、原文和有向关系。可读答复的 `answer.mode` 为 `LOCAL_TOOL_ANSWER`，表示本机用工具回执组装。存在真实工具选择用量时另见 `selectionModel`。可恢复的供应商失败后可沿本机只读方案完成交接，`selectionFailure` 保留稳定失败分类。明确退出、非法计划及当前策略变化沿各自原处置。隔离工具选择输出默认至多 384 Token。重新批准带新预算绑定的精确载荷后，可通过 `BIZATLAS_V2_AI_TOOL_MAX_OUTPUT_TOKENS` 在 384 至 1,000 范围内提高上限。

浏览器预览可启用 `BIZATLAS_V2_WEB_ASSISTANT_ENABLED`，然后经 `POST /api/v2/web/assistant/reference/releases/{sequence}/answers` 在服务端转发同一问答合同。预览用会话 CSRF 保护 POST，应用页只接收当前发行的精确引用。 [页面与角色验收](ASSISTANT_VERIFICATION.md#浏览器取证迁移)

关系问题优先使用提问中的精确引用。主动追问可使用本会话最近问题中的精确引用。普通关系问题按候选排序固定有向起点，最多尝试三个目标并交付首条可读路径。查询共用三秒预算，路径最多三跳，逐项校验不重复的精确节点、关系版次与边方向。可选的 `graph` 回执包含状态、精确节点、边及适用条件。图谱故障时保留独立可读的知识证据，历史回放重查原路径。模型输入继续使用问题、获准的会话上下文和权威知识摘录。

常规问答、SSE 和会话回合可返回 `businessTools`。提问中提供个人项目 UUID 和 `修订 2` 这样的精确修订号时，凭 `planning.read` 读取该发行的项目标题、目标和系统数。使用 `公式 <知识标识@版本> “公式名” 字段=数值` 可凭 `assistant.calculate` 复算。问题只有一个精确知识引用时，公式前可省略重复引用。计算保留精确来源、规则和待确认条件，`exactValue` 以十进制文本供展示。无权、缺输入和不可用有独立状态。含这些私有输入的本轮问题在本地处理，先前含私有输入的问题也不进入 DeepSeek。SSE 可报告 `BUSINESS_TOOLS` 阶段。历史回放重新读取规划修订，失权时隐去项目字段。浏览器按需启用 `BIZATLAS_V2_WEB_ASSISTANT_CALCULATE_ENABLED`，并由身份方授予可选 `assistant.calculate`。

普通业务问答支持具备计算及证据读取用途的双行人民币优惠券构拟试算。明确提供两条合格行净额、订单券优惠和唯一整行退款目标后，由 Java 按当前可读的 `rule.coupon.line-allocation@1` 计算。未确认尾差顺序或输入不唯一时返回待补条件。同步、SSE 最终回合和经当前权限复核的历史可返回 `businessTools.refundTrial`，包括 `status`、可用的精确 `reference`、`amounts` 和 `conditionsToConfirm`。金额包含稳定 `type`、`state`、`currency`、已计算的十进制文本 `amount` 以及适用的 `line`。试算只产出分摊额和退款基数，应退款、实际退款和到账金额保持 `UNKNOWN`。试算输入留在本地。

本机普通单轮问答可在 `businessTools.scenarioTrial` 返回题设试算。对象包含 `kind`（活动净增估算 `CAMPAIGN_ESTIMATE`、复检放行上限 `RECHECK_LIMIT` 或发票可匹配数量 `INVOICE_REMAINING`）、精确知识版本 `reference`、试算步骤 `lines` 与待确认条件 `conditionsToConfirm`。仅在本机答点启用、无会话上下文与项目等附加范围、当前用户同时具备计算与精读权限、题面格式完整且同版本两条依据均通过核验时提供。该字段可缺省，沿用 `RETRIEVAL_ONLY` 状态。数字来自本次提问，不登记新公式，不确认业务执行。历史读取按当前权限和复验后的答点重算，结果不一致即隐藏。原有历史无需补写。

活动试算支持实验组与对照组的等量随机抽样表述，返工试算支持“复验通过若干件，剩余若干件待报废审批”的先后顺序。自然语言题设可用全角十进制数字。上标、圈码、断开的小数不拼成操作数。识别到相关中文数量的活动、复验或排程分钟输入留在本机，中文数字不自动转成试算参数。带“一单”等用语的概念问题也可能走本机。

发票试算只接受有效入库或收货、前票已匹配、本次发票和净价相同的明确单轮表述，数量单位为件。核对同一精确规则版本的余量计算与数量、净价双重校验依据，按题设相减。上次匹配已生效、采购行和单位一致、没有其他占用或冲回均列为待确认条件。超量不自动通过，审批、实际匹配和过账不由试算确认。当前 Web 遇到未知试算类型隐藏该工具和对应提示。部署时先确保读端能识别新类型，再启用相应后端。

本机普通问答判断灰度、回滚或上线与目标版本冲突时，在既有词法请求内最多多取第五位。仅当首批无规则、同域同主题发布流程佐证第五位生效规则时，允许替换非首位的同域检查清单。仍最多读四张卡。明确引用、上下文、排程交接和有外发权限的请求不走此补选。发布冲突题排除识别出的指名分区示例原句，避免把示例中的成功地区当成题设目标。

APS 排程负荷率自然语言试算要求题设明示同一资源、班次及排程版本，并在该范围内唯一给出有效班次和已排分钟。条件模糊或输入冲突返回待补条件。精确的排程负荷率 v1 显式试算在引号后接受 `planned` 和 `available` 各一次，顺序不限，数值使用半角十进制。歧义或备选数量需重新确认。该指标的已授权零分母对话回执保留 `ZERO_DENOMINATOR` 和空值，在原 `conditionsToConfirm` 之后给出容量与工序占用复核建议。自然语言交接所披露的有向路径与最终引用共用同一次策略复核。

没有可用原文时返回 `INSUFFICIENT_EVIDENCE` 和 `missingEvidence`，其中 `NO_USABLE_EVIDENCE` 提示补充可核验材料，具名原件缺失继续使用原有编码。模型负责组织和选择现有证据，披露的业务答点取权威摘录的完整原句。金额计算和交易状态分别按精确规则与确定性工具校验。可识别的算例与当前题设冲突时返回 `RETRIEVAL_ONLY` 和 `EXAMPLE_SCOPE_MISMATCH`，保留可读引用及已知尝试用量。失权或撤回沿同一精确发行和当前策略复核，历史披露复查原题与算例适用性。

本机综合候选可附加 `businessAnswer`。`version` 为 `reference-business-answer-v5`，`status` 为 `VERIFIED_EVIDENCE`、`PARTIAL_EVIDENCE` 或 `INSUFFICIENT_EVIDENCE`。覆盖状态描述本机识别并复核的证据范围。`sections` 提供维度、`kind` 和 `text`，`pointIndexes` 从零指向同一回执的 `points`，`relationshipRefs` 指向已验证的精确关系，`tool` 指向已有 `businessTools` 回执。`FACT` 读取已核对原句，`DERIVATION` 读取已核验的规则条件、关系或试算，`RECOMMENDATION` 明示设计建议，`REFERENCE` 标明所请求的案例参考，`UNKNOWN` 标出仍待确认的依据。原响应字段和供应商答点校验继续适用。

本机取证候选单独受 `BIZATLAS_V2_ASSISTANT_EVIDENCE_COVERAGE_ENABLED` 控制。首批与一次有界补证使用相同调用者、精确发行及策略，合计最多读回八张，最终最多引用四张。可恢复的补证依赖故障保留已复核证据。授权、发行或证据内容变化沿原错误路径处理。`BIZATLAS_V2_ASSISTANT_BUSINESS_ANSWER_V5_ENABLED` 独立控制新回答的综合字段，两项开关均默认关闭。

## 助手历史回读

启用历史库后，`GET /api/v2/assistant/reference/sessions` 和 `GET /api/v2/assistant/reference/sessions/{sessionId}` 经网关要求 `assistant.history.read`、`knowledge.membership.read` 及 `knowledge.assistant.history`。列表按原所有人和参考空间返回最多 100 个活动会话，详情最多返回最近 20 条已保存回合。通过知识权威匹配现有 OIDC 账号绑定，在同一披露修订核对旧回答涉及的精确版本和来源许可。失效回合返回原问题且 `answer` 为空。其他所有人的会话返回 404，无权返回 403，依赖失联时返回 503。成功响应禁止缓存。 [真实回读](ASSISTANT_VERIFICATION.md#旧会话恢复与授权)

写入另需 `BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED=true`、独立的 `bizatlas_v2_assistant_history_write_*` 库、`assistant.history.write` 和相同的权威作用域。`PUT /api/v2/assistant/reference/sessions/{sessionId}` 接受 1 至 120 字的 `label`，同一 UUID 同标题可重放。`POST .../{sessionId}/archive` 保留既有问答。生命周期写入和审计同事务提交，网关为本次权威核验与事务提供 15 秒预算。

综合回答沿现有持久格式保存组装版本标识与原答点。历史读取先核对当前权限、精确发行、摘录摘要和反例边界，再核对工具与关系并重建可披露部分。已保存问法在来源失效时继续可读。旧运行制品只得到原回执字段及无法解释的版本标识，走既有原文复验路径。

`PUT .../{sessionId}/label` 接受 `label`、`expectedLabel` 和 UUID `Idempotency-Key`。当前作者只能修改活动会话。旧标题变化或同键异参返回 409，成功改名和审计原子提交。会话重放继续返回当前已获权限的状态，原创建路由的同 UUID 异标题语义保持 409。浏览器通过同源 `/api/v2/web/assistant/reference` 读取及提交，在写操作中提供会话 CSRF。

`PUT .../{sessionId}/turns/{turnId}` 接受 `sequence`、`question` 和可选布尔 `followUp`。除会话写权限外，还需自动检索和模型作用域。请求以会话、回合 UUID 和输入指纹确定，模型等待期间执行权保留 90 秒。活动或异参重放及归档期间的未提交回合返回 409。提交后可按原 UUID 回读当前获准的存储结果。追问可复用本会话最近两个原始问题。 [写入与追问实测](ASSISTANT_VERIFICATION.md#会话写入与追问)

同一回合的 `PUT .../stream` 使用 UTF-8 SSE，复用请求体、幂等和模型配额。`progress` 给出 `{stage}`，`answer` 交付已保存回合，`error` 给出安全的状态和错误码。`POST .../cancel` 由当前所有人发起，返回 `{stopped}`。停止与保存以相同的会话行锁择一完成。浏览器用同源会话及 CSRF。 [浏览器生成与停止](ASSISTANT_VERIFICATION.md#v2-浏览器生成与停止)

## DeepSeek 候选草稿

`POST /api/v2/assistant/production/draft-candidates` 是部署显式开启的回环服务接口。Production 携原作者 JWT 访问，同时要求 `production.draft.write`、`assistant.model.external` 与本次 `externalMaterialAllowed=true`。仅发送标题、类型、许可材料和字段名。返回候选摘要、范围、正文、供应商模型名和供应商、模型、提示版本指纹。Production 在事务外等待，保存前复核任务、编辑权与引用，结果进入 E0 待核草稿。原会话正文及任务内部备注留在服务内。

## 组织账号和应用角色

`GET /api/v2/account/teams/{workspace}/roles` 由当前团队管理员在 `identity.workspace.manage` 下读取授权。按授权主键分页，每页至多 50 项。返回账号、角色、领域、操作资格、当前策略修订和续页游标。账号人员标识和身份主体仅作为建档输入。读写响应禁止缓存，策略变更后用原会话也须复核当前权限。

Authority 的 `PUT /api/v2/account/teams/{workspace}/members` 登记已核对的同发行者主体。需同时具备身份运营与空间管理 scope，以及当前参考空间和目标团队的管理员权限。 `PUT /api/v2/account/teams/{workspace}/roles` 由当前团队管理员在空间管理 scope 下完成，支持显式角色和领域编码。新增的 `ADMIN`、`EDITOR`、`READER` 仅支持全团队 `*`，治理职责可指定有效领域。已有的历史命令仍能使用原键重放和撤销。两个命令使用 UUID 幂等键，审计与策略修订同事务。

浏览器 `/account` 的团队管理经同源 `/api/v2/web/account/teams` 执行。写入保留原命令键并校验会话 CSRF。网关经现有 `BIZATLAS_V2_WEB_WORKSPACE_READERS_ENABLED` 开放管理路径，额外开启 `BIZATLAS_V2_WEB_ORGANIZATION_REGISTRATION_SCOPE_ENABLED` 向身份提供方请求 `identity.organization.manage`。建档资格仍由 Authority 按当前策略裁定。

`GET/PUT /api/v2/account/reference/roles` 及对应同源路径提供参考空间的 `CONTENT_OWNER`、`REVIEWER` 和 `PUBLISHER` 授撤和分页。使用已登记主体、现有空间管理 scope、当前参考空间管理员资格及原 CSRF、幂等和审计规则。

参考空间审核队列、冻结详情和图片按当前职责及冻结的领域过滤。领域审核者批准或退回，发行员执行发行和撤回，内容负责人可提交关系及集合联合复核。各操作仍要求对应 JWT scope。跨领域联合编排要求该操作的全域角色，正式批准复核当前审核资格，并按人员标识判断独立性。撤权后，原令牌及原幂等键立即按当前授权检查。详情返回 `mayApprove`、`mayReject`、`mayRelease` 和 `mayWithdraw`，供浏览器显示当前可执行的动作。

`GET /api/v2/identity/production/workspaces/{workspace}` 使用原调用者的草稿读或写 scope，确认个人所有者或团队、参考空间的全域管理员或编辑。独立 Production 配置 Authority 地址后按次查验，按回执中的空间和账号匹配本地绑定。工作台通过对应地址的 `/content-tasks?includeDomains=true` 获取当前任务授权领域。全域角色可操作自己的补缺和质量任务，分域 `CONTENT_OWNER` 只可登记、读取和更新所属领域的本人任务。未分域任务及跨领域重放在这条路径受到保护。旧调用方未传 `includeDomains` 时沿用全域授权。草稿读取、编辑及从任务生成稿件继续复核稿件权限。

`GET /api/v2/production/content-tasks/catalog?workspace={workspace}` 返回当前空间可登记任务的专题和领域，以及 `allDomains`。`/account` 可从 `taskAccess` 为真的空间进入 `/workbench?workspace={workspace}`。同源任务入口携各次操作的空间参数，按原会话执行实际授权及 CSRF 检查。

正式清单在下一次发行时跳过精确端点已撤回的关系，以及含有已撤回卡片或关系端点的集合。原清单保留历史成员。证据变更、其他无效依赖或未经复核的组合继续沿既有发行门禁处理。

## 助手任务及模型选择

会话回合普通及 SSE 写入可接收可选的 `modelPreference`（`auto`、`deepseek`、`openai`）和 `workMode`（`question`、`product-design`、`system-planning`）。两个缺省值保持既有请求的指纹；显式改变供应商或任务后复用原回合 UUID 返回 409。由当前请求授权及预算决定实际模型，最终回执的 `model` 仍记录实际供应商和模型。当前模型不可用时保留能复验的本地证据、关系或计算结果。

`GET /api/v2/assistant/reference/models` 需要 `assistant.explain`，同源别名为 `/api/v2/web/assistant/reference/models`。响应返回当前调用者可申请的 `choices`，始终含 `auto`。真实调用继续复查已批准的任务、证据、实际输入及费用。 [供应商审批](MODEL_AUTHORIZATION.md#v2-双模型部署)

`GET /api/v2/assistant/reference/model-administration` 及同源别名需要独立的 `assistant.model.admin`。返回登记模型、任务路由、有效批准的预占摘要、当前进程 Token 与估算费用、提示词版本和只读工具。管理台读取安全部署配置。

### 助手会话记忆

`GET /api/v2/assistant/reference/sessions/{sessionId}/memory` 使用会话历史读权限。响应返回 `enabled`、`configured` 与 `generation`。未配置的会话沿基础续问，设置后由当前启停状态决定是否使用历史。`PUT` 使用会话历史写权限。必填 `enabled`，可选 `clear` 和 `expectedGeneration`，清空必填世代。设置启停和清空与保存回合在同一会话行锁下处理，过期世代返回 409。浏览器同源路径继承持有人令牌和 CSRF。

已启用会话只从当前世代提交的本人 V2 回合装配会话上下文。窗口按任务预算和当前问题变化，长期对话的近期来源超过窗口时，从有界旧问题提取本地摘要。回执可选 `memoryUsage`，交付窗口估算和来源数量。清除或停用后，依赖失效世代的答案回放只交付原问题。迁移前保存且无记忆标记的回执按原历史授权契约处理。

记忆衍生查询送往 Search 的受保护内部词法入口，旧 Search 拒绝该地址。生成和索引出站各自受现行授权，首批上下文不送供应商。临时问答复用已授权的无会话 `answers` 入口。 [记忆阶段与验证](AI_MEMORY.md)

### 助手个人记忆

`GET /api/v2/assistant/reference/memory/personal?q=` 使用历史读权限，按当前空间和账号返回本人最多 50 条可见记录。通过 `PUT /api/v2/assistant/reference/memory/personal/{id}` 显式确认 `category`、`text` 和 `expectedRevision`。稳定 UUID 首次保存以修订 0 提交，分类码为 BUSINESS、PREFERENCE、FACT、DECISION、TASK。通过同资源 `DELETE?expectedRevision=` 按修订擦除原文。保留不含原文的墓碑以防复活。

同步回合和 SSE 可选 `personalMemory: {id,revision}`。选择需要当前 `assistant.history.read` 和空间权限。过期或不可用精确版本拒绝取证，同键回放在失效后返回原问题及空答复。业务输出保存引用，不复制个人原文。 [授权和验收](AI_MEMORY.md#个人确认记忆)

### 助手项目修订上下文

同步回合及 SSE 可选 `projectMemory: {id,revision}`，用指定回合发行精确读取当前调用者本人默认空间的 Planning 修订。较长目标只进入本地词法上下文，有效回执交付目标、背景与已登记选型。每次回放重新确认项目权限、发行、修订和实际回执，失效时隐去依赖项目的答复。 [项目阶段与权限边界](AI_MEMORY.md#本人项目修订接续)
