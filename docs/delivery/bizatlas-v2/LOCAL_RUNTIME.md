# V2 本机运行与停止

在仓库根构建 Java 21 制品，按 `v2/.env.example` 注入受限配置，启动实际需要的既有 Compose profile 和开发基础设施。启停器只管理当前仓库登记的 V2 Java 进程。

| 启动器模式 | 回环进程 | 相应前置 |
| --- | --- | --- |
| `foundation` | 目录 18812，搜索 18813，网关 18811 | JWT 发行者，独立目录 MySQL，R81 目录及检索快照 |
| `reference` | 另启动权威 18814、图谱 18818、资源 18820 | 只读影子库、已登记图谱及素材摘要、Neo4j、素材存储 |
| `assistant` | 在参考配置上启动助手 18825 | 各接口所需 JWT scope。自动取证需启用全文搜索，获准使用 DeepSeek 时向 Assistant 注入 `DEEPSEEK_API_KEY` |
| `full-read` | 在助手模式上增加规划 18822 与生产 18824 | 独立只读规划、生产库及授权绑定。对账执行器单独运行 |

```sh
mvn -f v2/pom.xml verify
python3 v2/scripts/run-local.py start --profile reference
python3 v2/scripts/run-local.py status
python3 v2/scripts/run-local.py stop
```

默认 `foundation`。各服务按 readiness 依次启动，失败时停止本次登记的进程。未显式传入 `JAVA_TOOL_OPTIONS` 时，回环进程的默认最大堆为 256 MiB，CPU 基数为 2。已按负载测定的 JVM 参数可通过该环境变量覆盖。停止前后通过 JVM 启动标记确认进程归属。日志及进程账本在 `.runtime/bizatlas-v2/local/`。写型治理演练仍从指定独立库的入口启动。

已实测资产摘要错误时启动回滚，随后在同一端口启动六服务。持 JWT 回读 R81 网关目录、检索、成员、两跳图谱及原字节 PNG。停止六服务后启动三服务配置，再两次停止，V1 日常入口依旧回读 R81。证据为 `.runtime/bizatlas-v2/launcher-r81.log` 和 `launcher-r81-receipt.json`。

六服务的 `local-static` 模式为精确目录、R81 参考搜索、两跳图谱和参考 PNG 提供统一回环入口。网关与各读服务分别校验 JWT 及 scope。图谱与图片继续调用内部知识权威核对实际披露权。停止搜索进程后，入口返回 503 和 `REFERENCE_UNAVAILABLE`，图谱继续可读。切回三服务配置时三个扩展路由关闭。复验保存在 `.runtime/bizatlas-v2/gateway-reference-r81.log` 及 `gateway-reference-r81-receipt.json`。 [参考网关契约](CONTRACTS.md#本机参考网关)

该回放使用同一冻结发行和独立的本机拓扑。多环境容器编排、两端同时接流量、迁移对账及最终切换继续按阶段门禁推进。 [分阶段计划](MIGRATION_PLAN.md)

## 九服务只读演练

`python3 v2/scripts/run-local.py start --profile full-read` 依次启动 Catalog、Authority、Search、Graph、Resource、Planning、Production、Assistant 和 Gateway。各服务沿用自己的 JDBC、OIDC、投影或素材配置和独立端口。规划、生产和助手的业务写入关闭，目录固定投影可按版本幂等安装。第十个制品 Projection Reconciliation 沿用独立命令，`failures` 可在已迁移的隔离对账库回读失败记录。

`status` 可以逐项检查 HTTP readiness，`stop` 只停止当前登记的进程。该演练使用宿主机独立 JVM 及回环依赖地址。容器部署以实际 Compose 配置与单独验收为准。 [服务配置](../../../v2/README.md)

九个 HTTP 进程同时就绪期间，八个服务共读回 27 个受保护的 OpenAPI 操作，规划读取 20 项真实 R81 项目，生产读取一份实际草稿。独立对账制品同时读取真实 MySQL 的失败列表。停止目录进程后网关返回 503，重启目录后返回与故障前相同的 R81 内容。证据为 `.runtime/bizatlas-v2/l5-close-topology/receipt.json`。

## 容器基础入口

全制品验证命令为 `python3 v2/scripts/build-runtime-image.py all --platform linux/arm64 --verify`。逐个构建十个可运行制品的 OCI 镜像，回读独立 SHA、运行用户和架构，在只读根、无网络和限定资源的实际容器内校验 Java 及 JAR 字节。V2 CI 使用相同命令验证 `linux/amd64` 并上传 JSONL。服务就绪、实接依赖和跨服务故障验证仍沿各服务验收记录。 [运行配置](../../../v2/runtime/Dockerfile) · [制品验收](TECH_ACCEPTANCE.md)

代码提交 `ab68a69` 的 V2 CI 已构建并验收十个 `linux/amd64` OCI 制品，共十个独立镜像名及实际 JAR 摘要。已下载的流水线回执见 `.runtime/bizatlas-v2/l5-specialty-ci-oci/bizatlas-v2-oci.jsonl`。 [V2 CI](https://github.com/lirji/BizAtlas/actions/runs/47025238086)

使用已核验的 Java 21 制品构建两个独立镜像。可加 `--platform linux/amd64` 或 `--platform linux/arm64` 选择目标平台。构建上下文只包含所选 JAR，脚本返回镜像标签、镜像标识、JAR SHA-256 和架构。

```sh
python3 v2/scripts/build-runtime-image.py catalog-service
python3 v2/scripts/build-runtime-image.py gateway
docker compose --env-file /path/to/restricted.env -f v2/runtime/compose.yaml up -d --wait --wait-timeout 350
docker compose --env-file /path/to/restricted.env -f v2/runtime/compose.yaml down
```

按 `v2/.env.example` 中的容器变量填入生成的镜像标签、容器可访问的 OIDC 和受限目录库、容器用户可读的冻结目录快照。目录服务接入现有 dev-infra 网络，只有网关向宿主回环发布 18841。两个服务均以非 root 运行，根文件系统只读，容器就绪检查通过后才启动网关。 [Compose 定义](../../../v2/runtime/compose.yaml)

本机实际构建 ARM64 镜像并校验两个制品 SHA-256。Compose 经真实 MySQL 装载 175 个 R81 模块。网关拒绝未认证和缺 scope 请求，允许授权请求回读精确摘要。停止目录容器后网关仍就绪并返回受控 503，重启目录后同一请求恢复。冷启动复验修正了挂载选项的 YAML 表达和就绪预算，并为本机已用尽的 Docker 默认地址池选择无冲突专用子网。若宿主网段重叠，可配置 `BIZATLAS_V2_CONTAINER_SERVICES_SUBNET`。本机证据为 `.runtime/bizatlas-v2/oci-foundation-r81.log` 及同名 `-receipt.json`。

### 只读规划容器演练

运行配置复用 `v2/compose.yaml` 的隔离 MySQL，并通过 [规划运行覆盖](../../../v2/runtime/compose.planning.yaml) 启用固定私网服务名 `mysql`、`authority` 及 `planning`。只读规划容器只接受 `mysql:3306/bizatlas_v2_planning_*` 的 JDBC 连接及 `http://authority:18814` 的证据读取。Authority 只在内部网络监听，规划的宿主端口默认是回环 `18842`。两个服务以各自 SELECT 账号运行，Authority 治理写入关闭，规划容器拒绝启动写入模式。宿主机规划原有回环读、写和库名约束继续由同一启动入口验证。

在独立资源窗口从同一冻结候选构建两个 OCI 制品。在受限配置文件中填入对应的 `BIZATLAS_V2_CONTAINER_*_IMAGE`、容器可访问的隔离 OIDC issuer、各库凭据和 MySQL 专用回环端口。指定与现有环境不同的项目名并确认私网网段不冲突。三容器默认硬内存上限合计 1,856 MiB，预检时再计入同一 Docker 的常驻工作集和保留预算。启动 MySQL 后，从同一发行恢复独立的 `bizatlas_v2_authority_planning_rehearsal` 和 `bizatlas_v2_planning_rehearsal`，按[影子库和身份绑定说明](../../../v2/README.md)配置两个库的同一隔离发行者及主体。使用独立维护凭据完成恢复，再以各库仅有 SELECT 权限的服务账号启动应用。

```sh
planning_compose=(docker compose -p bizatlas-v2-planning-rehearsal --env-file /path/to/restricted.env
  -f v2/compose.yaml -f v2/runtime/compose.planning.yaml --profile isolated-db --profile planning-read)
"${planning_compose[@]}" config --quiet
"${planning_compose[@]}" up -d --wait mysql
# 恢复两个隔离库并核对 SELECT 账号后启动应用。
"${planning_compose[@]}" up -d --wait --wait-timeout 350 planning
curl -fsS http://127.0.0.1:18842/actuator/health/readiness
"${planning_compose[@]}" down
```

窗口内用隔离 issuer 签发的 `planning.read` 令牌核对所属项目、精确版本及工作空间权限，再验证缺少权限和 Authority 停止时的受控行为。当前配置及限定寻址已通过静态检查和离线模块测试。容器内真实身份、MySQL 数据回读和失败恢复待该资源窗口验证。

### 独立拓扑采样验收

在 Linux 独立窗口开机前，使用目标 Compose 文件、项目名和全部验收 profile 展开一次规范配置。预检从实际启用的服务、副本数和硬内存限额计算总预算，同时核对全部应用和依赖角色、专用网络、命名卷及回环端口。环境变量只经过管道，回执仅保存服务、限额和失败位置。下列命令中的候选 Compose 文件应由该次目标环境提供。

```sh
set -o pipefail
docker compose -p bizatlas-v2-rehearsal --env-file /path/to/restricted.env \
  -f /path/to/candidate.compose.yaml config --format json \
  | python3 v2/scripts/sample-runtime-topology.py --preflight --compose-plan - \
      --reserve-mib 1024 --minimum-cpus 8 --output /path/to/topology-preflight.jsonl
```

当基础预览配置仅提供 Gateway 和 Catalog 且仍连接 dev-infra 时，完整拓扑预检会明确列出缺少的角色及共享网络。正常的两服务预览仍使用前一节原有入口。

在独立资源窗口把每个业务应用及 Web 分别登记成独立容器。应用角色须匹配实际 Compose 服务标签，例如 `catalog` 或 Maven 模块名 `catalog-service`。运行预检及长时采样均传入获准的 `--isolated-project`。采样逐点检查容器身份、外部网络成员、宿主端口绑定、重启、OOM 及硬内存限额。只有最终产生 `complete` 且 `isolationVerified` 为 `true` 的回执可用于该阶段的资源验收。未指定项目的采样用于资源诊断。数据用途、业务结果及中间件容量继续按原门禁记录。 [采样脚本](../../../v2/scripts/sample-runtime-topology.py) · [容量验收](CAPACITY_VERIFICATION.md#全拓扑采样与两小时混合窗口)

### 本轮容器和宿主机复验

`693c42f` 的 V2 主线 CI 核验十个 `linux/amd64` 镜像。当前本机九服务及对账执行器用新制品重新完成只读拓扑，网关在目录停机时返回 503，重启后回读原 R81 结果。八服务 OpenAPI 共 28 个操作。回执为 `.runtime/bizatlas-v2/product-model/nine-process-regression/receipt.json`。 [主线 CI](https://github.com/lirji/BizAtlas/actions/runs/47038365374)

本机尝试运行 Gateway、Authority、Search、Assistant 的隔离容器读链路。首次在默认 Docker 地址池无法分配网络。改用独立子网后，创建 Search 容器的调用超时。该组合未取得完整就绪及业务验收，现有 Docker 实测范围为原 Gateway 和 Catalog 容器联调。恢复点为在有独立资源预算的环境运行全服务、业务中间件、身份和故障闭环，进一步把检索及助手当前允许的回环地址接到适用的容器服务地址策略。详细记录在 `.runtime/bizatlas-v2/product-model/container-smoke-retry.log`。 [正式切换门禁](PROGRESS_STATE.md#正式切换门禁统计)

## 浏览器目录预览

为开发预览登记单独的可信 OIDC 客户端，使用授权码、PKCE S256 和 `catalog.read`。回调须与浏览器实际地址一致，如 `http://127.0.0.1:15383/login/oauth2/code/bizatlas-v2-web`。网关使用 `local-static,browser-preview`，从受限配置注入客户端凭据。回环 HTTP 演练时显式开启 `BIZATLAS_V2_WEB_INSECURE_LOOPBACK`。默认要求 HTTPS 回调和受保护 Cookie。

在开发前端进程导出 `VITE_BIZATLAS_V2_WEB_PREVIEW=true` 与 `BIZATLAS_V2_WEB_ORIGIN`，后者指向运行中的回环 V2 网关。使用 `npm --prefix frontend run dev -- --port 15383 --bypass-lock` 启动，访问 `/dev/v2-reference`。预览使用独立回环端口和构建缓存，可与已有 V1 开发服务同时运行。本阶段使用单实例服务端会话。访问令牌过期后重新登录，注销结束预览的本地会话。 [前端架构](FRONTEND_ARCHITECTURE.md) · [浏览器接口](CONTRACTS.md#浏览器目录预览)

通过 Chromium 使用已核对摘要的 Keycloak 26.8.2 原生发行完成授权码登录，检查 state、nonce、PKCE S256、HttpOnly Cookie 以及浏览器存储为空。授权用户经同源网关回读 R81 MySQL 的目录摘要，受限用户登录后读取返回 403。仅带浏览器 Cookie 请求普通 V2 API 返回 401。缺少 CSRF 令牌的注销返回 403，有效注销返回 204，原会话随后无法读取目录。 [Keycloak 26.8.2 官方发行](https://github.com/keycloak/keycloak/releases/tag/26.8.2)

1360 和 390 像素视口实际走查，窄屏无横向滚动，表单可使用键盘。真实停止目录服务后页面显示暂不可用，旧回执收起。服务恢复后重试取得同一摘要。容器身份服务的冷启动及租户导入超出本机演练预算，原生发行使用独立的本机身份库完成浏览器联调。运行证据为 `.runtime/bizatlas-v2/browser-preview-r81.log`、同名 `-receipt.json` 及 `browser-preview-verification/` 中的桌面与窄屏截图。

## 浏览器账号与参考空间权限

V2 `/account` 通过 Authority 回读绑定主体的当前账号及个人、团队和参考空间角色。开启参考成员管理后，具备 `identity.workspace.manage` 且持续拥有参考空间管理权的用户可操作已绑定账号的全局读者资格。权限、策略修订与审计在同一事务提交。

隔离 R81、Keycloak、Authority、Gateway、Resource、真实 PNG 及 Chromium 验证登录回跳、窄屏、退出、未绑定及异空间拒绝。注入审计失败后授权和策略修订一同回滚。同一 Cookie 和 Bearer 对精确成员与 PNG 依次返回 403、200、403，成功图像与原件摘要一致。撤销后重放原授权命令只返回原回执，个人及团队授权保留。运行日志 `.runtime/bizatlas-v2/business-closure/workspace-account/verify-final.log`，回执在 `r81-d473486b/`。 [账号配置](../../../v2/README.md)

## 浏览器首页、全局搜索与术语

启用 V2 知识读侧后，浏览器 `/` 从权威发行读取专题。`/search` 使用同源真实参考搜索，支持专题、指定发行、稳定续页及精确结果跳转。当前授权或查询条件变化导致游标失效时，页面提供重新查询。术语从所选发行的冻结词表读取，支持中文别名及全角英文输入，领域及知识链接保留确切发行和版本。

独立 R81、Keycloak、Gateway、Authority、Elasticsearch 与 Chromium 验证了首页、精确结果、专题、续页、旧游标恢复、搜索 scope 及 390 像素布局。浏览器固定快照中「订单」为 670 条，电商专题 184 条。R81 和 R9 的五个术语及 13 个别名对照日常 V1，撤回后两次历史发行都移除对应知识链接。日志分别为 `.runtime/bizatlas-v2/business-closure/home-terminology-browser.log` 和 `terminology/authority.log`。 [同源知识读取](CONTRACTS.md#浏览器知识使用)

浏览器分面支持空查询全量浏览，以及领域、行业、终端、角色、模式、知识类型、证据和来源。合并同维选项，跨维同时满足。各桶计数覆盖权限复核后的完整匹配集合。R81 实测空查询有 2,327 条，选两类知识得 485 条，再加业务领域得 17 条。36 项真实 HTTP 检查覆盖精确 R80、排序与既有 MCP 一致、游标隔离、实时授权和来源撤销、停机时停止返回结果。浏览器验证分页、清除筛选、窄屏及搜索权限。回执 `.runtime/bizatlas-v2/business-closure/home-facets-browser.log` 及 `search-facets/verify-current.log`，窄屏截图 `assistant-history/stream-browser-e537e435/multi-facet-mobile.png`。

## 浏览器知识管理

保留 V1 日常地址，V2 知识管理使用隔离前端端口和专用 OIDC 客户端。网关启用 `local-static,browser-preview` 及 `BIZATLAS_V2_WEB_GOVERNANCE_ENABLED=true`。设置同源回调、`BIZATLAS_V2_PRODUCTION_ORIGIN` 及已有 Authority 地址。生产服务使用隔离写库并开启草稿写入，知识权威使用独立治理库并开启治理和送审，设置 `BIZATLAS_V2_REVIEW_PRODUCTION_ORIGIN` 指向同一生产服务。

独立前端进程设置 `VITE_BIZATLAS_V2_GOVERNANCE=true` 和 `BIZATLAS_V2_WEB_ORIGIN`，从回调同源的 `/manage` 进入。OIDC 租户按角色授予草稿和治理 scope，并在相应服务库中绑定真实业务身份。回环开发与网关相同安全配置用于本机演练。 [同源 HTTP 契约](CONTRACTS.md#浏览器知识管理)

Chromium 以 1360 和 390 像素视口验证隔离 R81 副本。作者新建草稿，连续保存三版，旧标签页提交返回 409 并保留输入。缺失 CSRF 返回 403，不完整草稿拒绝送审。原 PNG 及许可落生产库，独立审核员从冻结快照读取。探索发行后读者能查权威精确成员，撤回后返回 404。作者仍可查该次审核历史，普通读者不能读取私有稿件，审核员无法枚举其他作者的草稿历史。本地注销后原会话返回 401。浏览器业务请求使用 V2 路径。

回执位于 `.runtime/bizatlas-v2/full-delivery/browser-8ecdad79/browser-receipt.json`。同目录保留桌面编辑及窄屏审核截图，验证日志为 `.runtime/bizatlas-v2/full-delivery/browser-relay.log` 的浏览器部分。V1 对独立 R81 恢复副本执行 17 项测试通过。V2 十制品及 18 项测试通过，含 MySQL 对账。前端默认及 V2 知识管理构建通过。

在独立 Production 与 Authority 库追加审核退回的 17 项 HTTP 核验。作者携带审核 scope 仍不能自行批准其授权外部素材。独立审核员退回，重复命令回读原回执，同键不同理由和直接发行被拒。作者修改原工作稿后重提产生新的冻结快照，旧审核图和修订历史保留。新稿获独立批准后成功探索发行，Outbox 增加一次。回执为 `.runtime/bizatlas-v2/business-closure/draft-base-handoff/exact-base-2e182eed/review-return-receipt.json`。

### 正式卡片复核、发行与撤回

在独立 R81 MySQL、Keycloak、Gateway、Production、Authority 与 Chromium 上，作者完成保存、送审和 PNG 冻结，审核者确认探索发行。隔离候选附明确标识的构拟陈述与来源。缺证据、E1、作者自行复核及只有发布作用域的人员尝试复核均被拒。独立审核者通过键盘提交正式复核。修改证据定位会使旧复核失效。注入审计写入失败后，正式清单、状态和审计一同回滚。

独立发布者在浏览器创建正式 R1。探索头保持原序号。同键同参重读原正式回执，同键异参返回 409。正式原图与探索冻结原图的 SHA-256 一致。测试来源失权与恢复后，正式正文返回 404 和 200，失权时精确原图也返回 404。键盘撤回后两个通道停止披露该版本，作者可回查历史，正式清单保留，Outbox 精确追加一个撤回事件。隔离的四种登录角色和 390 像素审核页均纳入验证。

构拟 E2 用于验收软件门禁。R81 仍缺经实际领域审核的正式候选。该批完成单卡正式写事务，正式关系及编排的联合复核、当前候选的消费者与缓存和 AI 对账仍按独立门禁核验。运行日志为 `.runtime/bizatlas-v2/business-closure/formal-governance/verify-current.log` 和 `verify-delivery.log`，窄屏截图、浏览器与服务回执位于同目录 `formal-0b55c5f1/`。 [正式治理契约](CONTRACTS.md#正式复核与发行演练)

### 浏览器批量导入导出

在独立 V2 Production 库应用 [V003 批量导入迁移](../../../v2/production-service/migrations/V003__draft_exchange_import.sql)。有权作者从 V2 知识管理进入 `/manage/imports`，上传交换 JSON 或 Markdown，查看逐项校验、确认选集和下载批次 JSON 回执。选集确认后，恢复入口继续执行原计划。

隔离 R81 MySQL、Keycloak、Gateway、Production 及 Chromium 实测 JSON 部分成功、页内定位缺失字段与待审关系、Markdown 等价重放和修正后的新修订。模拟回执写入失败，确认单项草稿和审计一起回滚，随后并发恢复只保存一次。核对旧 ETag、缺 CSRF、普通读者、异主和撤权后的拒绝。两次提交合计生成两份工作草稿及两条审计。浏览器只调用 V2，回执在 `.runtime/bizatlas-v2/business-closure/import-browser-acceptance.log`，窄屏截图为 `import-browser-542751ad/import-receipt-mobile.png`。 [批量契约](CONTRACTS.md#浏览器知识管理)

### 浏览器建设工作台

使用独立 Production 数据库与知识管理 OIDC 配置，从 `/workbench` 或 `/manage/tasks` 登记单项和小批次、开始处理、修改任务、关联本人工作草稿精确修订及提交验收。验收由 Authority 核对当前探索发行、模块成员、受控草稿发布和登记分类。撤回后任务保留历史并隐藏发布链接。恢复的旧任务如果已有工作草稿而未登记验收，可继续提交精确验收。

隔离 R81 MySQL、Keycloak、Gateway、Production、Authority 与 Chromium 验证旧深链登录恢复、窄屏、同命令重放、CAS、CSRF、审计失败后的原事务回滚与重试。核对异主、普通读者、撤权、错误模块或发行拒绝以及撤回后的历史与链接。兼容性用例使用一条按 V1 结构构拟的旧任务。日志 `.runtime/bizatlas-v2/business-closure/content-tasks-browser-compat.log`，截图在 `workbench-browser-0d4f50de/workbench-mobile.png`。 [接口契约](CONTRACTS.md#浏览器知识管理)

### 浏览器本机起草

工作台作者确认本次材料获许可后，可调用编入部署配置的本机模型生成其名下的草稿。模型仅收到任务标题、知识类型和本次材料。草稿保留待核内容和 E0 标记，随后仍须由作者核对并人工送审。送审冻结保留标记。

隔离 R81、Keycloak、Gateway、Production、Authority、Chromium 与真实 Ollama `qwen3:8b` 已验证授权、当前所有人、CSRF、原键重放和人工送审。以隔离模型响应验证畸形输出、同任务并行、模型等待时可编辑、审计及草稿写入一起回滚、权限撤销后拒绝保存。SQL 核对两份工作稿和配对审计。日志 `.runtime/bizatlas-v2/business-closure/local-draft-browser.log`，回执在 `local-draft-browser-c52db36d/`。

同一工作台接收已保存助手来源。以此前真实 Ollama 保存的 R81 `INSUFFICIENT_EVIDENCE` 回合核对所有者、原问题、原发行及摘要，随后生成一份 E0 工作稿及配对审计。R81 旧库的 16 个 V1 回合均为 `RETRIEVAL_ONLY`，故 V1 `GAP` 和 `NO_MATCH` 兼容用例以隔离构拟回合验证，使用实际 R81 精确版本及许可来源。生成等待期间撤销来源许可会拒绝写入。另校验同键重放、拒绝跨会话和普通建议、缺失发行、窄屏和 CSRF。日志 `.runtime/bizatlas-v2/business-closure/assistant-production-handoff-delivery.log`，回执在 `assistant-production-handoff-41f636cd/`。

### 从已发行知识起草

同时启用 V2 知识读取及管理，授权作者可从精确知识详情进入修订编辑器，使用原始正文、类型、专题、领域和能力层级。保存及送审保留知识标识、版本和发行号。过期分类、错误版本及无权限的读者没有可提交的修订入口。

隔离 R81、Gateway、Production、Authority、Keycloak 及 Chromium 已验证 `cap.shop.lifecycle@2` 的原文预填、同源保存、同作者重读、审核冻结和无权限拒绝，读取与写入均走 V2。运行回执为 `.runtime/bizatlas-v2/business-closure/revision-entry/browser-revision.log`。

另在两个独立 MySQL 副本，以同一知识编号完成连续五次探索发行。验证新基准、幂等保存、类型和发行匹配、双库角色、工作区隔离、Authority 不可用后恢复和基准撤回。并行批准的稿件中，过期基准发行返回 409，发行头与 Outbox 保持原水位。旧版 PNG 保留原字节，新发行只返回本版图片。64 项 HTTP 断言及 4.07 秒超时回执见 `.runtime/bizatlas-v2/business-closure/draft-base-handoff/exact-base-f7030378/`。作者提取原文、继承内容和历史附件均可从准确的起草基准回查。 [配置与迁移](../../../v2/README.md)

### 图片替换与发行验收

先在 V2 Production 库应用 [草稿图片替换迁移](../../../v2/production-service/migrations/V001__draft_media_replacement.sql)。草稿的图片资源页可选中既有素材，上传带新 UUID 和许可的 PNG。冻结时只接受当前有效图片集。已发行素材由知识权威按精确发行和版本提供。 [运行配置](../../../v2/README.md) · [草稿契约](CONTRACTS.md#工作草稿保存演练)

隔离 MySQL、Keycloak、Gateway、Production、Authority 和 Chromium 验证桌面、窄屏及键盘替换。两次真实探索发行使用同一知识编号和同名不同图。68 项 HTTP 断言覆盖修订、并发替换、幂等、满八图替换、许可、冻结原字节及两次独立撤回。另以两版受控研究包的四份 JSON 和 Markdown 核对撤回输出，旧稿地址和被撤回发行均停止披露。运行回执为 `.runtime/bizatlas-v2/business-closure/replacement-browser-63315bd5/browser-receipt.json` 及同批 `published-media/lifecycle-949131d1/`。

已登记的 R81 PLM 研读图通过隔离 MinIO 版本化桶完成备份、活动对象缺失与同键回灌。实际 Resource API 依次响应 200、503、200，恢复件为 175,794 字节，SHA-256 与原件相同，失权后响应 403。回执为 `.runtime/bizatlas-v2/business-closure/published-media/resource-recovery-65ee1e2f/receipt.json`。全服务跨域灾备和实际切换仍按 T4 门禁验收。 [对象存储验收](RESOURCE_VERIFICATION.md)

## 浏览器知识使用

沿用同源 OIDC 客户端及 Authority 影子库。网关在 `local-static,browser-preview` 开启 `BIZATLAS_V2_WEB_READING_ENABLED=true`，OIDC 客户端及读者角色授予 `knowledge.membership.read`。现行身份绑定和参考空间角色由知识权威 MySQL 复验。前端启用 `VITE_BIZATLAS_V2_READING=true` 并指向独立网关，从 `/map/atlas`、`/map/:topic` 及 `/knowledge/:id/:version?release=<发行号>` 访问。与知识管理同时启用时，知识使用页登录后恢复原浏览地址。 [契约](CONTRACTS.md#浏览器知识使用)

在隔离 R81 MySQL、Keycloak、V2 Gateway 上用 Chromium 从全景进入跨专题导航、系统模块、L0–L3 能力树及精确详情，并打开冻结流程步骤、异常与关系。历史版本和文本差异复查了正确及错误发行。1360 和 390 像素视口验收包含键盘展开和窄屏无横向溢出。已绑定但无读取 scope 的账号、有 scope 但无身份绑定的账号均被拒绝。隔离变更后，撤回节点和精确详情失效，空间授权移除后返回 403，停 Authority 后页面展示可重试的 503。浏览器请求使用 V2 同源路径，Bearer 凭据留在服务端。

系统模块和能力树以发行冻结目录为准。专题只查询自身需要的精确成员。流程按知识版本原有词表中的稳定编码查询，历史版本复用时仍可从 R81 回读。本批属于隔离读侧验收，全部用户任务的状态单列。运行、故障和截图回执在 `.runtime/bizatlas-v2/knowledge-use/`。开启现有 OTLP 选项后已核对 Gateway 与 Authority 的读取父子 Span。 [追踪回执](OBSERVABILITY_VERIFICATION.md#知识使用的网关与权威追踪) · [18 项迁移矩阵](PROGRESS_STATE.md#产品业务迁移统计)

### 能力树收尾验收

隔离 R81 MySQL、真实 Keycloak、Gateway 和 Authority 运行下，在 Chromium 1360／390 像素复测保留的能力树操作。以电商店铺资质审核为入口，用键盘展开，按稳定标识和阅读状态筛选，定位到同一 L3 节点及关联场景。点击精确知识后返回，筛选、节点选择和键盘焦点恢复。旧 `node` 深链、刷新、领域知识筛选、收录专题和同版跨专题链接均通过。回读两个历史版本及差异，错误发行返回 404。现有 V1 地图及能力用例两项通过。

读者和有相同读取 scope 的管理员完成浏览，无 scope 和未绑定主体返回 403。隔离撤回后，该节点及子树从树中隐藏，领域知识及精确详情也同步收敛。撤销参考空间授权返回 403，停 Authority 返回可重试 503，恢复进程与授权后浏览器重试成功，随后八个并发读取继续过滤撤回项。读链路未请求 V1 API，Bearer 凭据由网关持有。

运行日志 `.runtime/bizatlas-v2/business-closure/browser-capability-accepted.log`，截图及进程证据位于同目录的 `browser-bfa1c8ea/`。前端双构建、Java 质量门禁、V2 Maven 十制品及 18 项测试通过，包含真实 MySQL 对账。 [业务状态](PROGRESS_STATE.md#产品业务迁移统计) · [技术验收](TECH_ACCEPTANCE.md#l4-技术验收与业务用例)

### 业务流程收尾验收

流程浏览沿用能力树的独立运行入口。启用参考网关及 Search 已发布知识读路径后，OIDC 客户端允许 `knowledge.search.read`，并向有搜索权限的角色授予该 scope。流程目录及详情按 `knowledge.membership.read` 通过 Authority 读。搜索从同发行的精确引用匹配专题流程，停机时可从目录读取和切换流程。

在隔离 R81 MySQL、Keycloak、Gateway、Authority、Search 与 R81 Elasticsearch 索引快照上，用 Chromium 完成分类筛选、精确搜索进入、横向流程、跨系统泳道、状态流转、异常原文、教学、历史发行和步骤深链恢复。营销示例核对抽奖回执超时应查询原参与意图及权益回补。缺搜索 scope 的管理读者仍可读流程。停止并恢复 Search 后重试成功，教学依据撤回后整步回到流程正文，流程撤回后目录、详情和新查询同步收敛。能力树冷启动的八个并发请求复验通过。浏览器链路只使用 V2 API。

最终日志 `.runtime/bizatlas-v2/business-closure/browser-flow-recheck.log`，相关桌面和窄屏截图位于同目录 `browser-65cc1e43/`。V2 Maven 18 项测试通过，受改动的制品重新打包及静态门禁通过。默认和 V2 前端构建通过，V1 能力树、流程及搜索四条回归通过。搜索证据覆盖业务跳转与故障恢复，独立质量评估继续使用既有基线。 [验收索引](TECH_ACCEPTANCE.md) · [搜索评估](SEARCH_VERIFICATION.md)

### 知识使用端收尾验收

从 `/map/:topic` 进入模块，按分组和关键字筛选并打开概览。模块上下游在打开相应标签时从同一探索发行读取。地图研究包由有权管理员预览并下载 Markdown 或 JSON，读者可以浏览地图。普通读者、缺 CSRF、撤回的依赖或失权的来源分别由同源会话和权威策略处理。下载每次复核时变条件。保留同发行快览、精确知识链接、词表、历史和返回上下文。

知识详情支持继承字段及精确出处、原始正文、关系、历史对比、结构化示例和冻结媒体。`/design` 以同一用途和授权浏览页面原型、系统功能及角色菜单，支持筛选、精确快览和深链。启用 `BIZATLAS_V2_WEB_RESEARCH_MEDIA_ENABLED=true` 时，参考网关可使用 `resource.reference.read` 转发既有研读插图。新发行作者 PNG 由 Authority 读取其审核冻结快照。

最终联合验收采用隔离 R81 MySQL、Keycloak、真实 V2 Gateway、Authority 和 Chromium。R53 检查条件依赖，R9 检查角色菜单，R81 检查目录分页、窄屏和精确导航。用独立的正式发行验收数据核对同号探索和正式隔离、继承及原文差异、冻结 PNG 字节摘要、错发行、授权变化及撤回。正式库继续由 V1 承接。Maven 定向打包及 9 项单元测试、V1 默认和 V2 前端构建、静态设计与错误码门禁通过。联合日志为 `.runtime/bizatlas-v2/business-closure/knowledge-use-browser-release-candidate.log`，截图在同目录 `knowledge-use-a7885fc3/`，正式继承接口回执为 `knowledge-use-shared-resolver-http-final.log`。最后新增的模块依赖及旧地址使用 `knowledge-use-map-dependencies-browser.log` 和 `knowledge-use-map-alias-browser.log` 定向复验。 [业务矩阵](PROGRESS_STATE.md#产品业务迁移统计) · [知识使用契约](CONTRACTS.md#浏览器知识使用)

## 浏览器行业解决方案

V2 业务地图的行业解决方案按探索发行读取。在隔离 R81 MySQL、Keycloak、Gateway、Authority 和 Chromium 上，连锁门店补货调拨与到店自提可打开原模块及注册研究包 `pkg.solution.retail-store-transfer@1`，按所选内容组成预览以及授权 Markdown 下载，并从包内回查精确 `fn.retail.store-transfer.receive@1` 处理部分收货。R9 历史发行显示空目录。普通读者可浏览但下载返回 403，当前审核锚点撤回后相应方案从目录移除。运行回执为 `.runtime/bizatlas-v2/business-closure/industry-solutions/browser-industry-solutions.log`。

进入系统规划时再次按原发行核实方案与专题，预填待确认选型。隔离浏览器实测进入时无项目写入，作者明确保存后才创建项目，并从持久化修订重新打开同一模块。错误专题与方案组合无法预填。回执为 `.runtime/bizatlas-v2/business-closure/industry-solutions/browser-industry-planning.log`。 [规划验收](#浏览器系统规划)

## 浏览器系统规划

前端与网关同时开启知识读取，另启用 `VITE_BIZATLAS_V2_PLANNING=true` 及 `BIZATLAS_V2_WEB_PLANNING_ENABLED=true`。网关设置 `BIZATLAS_V2_PLANNING_ORIGIN` 指向回环规划服务。隔离演练写入还需 `BIZATLAS_V2_PLANNING_WRITE_ENABLED=true`、有 `planning.write` 的角色和 `bizatlas_v2_planning_write_*` 独立库。此库的选定工作空间必须有项目所用固定探索发行。 [规划契约](CONTRACTS.md#规划与历史修订)

隔离 R81 MySQL、Keycloak、Gateway、Authority 及 Planning 的 Chromium 验收通过。作者从 V2 选择同发行的系统、创建项目、查看和保存修订，历史修订只读。核对重复命令、并发修订冲突、跨所有者读取、个人空间缺发行时拒写及读者拒绝写入。会话重连期间保留表单。回执为 `.runtime/bizatlas-v2/business-closure/planning-browser-contract.log`。

规划服务通过 `BIZATLAS_V2_AUTHORITY_ORIGIN` 读取当前授权证据。R81 独立浏览器实测设计依据、精确模块研究包链接、JSON 和 Markdown 下载。撤回 `ux.shop.list@2` 后新生成的方案移除该引用，恢复后可重新读取。异主为 404，缺空间权限为 403，同发行号的个人项目证据为 409。回执为 `.runtime/bizatlas-v2/business-closure/planning-evidence-focused-browser.log` 和 `planning-evidence-http-current.log`。

R81 源副本只有参考空间、探索发行和历史项目。隔离验收额外构造了个人及团队 `EXPLORE` 同号发行、仅有 `FORMAL` 的序号和同号异主项目。Authority 与 Planning 使用各自的 MySQL 库，共通过 40 个 HTTP 断言，覆盖项目归属、绑定不一致、精确空间与频道、实时失权、恢复及 Authority 停止。参考空间历史读取通过复验，账号与参考读者管理的 Keycloak、Gateway、Resource 和浏览器回归通过。该批次只验证带空间身份的项目读取。回执为 `.runtime/bizatlas-v2/business-closure/planning-lane/verify.log` 和 `account-regression.log`。

系统推荐复用 V1 的别名、条款及条件依赖规则。R81 浏览器实测采购应付三单匹配，显式排除仓库收货后显示跨系统冲突和精确依据。打开依据保留表单，改变目标清空过期结果。撤回依赖端后新结果不再返回该关系，采纳推荐仅更新当前表单。V1 在相同 R81 库上五组推荐的 JSON 逐字节一致。回执在 `.runtime/bizatlas-v2/business-closure/recommendation/` 下的 `browser-v2-planning-recommendation.log` 和 `v1-recommendation-parity.log`。该批次 Authority 只验证了参考空间的推荐与设计依据。 [业务矩阵](PROGRESS_STATE.md#产品业务迁移统计)

### 个人与团队固定发行及实时规划授权

隔离 Authority、Planning 分别使用真实 MySQL。个人与团队的探索发行、目录、精确知识及依赖为构拟验收数据，复用 R81 数据模型，刻意使用相同发行号和知识键。66 项签名 HTTP 检查覆盖所属目录、推荐、设计依据、修订历史和参考空间兼容。只在 Authority 授予团队成员即可读取和维护自己的项目。本地仍有旧授权或同名不一致账号时以权威结果为准。权威撤回团队依据后拒绝新项目写入，个人同键仍可读。团队失权后原令牌及幂等旧回执均拒绝，权威停止时写入返回 503。回执 `.runtime/bizatlas-v2/business-closure/final-closure/planning-scope-verified.log`。 [契约](CONTRACTS.md#规划与历史修订)

隔离 Keycloak、Gateway 和 Chromium 补验实际会话中的团队推荐、创建、证据及 JSON 导出、历史只读、窄屏异主拒绝，以及默认个人空间选型和 Markdown 精确引用。保持登录时撤销团队授权，新取导出资料返回 403。个人和团队使用明确标注的构拟目录及知识。回执 `.runtime/bizatlas-v2/business-closure/final-closure/planning-browser-final.log`，桌面及窄屏实图在同目录 `browser-8894157f/`。私人知识包正文和附件仍按独立权限待验。

## 助手启动与故障回放

在七服务模式真实启动并就绪。相同 JWT 由网关和助手校验，未绑定主体由知识权威拒绝。一次 R81 PLM 图谱答复经过实际 Ollama，并额外等待一个有界的演练延迟。请求历时 14.57 秒，只调用一次模型，返回两条带引用的实际关系。

停止本次助手进程后，网关返回 503 和 `ASSISTANT_UNAVAILABLE`，目录和图谱继续读到 R81。再停止七服务运行，V1 日常入口回读 R81。证据为 `.runtime/bizatlas-v2/gateway-assistant-r81.log` 与 `gateway-assistant-r81-receipt.json`。

## Nacos 参考路由

向本机启停器提供 `SPRING_PROFILES_ACTIVE=nacos`，并注入 Nacos 地址、业务账号及独立命名空间。网关在该模式通过固定服务名发现目录、搜索、图谱、资源和助手。权威服务继续在后端回环地址上检查精确引用。参考和助手仍按同名启动模式启用。CLI 与 MCP 标准流本身无需注册。

实际七服务启动完成，Gateway、目录、搜索、图谱、资源和助手在真实 Nacos 注册。经网关回读 R81 搜索、原 PNG 和带两跳引用的真实模型结果。将搜索停掉后返回 503，在 18913 以原服务名重新注册后，网关自动恢复。首次本机停机等待 12 秒超时，Nacos 下线先等待约 10 秒。启停器扩大优雅停止预算至 30 秒，复验清空了本次进程账本，V1 日常入口仍回读 R81。证据为 `.runtime/bizatlas-v2/gateway-nacos-reference-r81.log` 和同名 `-receipt.json`。 [Nacos 服务发现](https://sca.aliyun.com/en/docs/2025.x/user-guide/nacos/quick-start/)

## 私人规划知识包

在隔离的个人及团队发行上以实际 Keycloak、Gateway、Planning、Authority、MySQL 和 Chromium 验证预览、JSON、Markdown 及精确原图。八组浏览器断言覆盖所有者、获许团队只读者、异主、参考空间主体、同号同键跨空间隔离、当前来源失权及冻结依赖缺失。规划项目及授权按既有系统规划路径验收。证据见 `.runtime/bizatlas-v2/business-closure/private-packs/browser-0889faa1/receipt.json`。

## 正式编排读侧隔离

隔离 MySQL 和签名 OIDC 环境复验旧探索示例及草稿编排在正式频道不可见，同一正式清单只读发布态内容，关系来源撤权后保留两端仍可读的卡片。符合要求的构拟卡片可由独立审核人通过，含未经联合复核的关系或编排的清单拒绝单卡发行。拒绝时无新清单或审计写入。真实领域核验继续执行 E2 门禁。证据为 `.runtime/bizatlas-v2/business-closure/formal-governance/formal-read-7e9f731a/receipt.json`。

### 正式关系与集合联合复核

隔离 MySQL 实测一张卡、一条 E2 精确关系和一个集合共同提交、独立复核与发布。23 个 HTTP 检查覆盖当前权限、提交人禁止自审、旧回执重放、旧复核随证据定位变化失效、审计故障回滚、原命令重试、联合成员随下一发行承接、卡片撤回后两端关系消失及同一撤回事件和策略修订。真实 Keycloak 和 Chromium 实测四个账号，分别完成原审核深链登录恢复、作者提交、390 px 独立审核、发布者发行和读者拒绝。另复验历史正式清单仍拒绝未经受治理流程的组合。证据见 `.runtime/bizatlas-v2/business-closure/remaining-four/` 下 `formal-joint-4fd730a3/receipt.json`、`formal-web-1c126019/browser-receipt.json` 和 `formal-read-regression.log`。后续继续目录、地图、菜单及知识包联合发行，以及在线正式来源的完整撤回链路。全部数据为构拟工程用例。 [同次撤回读回](RECONCILIATION_VERIFICATION.md#正式联合发行撤回的跨投影回执)

本轮以构拟卡、关系及嵌套集合复验分工、变更后的独立复核、审计写入回滚及后续发行。第三项候选在此前版本被旧清单的已撤回关系阻塞、返回 422。修正后正式序号 4 含新卡，R3 保留原关系及集合的历史成员，R4 移除其已撤回依赖。领域审核者、内容负责人和发行员用原令牌撤权后无法重放相应命令。证据 `.runtime/bizatlas-v2/business-closure/final-acceptance/formal-post-withdrawal-verified.log`。领域核验仍需获准的真实候选和独立复核。

V2 产品建设批次复验两次真实 Authority/MySQL 正式发行。第二次集合的嵌套组同时引用本次新增关系和上一发行的精确关系。探索状态关系不具备资格。复用关系的来源失效或定位修改均阻止发行，完整重提及独立复核后才能原子发布新清单。回执也核对审计写入失败回滚、撤回事件及正式读侧关系收敛。候选和证据均为构拟。详见 `.runtime/bizatlas-v2/product-completion/formal-joint-8857dd67/receipt.json`。

### 两条新增关系与两个集合

隔离 Authority 与 MySQL 复验同一审核单联合发行两条新增关系和两个集合，并复用一条先前已正式发行的精确关系。其间验证缺集合、重复稳定标识、撤销来源、改动证据、命令重放及原事务回滚。发行后核查只读关系和撤回，历史单关系、单集合契约兼容。演练输入为合成资料，真实 E2 待领域人员确认。 [联合复核契约](CONTRACTS.md#正式复核与发行演练)

## 组织账号与 Production 授权

两个隔离 MySQL 库与实际 HTTP 制品验证 13 项操作。新账号登记、身份运营 scope、参考空间与团队管理员双判断、命令重放与绑定冲突均按契约处理。领域不存在与跨团队拒绝。在 Production 保留过期管理员副本的情况下，同一令牌只有 Authority 当前编辑授权时才能读取工作列表，撤回后立即拒绝下一次访问。回执见 `.runtime/bizatlas-v2/business-closure/remote-ai/organization-0bd302c8/receipt.json`。

真实 Keycloak、Gateway、Authority、Resource、MySQL 和 Chromium 已补验账号页的团队授权。54 条授权以 50 和 4 两页完整回读。管理员登记已核对主体，团队管理员用窄屏入口授予及撤销编辑。验证同键回放、CSRF、跨团队、独立身份运营 scope、保护当前管理员、参考读者事务回滚和精确 PNG 撤权。两类命令各留下 3 条审计，策略推进 5 次。源库修订一致，无 V1 API 请求。Production 同令牌实时失权复验通过。证据位于 `.runtime/bizatlas-v2/business-closure/remaining-four/r81-6c2e7021/` 及 `organization-production.log`。其余领域角色跨业务授权仍待验。

在真实 Keycloak、Gateway、Chromium 与隔离 MySQL 上验证参考空间治理授撤、团队 54 条授权分页、桌面和窄屏键盘、同源 CSRF 与注销。Authority 与 Production 的独立 MySQL 回执验证全域内容负责人创建并开始本人任务、原键重放、团队隔离和草稿拒绝。撤权后同一令牌不能列出、修改或重放任务，任务及审计条数保持一致。证据位于 `.runtime/bizatlas-v2/business-closure/final-acceptance/` 的 `organization-browser-retry.log`、`content-owner-final.log` 和对应隔离回执。

产品建设批次使用两个隔离库完成 32 项真实 HTTP 检查。团队内容负责人仅持甲领域时，目录只提供甲领域，可以登记批次并开始处理，跨领域写入和无分类旧路径被拒绝。追加乙领域再撤销甲领域时，同一令牌仍可查看乙领域，甲领域详情、修改和命令重放均不可用。旧版 Authority 权限契约保留全域口径。详见 `.runtime/bizatlas-v2/product-completion/production-a2209cc9/receipt.json`。团队审核、发行以及团队知识的精确交付验收仍待接续。

真实 Keycloak、Gateway 和 Chromium 从账号进入团队工作台，1280 px 页面完成授权分类、批次创建和开始处理，390 px 页面核对授权分类及窄屏展示。参考空间越权返回 403，浏览器未接触原 Bearer，未请求 V1 API。回执和页面留存位于 `.runtime/bizatlas-v2/product-completion/workbench-88f4458c/`。

## 移除本机生成服务后的资源边界

V2 Compose、JAR 与按能力启停的运行脚本均不再要求本机推理进程、模型权重或其健康检查。隔离候选草稿实测 Assistant JVM 使用 `-Xmx192m` 和两颗逻辑处理器的演练配置。现有参考配置中的 Elasticsearch 固定 512 MiB 堆、Neo4j 上限 512 MiB 堆及 256 MiB 页缓存、Authority 与 Production 每实例最多六个数据库连接，继续沿混合负载验证。运行少量服务时选择已有分项配置。当前只有无需本机模型的启动及业务回执，整机内存、CPU 和长期容器负载尚无同条件前后对照。

## 团队审核、发行与任务交付

两套隔离 MySQL、Authority 和 Production 跑通团队工作稿、草稿修订关联、分域送审、独立审核、模块探索发行及工作台验收。原命令重放取得同一回执。另一领域审核者查看不到该审核，作者本人不能批准，编辑权限不会放宽工作台的领域范围。选错模块或草稿修订不能登记交付。撤回后保留历史任务，停止披露已验版本。团队发布与撤回均未进入参考空间出箱。

真实 Keycloak、Gateway 和 Chromium 在 1280 px、390 px 下回读原团队审核版次、模块及交付回执，检查授权入口、窄屏和同源请求。团队管理员可预览、下载当前模块的精确知识包，编辑职责不能取得导出权限。先前发行保留原成员。回执 `.runtime/bizatlas-v2/product-completion-phase2/production-29b5940f/browser-receipt.json`、`production-b9f61821/pack-receipt.json` 及同批 `team-release.log`。

正式单组选集还经过新旧 Authority 更换验证。旧制品保存的提交及独立复核在新制品启动后可按原键重放并发行。回执 `.runtime/bizatlas-v2/product-completion-phase2/formal-joint-7dd8e092/receipt.json`。

## 集中收尾的隔离环境复验

V1 日常入口 `15173` 和数据库的探索发行均回读 R81，种子回执为 `7ff4a49ce487607a`。在独立 `33312` MySQL 中验证助手、对账升级和正式撤回可见性。搜索 84 题工程复验期间隔离 MySQL 因内存不足退出 137，Docker 标记 `OOMKilled=true`。原隔离实例已恢复健康，临时搜索账号已锁定。证据 `.runtime/bizatlas-v2/engineering-closure/` 下 `v1-stable.log`、`search-isolated-window.log` 和 `acceptance-mysql-recovery.log`。

主线代码 `88a83dc` 的 CI 通过十个 `linux/amd64` 非 root OCI 制品的容器内 JVM 和 JAR 摘要校验。本机通过当前 Gateway 的 ARM64 校验，顺序重建全部 ARM64 制品超过 600 秒。目标全服务联动、持续读写、资源、高可用、备份恢复和正式写入交接继续按预演门禁执行。 [V2 CI](https://github.com/lirji/BizAtlas/actions/runs/47254921016)

## 独立团队工程验收

已实际回读组织管理员、内容负责人、作者、独立审核、发布及读者共六类账号。在 1280 px 或 390 px 浏览器检查账号页的团队入口、管理员操作和角色差异。78 项 API 回执覆盖同令牌撤权和跨域拒绝。账号页回执位于 `.runtime/bizatlas-v2/independent-acceptance/roles-browser-2c4b63d3/browser-roles.json`，同目录保存角色截图和双库 `receipt.json`。具名团队试点、按角色走完整任务组合和目标多实例会话继续验收。

隔离 Keycloak 以一次性测试 realm 签发真实访问令牌。Authority 与 Production 使用独立 MySQL Schema。初始只引导系统管理员，剩余成员经组织登记 API 建档，按现有业务角色授权。Production 的身份投影由演练显式装载同一组主体映射。一次性账号只用于工程验收，环境在验证后停止。

| 工程身份 | 实际业务角色和验收 |
| --- | --- |
| 系统管理员 | `ADMIN` 与组织运营 scope。登记成员，授权及撤权。普通读者对建档返回 403。 |
| 分域作者 | `EDITOR` 使用现有团队编辑权限创建本人归属业务域的工作稿。只有作者权限时送审被拒。当前团队编辑授权为全空间，不应描述成角色级分域写入。 |
| 内容负责人 | 权限 `CONTENT_OWNER` 按业务域变更，跨服务验证任务范围、原令牌失权及旧命令无法重放。显式建立本人草稿并送审时还需 `EDITOR`，无法代投另一作者的私有草稿。 |
| 独立审核人 | `REVIEWER` 按领域查看和决定，其他领域审核人无法访问。本人送审单拒绝自审。 |
| 发行人 | `PUBLISHER` 校验模块，发行精确版本，重试回读原回执，再撤回。审核人调用撤回被拒。 |
| 普通读者 | `READER` 可以读取团队工作空间上下文。读者无法打开作者草稿或治理审核，撤销角色后同一令牌的工作空间列表立即收窄。 |

一共 78 项登录、授权和跨库 HTTP 回执，含一个其他领域对照主体。浏览器授权及真实原件回放沿用既有回执，见上文组织账号验收。本轮六类身份以真实 OIDC 及 API 执行。证据位于 `.runtime/bizatlas-v2/independent-acceptance/roles-final.log` 和 `production-88e60a98/receipt.json`。真实团队试点的具名角色、操作回执及评价由业务方独立记录。 [业务方操作入口](PROGRESS_STATE.md#独立验收的业务方操作清单)

### 个人项目验收组织

在隔离 V2 环境创建临时 Keycloak realm 和独立团队工作空间，名称可用 `BizAtlas V2 个人工程验收`。以实际 realm issuer 加 OIDC `sub` 绑定主体，Authority 写入隔离库，Production 通过同一发行者、互相独立的身份投影读回。浏览器由 `/account` 进入成员管理，`/workbench` 进入验收任务，送审回执进入 `/manage/review/{reviewId}`。用上表六个工程身份依次完成登记、角色授予、同一任务和草稿、送审、独立审核、发行、只读、撤权。单人开发可分别操作这六个测试主体，重点核对作者自审、范围外审核、读者写入、撤权后的同令牌请求和旧命令重放均会拒绝。 [隔离账号入口](../../../v2/README.md) · [角色及 scope 契约](CONTRACTS.md#组织账号和应用角色)

工程验收回执记录 realm、空间、角色、精确候选、测试任务和失权结果。业务试点另记实际组织、业务责任人、各具名操作员的职责和签收日期。领域审核人与候选作者分离，搜索或助手独立评审人须未参与对应调优。E2 优先处理部分退款和优惠叠加，试点在 V2 隔离空间发起送审，实际工单号生成后才有评审链接。 [首批正文及签收](E2_REVIEW_CANDIDATES.md#签收入口)
