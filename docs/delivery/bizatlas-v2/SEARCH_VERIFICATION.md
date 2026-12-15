# R81 参考目录检索验证

P1.5 固定 P1.4 检索回执及人工选证。选卡和召回策略不变，修订不增加检索覆盖。 [P1.5 局部修订复核](P15_REVIEW.md)

P1.4 复用 K 四卡并固定搜索结果。新组人工选证只检验生成，不能推算搜索覆盖。 [P1.4 业务条件核验](P14_CONDITIONS.md)

P1.3 复用冻结 ES 与 BGE/Qdrant 回执。标题重排在开发、独立集分别覆盖 40/54 和 35/42 个原指定引用。独立选卡对照不改全局排序。 [P1.3 同卡实验](P13_ORACLE.md)

R83 独立词法 Recall@4 / @20 为 61.76% / 83.82%。复用同一 ES 回执核验向量、图谱及助手补证，未修改全局排序。J 全量 HTTP 回归未完成。 [P1 第二阶段](P1_EXPERIMENTS.md)

R83 热点轮转、分面和增长档的混合读数已按请求路径拆分。不得将构拟增长项用于召回质量统计。 [第六批分组实测](CAPACITY_VERIFICATION.md#r83-第六批分组容量实测)

R83 第五批记录了同题复读时选集被淘汰的证据，以及候选成员、分面、ES 取回与浏览器分页的前后对照。 [第五批验证](PERFORMANCE_PLAN.md#第五批--宽词成员核验与选集复用)

R83 宽词 34 题重复读取及 D02 追加样本已按实际分面选集复用状态拆分。 [第四批验证](PERFORMANCE_PLAN.md#第四批--助手取证与宽词分段)

独立 Java 21 搜索进程使用同一冻结 R81 来源摘要及 175 个模块。Lucene 10.3.2 建立本机索引，Elasticsearch 9.4.8 使用对应的 SmartCN 插件。主路径使用 BM25 匹配标题和摘要。MySQL 基线由目录服务执行原样词项匹配，通过 Spring HTTP Service Client 转交原 JWT，由目录服务重新验签。各路径返回相同格式的精确发行、源摘要和有序模块键。 [HTTP 契约](CONTRACTS.md#参考目录搜索) · [Lucene SmartCN](https://lucene.apache.org/core/10_3_2/analysis/smartcn/index.html) · [Elasticsearch SmartCN](https://www.elastic.co/docs/reference/elasticsearch/plugins/analysis-smartcn)

| 检索词 | 专题 | 预期模块排名 |
| --- | --- | --- |
| PLM 工程变更 | 制造业 | 1 |
| 设备维修 复机 | 制造业 | 1 |
| 有限产能 排程 | 制造业 | 1 |
| ITSM 服务目录 | IT 服务管理 | 1 |
| 应用发布 | AI 应用平台 | 1 |
| 波次出库 | 仓储管理 | 1 |

三种引擎均通过六个目标的 Top 1、令牌及 scope、请求结果上限、未知发行、专题过滤、空结果和重复结果顺序。题目以已知模块为目标，AI 固定八题、盲测和历史发行全文还需另行评估。

| 逐次请求，每种 36 次 | p50 | p95 | p99 |
| --- | ---: | ---: | ---: |
| Lucene 本机 | 4.87 ms | 6.33 ms | 7.43 ms |
| Elasticsearch 本机 | 10.13 ms | 16.53 ms | 18.69 ms |
| MySQL 8.4 经目录服务 | 35.14 ms | 155.36 ms | 240.12 ms |

这组测量包括 HTTP 和各自调用路径，数据量为 175 个模块，单客户端，先完成授权和检索预热。MySQL 路径含服务调用和当时共享容器负载；这些数据用于开发回归记录。并发、5000 到 50000 知识项以及 V1 性能对照另测。

## 日常 R81 索引初始化

在日常运行器的 `up-controlled` 之后，使用同一候选的 R81 快照和目标容器实际发布的 Elasticsearch、Authority 与 Keycloak 回环地址。两个重建命令验证目标项目和受控写入状态，分别安装目录与全文别名。全文凭据文件仅所有者可读，内容为目标 Realm 登记的 `bizatlas-v2-reference-rebuild` 独立客户端密钥。Elasticsearch 管理凭据通过 `BIZATLAS_V2_ES_ADMIN_USER` 与 `BIZATLAS_V2_ES_ADMIN_PASSWORD` 注入，保存在本轮私有运行目录。全流程使用词法索引。

```sh
python3.14 v2/scripts/rebuild-reference-search.py "$cutover_assets/catalog.json" \
  --daily-project "$cutover_project" --origin "$cutover_es" --namespace daily
python3.14 v2/scripts/rebuild-reference-cards.py \
  --daily-project "$cutover_project" --keycloak "$cutover_keycloak" \
  --rebuild-secret-file "$cutover_rebuild_secret_file" \
  --authority "$cutover_authority" --origin "$cutover_es" \
  --namespace daily --sequence 81 --expected 2327
```

保存目录与全文回执。R81 目录 `bizatlas-v2-daily-reference-r81` 预期为 175 项，全文 `bizatlas-v2-reference-sandbox-daily-r81` 预期为 2,327 项。全文回执记录策略修订与逐文档内容摘要。两个命令均在切换别名后复验实际目标和数量。随后从同源浏览器使用已批准账号回读基础搜索、精确详情和原图。

已经取得真实读者短期 Bearer 时，可将其保存在所有者私有文件并额外核对容器内的 Elasticsearch、Neo4j 与 MinIO 结果。角色权限及浏览器登录按日常项目实际回执验收。

```sh
python3.14 v2/scripts/verify-reference-release.py \
  --daily-project "$cutover_project" --keycloak "$cutover_keycloak" \
  --reader-token-file "$cutover_reader_token_file" --gateway "$cutover_gateway" \
  --catalog "$cutover_assets/catalog.json" --module module.manufacturing.plm-change \
  --graph "$cutover_assets/graph.json" --resources "$cutover_assets/media/manifest.json" \
  --resources-sha256 "$cutover_media_sha256"
```

## 重建和回退

验证使用官方 Elasticsearch 9.4.8 aarch64 原生发行，校对制品和插件 SHA-512，服务端回报 Lucene 10.4.0。从同快照两次重建索引，每次核对 175 条和发行来源摘要，再以原子别名操作切换到单一版本，最后回退并再运行检索。Java 服务使用只能读取该别名的短期 API Key。旧索引保留用于核对和回退。

证据在 `.runtime/bizatlas-v2/` 的 `search-lucene-bench.log`、`search-mysql-r81.log`、`search-es-native-r81.log` 与 `search-lucene-r81/r81-lucene-browser.png`。 [Elasticsearch 别名](https://www.elastic.co/docs/manage-data/data-store/aliases)

## 目录关键词与向量融合

使用本机 Nomic 768 维嵌入构建专用 R81 索引。切换前核对 175 条同发行、同来源、同模型摘要的向量。查询使用相同模型及相应前缀，kNN 先过滤发行、来源、专题和模型摘要。启用时以关键词优先的名次融合整合候选。模型不可用或摘要不匹配时回到本次已校验的关键词结果。 [Elasticsearch kNN](https://www.elastic.co/docs/solutions/search/vector/knn) · [Nomic 任务前缀](https://huggingface.co/nomic-ai/nomic-embed-text-v1.5)

初次融合将一条 PLM 改写题的目标从第 2 降到第 4。保留关键词前两位后复验 10 条测试，六条原词题均为 Top 1，三个业务改写题的目标排序与关键词一致，无关术语没有候选。通过回环观察点确认实际 Elasticsearch 收到并完成关键词与 kNN 两个请求。当前样本尚未显示排序收益，融合配置默认关闭。日志为 `hybrid-search-r81-final.log`，两次结果对照为 `hybrid-search-r81-rrf-initial.json` 和 `hybrid-search-r81-receipt.json`。

## 精确卡片取证

权威端按独立投影 scope、活跃身份绑定和当前空间权限读取 MySQL 派生索引文本。每次返回精确发行、知识版本、输入摘要和披露修订，并禁止缓存。实际对照原 R81 卡片与探索发布的第二版。普通成员 scope、未绑定身份和错误发行收到拒绝。读取开始后若有精确版本正在撤回，调用等待约 1.80 秒并返回 404，无关 R81 卡片仍可读。证据为 `.runtime/bizatlas-v2/search-document-authority-r81.log` 及同名 `-receipt.json`。 [权威接口](CONTRACTS.md#权威精确成员检查)

## 发布事件增量索引

用 `v2/elasticsearch/knowledge-publication-index.json` 建立独立 `bizatlas-v2-knowledge-sandbox-*` 索引。为投影器发放仅限该索引的 `create_doc` 和 `read` API Key。配置实际回环 Elasticsearch、权威、RocketMQ，注入带 `knowledge.projection.read` 的内部令牌后运行 `search-service` 制品的 `consume-publication` 命令。索引保存精确发行、知识版本、原输入摘要、事件及搜索文本。索引新建成功或同一精确正文已存在后才确认消费。 [发布事件](../../../v2/knowledge-authority/events/knowledge-version-published-v1.schema.json)

在真实 RocketMQ 中消费本次探索发布的第一版。先验证错误 scope、Elasticsearch 失联均保留待消费状态和空索引。恢复后核对 Elasticsearch `_source` 的事件及 MySQL 摘要。再次物理投递同一事件，仍是一份文档且 Elasticsearch 版本保持不变。证据为 `.runtime/bizatlas-v2/search-publication-consumer-r81.log` 及同名 `-receipt.json`。

## 已发布知识查询

设置 `BIZATLAS_V2_SEARCH_PUBLICATION_READ_ENABLED=true`，指向已建索引，并注入仅授予它 `read` 的 API Key。真实 Gateway 和搜索服务均校验搜索及成员 scope。搜索以中文标题及索引文本召回候选，将同一 JWT 交给权威一次批量核对，最后返回可读的精确引用。

实际测试使用已增量索引的探索第一版。历史清单可查到第一版，后续清单排除第一版。真实事务撤回该版本时请求等待约 2.78 秒后返回空结果，原 Elasticsearch 文档仍可从索引管理侧观察。停掉演练权威进程后，网关返回受控 503，R81 目录检索保持可用。另实测缺令牌、缺 scope、未绑定身份、未知发行和过长搜索词。证据为 `.runtime/bizatlas-v2/published-search-gateway-r81.log` 及同名 `-receipt.json`。 [接口](CONTRACTS.md#已发布知识检索)

## 已发布版本的索引撤回

`consume-withdrawal` 用独立消费组，先从权威确认精确撤回及策略修订，再以 Elasticsearch 文档版本条件移除派生标题、正文及原文本摘要，保留精确失效标记。对已有演练索引应用 `state` 的 `keyword` 映射。撤回执行器使用限定索引的 `index` 和 `read` API Key，原发布执行器可继续用 `create_doc` 和 `read`。治理投递及搜索、图谱消费者可通过 `BIZATLAS_V2_GOVERNANCE_TOPIC` 选择相同的独立演练后缀。

在真实隔离 MySQL 通过 V2 撤回先前发布的版本，事件经单独 RocketMQ 主题到 Elasticsearch。写权限不足时失败，并保留原文档和位点。恢复权限后索引仅保留该版本的失效标记。实际重投相同旧发布和撤回消息，派生正文未重现，Elasticsearch 文档版本保持 2。证据为 `.runtime/bizatlas-v2/search-withdrawal-consumer-r81.log` 及同名 `-receipt.json`。

## 参考知识全文基线

`v2/scripts/rebuild-reference-cards.py` 接收 `--authority`、`--origin`、`--namespace`、`--sequence` 和 `--expected`。权威分页令牌通过 `BIZATLAS_V2_SEARCH_REBUILD_BEARER` 注入。以同一披露修订完成精确分页，验证数量后安装新的 SmartCN 索引。阻断写入后逐条回读完整内容和总数，生成摘要，最后复查权威修订再原子替换别名。搜索进程配置 `BIZATLAS_V2_SEARCH_BASELINE_ALIAS` 后，精确基线使用全文别名，在线发行查询全文别名和增量索引，API Key 对两者均需 `read`。 [分页契约](CONTRACTS.md#权威精确成员检查)

搜索可用 `BIZATLAS_V2_SEARCH_HISTORICAL_ALIASES` 配置至多 32 个额外的历史全文别名，以逗号分隔，每个发行号只能出现一次。读密钥须能读取各个选用的精确别名。在线发行继承 `BIZATLAS_V2_SEARCH_BASELINE_ALIAS` 指定的索引，额外别名仅服务对应的历史请求。

使用真实 Gateway、同一搜索进程与同一个权威演练库并行查询 R73、R80、R81，分别回读部分收货验收、APS 负荷和 EAM 维修成本。R80 查询未返回仅在 R81 出现的 EAM 卡。重复登记同一个发行号时进程拒绝启动。证据为 `.runtime/bizatlas-v2/historical-alias-r81.log` 及同名 `-receipt.json`。

从真实 R81 影子 MySQL 安装 2,327 项，所有 Elasticsearch `_source` 均与权威输入相同。缺正文、错数量及混用策略修订未获安装。真实网关以中文查询 PLM、EAM 和 AI 卡，撤回后立即排除该版本。以新政策修订重建得到 2,326 项，当前别名亦已移除撤回正文。旧演练索引隔离保留，仍需按运行策略执行清理。以同一管理客户端重建原 175 项目录亦通过。证据为 `.runtime/bizatlas-v2/reference-cards-r81.log`、同名 `-receipt.json` 和 `reference-directory-tool-regression.log`。

在线发行 `1000000000` 与 R81 均经真实网关查得 APS 负荷率、EAM 备件及 AI 调用成本三项继承知识。实际生产送审发布的新卡只在在线发行返回。初次合并查询使用分片局部词频，新增卡跌出前 200；改用 `dfs_query_then_fetch` 后实际排名第一。回执为 `.runtime/bizatlas-v2/online-search-baseline-r81.log` 及同名 `-receipt.json`。 [Elasticsearch 搜索 API](https://www.elastic.co/docs/api/elasticsearch/operation/operation-search)

## 候选补召回与授权

索引候选窗口增至 75 项，前一批的可读结果不足时以原排名继续核验，单批至多 25 项且共享五秒权威核验预算。不同 `policyEpoch` 的回执使整次查询受控失败。无命中时仍调用权威，以区分空结果、未知发行和失权。已配置历史全文别名的查询按精确发行号过滤。

真实 Gateway、Elasticsearch 9.4.8 和隔离 MySQL 同时回读 R73、R80、R81。构拟 R73 索引中，31 项同发行无效引用排在合法引用前，另有 30 项 R72 文档误入。经真实网关只返回被 R73 权威确认的合法引用。缺少成员读取 scope 返回 403，未知发行返回 404。运行回执位于 `.runtime/bizatlas-v2/stage2-search-gateway-retry.log` 和 `stage2-search-gateway-receipt.json`。三项 Java HTTP 回归同时覆盖核验中策略修订改变、空候选仍验权、到达请求上限后停止。该改动解决候选被无效版本挤占，中文相关性沿下述实验继续验证。

## 同一全文快照的跨引擎实验

用 R73、R80 和 R81 的已核全文安装回执。实验从回执指定的不可变具体索引读取原卡，在排序后复算完整 SHA-256，再把相同的标题、正文和精确引用装入测试范围的 Lucene 内存索引。两个引擎均使用 SmartCN 和 BM25，以标题三倍权重查询。Lucene 另测 25% 词项覆盖，并记录每题分析后的词项和位置增量。题目、预登记证据和知识 ID 不进入排序逻辑，评估脚本在排序后按题集核对结果。 [Lucene SmartCN](https://lucene.apache.org/core/10_3_2/analysis/smartcn/index.html) · [Elasticsearch SmartCN](https://www.elastic.co/docs/reference/elasticsearch/plugins/analysis-smartcn)

| 语料 | V1 历史前 4／前 6 | ES BM25 前 4／前 6 | Lucene BM25 前 4／前 6 | Lucene 词项覆盖前 4／前 6 |
| --- | --- | --- | --- | --- |
| R73 冻结八题，2,136 卡 | 2/8 · 4/8 | 0/8 · 0/8 | 0/8 · 0/8 | 0/8 · 1/8 |
| R80 独立留出，2,261 卡 | 本次未重跑 | 1/1 · 1/1 | 1/1 · 1/1 | 1/1 · 1/1 |
| R81 独立留出，2,327 卡 | 本次未重跑 | 3/3 · 3/3 | 3/3 · 3/3 | 3/3 · 3/3 |

V1 列引用同一 R73 原题和预定证据的旧业务接口回执。新实验测引擎原始结果，保留逐题原文分词、命中名次和耗时。R73 的另一次模块召回与模型改写组合得到 2/8，属于观察结果后组合的实验值。单纯提高词项覆盖没有提升前四，现网相关性门禁仍未满足。 [V1 原回执](../bizatlas-v1/business-acceptance/results-f02-r81.json) · [模块与改写实验](ASSISTANT_VERIFICATION.md#冻结题证据召回)

词项覆盖试验只将 X02 的预定证据抬至第 5。八题的 16 条预定证据此前均已精确回读。使用题集所列模块做原因定位时，X04、X05、X06、X07 共四题能在该模块成员的前四取得预定证据。这个上限暴露出模块判断和模块内相关性两个缺口。下一轮用权威目录、系统和研究包作候选扩展，同时保留整库路径及独立留出评估。 [全文诊断](ASSISTANT_VERIFICATION.md#冻结题证据召回)

在 JDK 21 构建实验类，再注入仅可读取回执所列具体索引的短期 `BIZATLAS_V2_RANKING_ES_API_KEY`。使用已存在的隔离安装，输出到受限运行目录的新文件。

```sh
mkdir -p .runtime/bizatlas-v2
mvn -f v2/pom.xml -pl search-service test-compile dependency:build-classpath \
  -Dmdep.outputFile="$PWD/.runtime/bizatlas-v2/ranking-classpath.txt"
python3 v2/scripts/compare-reference-ranking.py --origin http://127.0.0.1:19284 \
  --receipt /path/to/r73-install-receipt.json \
  --corpus docs/delivery/bizatlas-v1/business-acceptance/holdout-r73-frozen.tsv \
  --classpath "v2/search-service/target/test-classes:$(cat .runtime/bizatlas-v2/ranking-classpath.txt)" \
  --output .runtime/bizatlas-v2/ranking-r73.json
```

此次实际回执为 `.runtime/bizatlas-v2/stage2-ranking-r73.json`、`stage2-ranking-r80.json`、`stage2-ranking-r81.json`。两侧客户端耗时口径分别为进程内和 HTTP，留作复现定位。网关性能仍以 [容量实测](CAPACITY_VERIFICATION.md) 衡量。

## 全文向量与融合复验

从隔离 Elasticsearch 的不可变索引回读 R73、R80、R81 的全部正文，复验条数及内容 SHA-256。用本机 Nomic 768 维嵌入对标题和正文前 1,400 字编码。试验取 BM25 和语义各前 75 个候选，按相同权重和常数 60 融合。先固定新留出题及预定依据，随后运行比较。预定依据只用于评分。 [新增 R81 留出题](search-holdout-r81.json)

| 查询组 | BM25 前四 / 前 75 命中 | 向量前四 / 前 75 命中 | RRF 前四 / 前 75 命中 |
| --- | --- | --- | --- |
| R73 冻结 8 题 | 0/8 · 5/8 | 0/8 · 1/8 | 1/8 · 5/8 |
| R80/R81 既有 4 题 | 4/4 · 4/4 | 1/4 · 3/4 | 2/4 · 4/4 |
| R81 新留出 4 题 | 0/4 · 1/4 | 0/4 · 2/4 | 0/4 · 1/4 |

R73 有五题在 BM25 前 75 有证据，其中四题排在第 21 至 38，另有一题排第 9。其余三题在两条召回路的前 75 都缺少预定证据，独立重排需要先解决这三题的候选覆盖。融合将 R73 的渠道店铺售后题从 BM25 第 30 提到第 2，同时使旧留出集从 4/4 降至 2/4。当前方案未通过相关性门禁，在线排序沿用现有配置。

本机 R73 首次编码 2,136 张卡用时 63.35 秒。八个查询中，BM25 中位 29.2 毫秒，向量召回 139.9 毫秒，融合 173.3 毫秒。向量排序由离线评估器扫描内存向量，延迟只用于比较本次试验。证据为 `.runtime/bizatlas-v2/l5-search-hybrid.py`、`l5-search-hybrid.log` 和 `l5-search-hybrid-receipt.json`。下一试验优先用已发布的业务词表、系统成员及知识包关系提高候选覆盖，再独立验证 Rerank。

继续用各发行目录所登记的真实系统和精确成员做独立复验。Qwen3 8B 从目录标题选择最多三个业务系统，并生成通用检索词。比较原 BM25、重写全文、系统成员限定和前两位加两条补召回。输入只包含问题、目录标题和原索引。在 R73 冻结八题中，四种方案前四命中依次为 0、2、1、2。保护 BM25 前两位的方案保住既有留出 4/4，新留出仍为 0/4。R73 模型查询中位 2.67 秒。该方案以额外模型开销持平 V1 的 R73 结果，相关性与延迟均待继续验证。证据为 `.runtime/bizatlas-v2/l5-search-structured.log` 和 `l5-search-structured-receipt.json`。

## 逐查询检索诊断

在同一安装回执上用 `compare-reference-ranking.py --diagnose` 扩展到前 75 候选。回执逐题记录 ES 索引字段词项、精确证据匹配分数及排名，同时回读 Lucene 查询词项和相同候选深度。传入 `--v1-receipt` 或 `--answer-receipt` 时，以发行与题集 SHA-256 连接原 V1 及助手回执。实验只读取回环隔离索引，需要目标索引的 read 权限。预定证据仅在排序后用于诊断和评分。 [Elasticsearch 词向量](https://www.elastic.co/docs/api/elasticsearch/operation/operation-termvectors) · [匹配解释](https://www.elastic.co/docs/api/elasticsearch/operation/operation-explain)

| 真实样本 | 精确证据存在 | ES BM25 前四 / 前 75 题命中 | Lucene BM25 前四 / 前 75 | ES Recall@75 |
| --- | --- | --- | --- | ---: |
| R73 冻结 8 题 | 16/16 | 0/8 · 5/8 | 0/8 · 5/8 | 31.25% |
| R80 与 R81 既有 4 题 | 7/7 | 4/4 · 4/4 | 4/4 · 4/4 | 100% |
| R81 新留出 4 题 | 4/4 | 0/4 · 1/4 | 0/4 · 1/4 | 25% |

R73 预定证据均能匹配。11 条排在第 75 之后。X01、X07、X08 在前 75 完全没有预定证据。X08 的两张证据卡标题与问句均无共同词项，正文分别命中四个、三个词项。R81 新留出中 V2F02 在第 32，另外三题的证据有匹配但出窗。Lucene 提高最少词项覆盖的对照路径在新留出前四命中 1/4，R73 仍为 0/8。R73 历史 V1 回执前四为 2/8，历史助手回执八题均未选中预定证据。

报告同时保存 Recall@K、MRR、NDCG、单查询延迟和评估器 CPU/RSS。R73 ES 前 75 查询八次的本次 p95 为 134.12 ms，含回环请求。Lucene 在独立进程内的 BM25 p95 为 86.76 ms，两者覆盖边界不同。证据为 `.runtime/bizatlas-v2/l5-closure-diagnostics.log` 及 `l5-closure-diagnose-{r73,r80,r81,r81fresh}.json`。当前输出能定位索引、词项、窗口、排序及可连接的历史回答证据。向量、图谱、权限拒绝和重排的实时逐站诊断仍待接入，相关性门禁继续 HOLD。

### CJK 段落召回复验

在同一命令追加 `--passage-ranking`，对比全卡 SmartCN 与 CJK 双字分词的段落 BM25。正文按 320 个 Unicode 码点切段，相邻段落重叠 80 个码点。同一张卡只保留得分最高的段落。索引在实验进程内建立，题集和证据口径沿用上表。 [Lucene CJK 分词](https://lucene.apache.org/core/10_3_1/analysis/common/org/apache/lucene/analysis/cjk/CJKAnalyzer.html)

| 样本 | 段落前四命中 | 段落前 75 题命中 | 段落 Recall@75 |
| --- | ---: | ---: | ---: |
| R73 冻结 8 题 | 1/8 | 6/8 | 62.5% |
| R80 与 R81 既有 4 题 | 4/4 | 4/4 | 100% |
| R81 新留出 4 题 | 0/4 | 1/4 | 25% |

R73 前 75 从 5 条预定证据增至 10 条，段落检索进程内 p95 为 30.05 ms。新留出题的前四命中未改善，固定八题仍低于 V1 历史 2/8。本轮将该路径保留为候选覆盖对照，线上配置沿用原排序。证据为 `.runtime/bizatlas-v2/l5-closure-passages-final.log` 及 `l5-closure-passages-final-{r73,r80,r81,r81fresh}.json`。

## 分类评估与段落融合

对 R81 的 2,327 张已核摘要卡片增加 [80 题应用集](search-evaluation-r81.json)。应用集包含新编 32 题及 48 道有来源标记的 V1 历史题。新的五类题分别覆盖精确业务名称、术语缩写、自然语言、跨系统问题、规则和异常。评分程序在同一精确快照解析参考证据。排名程序的输入只含原问题和索引文本。R73 原题和 R81 四道留出题仍使用原文件独立计算。

| 样本 | ES BM25 前四 | Lucene CJK 段落前四 | 两路 RRF 前四 | RRF Recall@75 | RRF p95 |
| --- | ---: | ---: | ---: | ---: | ---: |
| R81 应用集 80 题 | 33 | 36 | 39 | 79.58% | 24.30 ms |
| R73 冻结 8 题 | 0 | 1 | 1 | 50.00% | 12.81 ms |
| R81 既有 3 题 | 3 | 3 | 3 | 100% | 15.09 ms |
| R81 独立留出 4 题 | 0 | 0 | 0 | 25.00% | 19.44 ms |

R81 应用集的 ES Recall@75 为 76.04%。RRF 增益主要来自历史迁移题组的 12/48 到 17/48。新编六道自然语言题三路前四均为零。R73 单用段落路径的 Recall@75 为 62.50%，融合后回落。RRF 用 60 作名次常数，p95 累加回环 ES 请求、进程内 Lucene 查询和融合耗时。索引构建、网关、授权和返回编排另行计量。实验回执为 `.runtime/bizatlas-v2/l5-specialty-fusion-*.json`，每组保留 Recall、MRR、NDCG 和逐题精确引用。 [Elastic RRF](https://www.elastic.co/docs/reference/elasticsearch/rest-apis/reciprocal-rank-fusion)

本机独立模型重排历史实验的 R73 前四为 3/8，p95 54.6 秒，R81 四道新留出为 0/4。模型重排和上述两路融合均为离线对照。网页搜索继续按交互链路预算验收，AI 深度证据检索单独测候选裁剪、模型超时及降级。搜索继续保留 L4。验收还需独立题集、系统和知识包召回以及线上授权路径的同快照质量与并发证据。 [评估入口](../../../v2/scripts/compare-reference-ranking.py) · [助手基线](ASSISTANT_VERIFICATION.md#冻结题证据召回)

同一 `qwen3:8b` 本机摘要复验时，候选窗口从 85 缩到 16，上下文从 24,576 降到 8,192，实验设置 25 秒等待上限。R73 前四 2/8，p95 9.68 秒。R81 留出 0/4，p95 6.14 秒，16 条候选也未覆盖该组的预定证据。十二次均在等待上限内结束。候选裁剪降低了模型耗时，同时丢失一题原重排命中，后续优先改善第一阶段候选覆盖。真实助手回答质量另按证据完整度、答案质量和授权路径实测。回执为 `.runtime/bizatlas-v2/l5-specialty-rerank-16-*.json`。

### 三类检索的验收依据

从同一份 R81 逐题回执重算，RRF 使七题首次证据进入前四，一题退出，整体 p95 从 21.33 增至 24.30 毫秒。跨系统组总数仍为 4/5，其间 `V2R81D22` 从第 3 退到第 8，`V2R81D25` 从第 5 进到第 4。六道自然语言题中可在前 75 找到证据的题从两道增至四道，前四仍是 0/6。统计复用冻结回执，耗时范围仅为检索阶段。

| 场景 | 候选路径 | 当前结果及独立验收 |
| --- | --- | --- |
| 快速关键词 | BM25、已登记别名和字段权重 | 精确名称组两路均为 8/8。按交互延迟、首屏排序及精确发行授权验收 |
| 自然语言 | BM25、CJK 段落等候选路由，在轻量排序前核对版次和用途 | 对照检索能找到更多候选，但自然语言前四和独立题仍缺证据。按类别逐题核对召回、排序和退化 |
| AI 深度业务检索 | 知识包、图谱边和小批候选模型重排 | 先验收候选对证据的覆盖，再比较独立重排、整体回答及超时降级。R73 缩窗试验保留 2/8，R81 新留出仍为 0/4 |

这三类继续沿各自预算评估。默认搜索架构的切换依独立题、在线权限链路和尾延迟门禁决定。

独立重排现已被 V2 助手的实验路径实际调用。使用 R81 既有四道留出题复跑，关闭与开启重排时，返回的前四精确证据均为 0/4。这里的在线助手复验与之前的离线排序结果分别记录。 [同批助手回执](ASSISTANT_VERIFICATION.md#模型提供方与实验重排)

## 浏览器搜索在线质量与尾延迟

本轮通过真实 Gateway、Search、Elasticsearch 9.4.8 和隔离 MySQL Authority，使用与浏览器相同的 `knowledge-page?view=facets` 请求。评测先冻结题集，逐题保留前四精确引用、预定证据名次、分组及题集摘要。页面首批上限为 20 条。质量、HTTP 错误和尾延迟分别保存。 [在线评测入口](../../../v2/scripts/verify-global-search.py)

| `e248a80` 用户路由 | 前四命中 | 前二十命中 |
| --- | ---: | ---: |
| R81 应用集 | 33/80 | 58/80 |
| 其中 R81 新编自然问法 | 0/6 | 2/6 |
| R81 独立留出 | 0/4 | 0/4 |
| R73 冻结题 | 0/8 | 1/8 |

R81 以空白浏览、聚焦关键词、宽关键词及带专题和类型筛选的关键词各测 32 次。在 1 客户端档位，三条关键词路径的 P95 分别为 559、961、920 毫秒。4 客户端档位分别为 1,667、1,318、2,792 毫秒，四条路径共返回 6 次 503。P95/P99 分别按成功样本计算，失败另计。原设计在 20,000 卡、100,000 版本、10 并发读及 1 个导入条件下的全文 P95 目标为 600 毫秒。当前共享本机、R81 规模的短时测量已超过目标，目标规模与混合负载仍待实测。 [原设计目标](../../technical-design/07-部署测试与实施.md)

同一隔离 Elasticsearch 上，分句覆盖实验以原关键词查询保持召回集合，再以标点分句及词项覆盖率加权排序。R81 应用集前四由 33/80 升至 38/80，自然问法由 0/6 升至 1/6，精确名称保留 8/8。按应用集冻结候选后，R81 独立留出前四仍为 0/4，前二十由 0/4 升至 1/4。R73 冻结题前四仍为 0/8，前二十由 1/8 升至 2/8。线上继续使用 BM25，质量门禁待通过。验收目录 `.runtime/bizatlas-v2/business-closure/search-gate/` 中保留 `r81-4a3bb6ca/receipt.json`、`online-e6403e31/lexical-application.json` 和 `ranking-926a5362/lexical-frozen.json`。

分面查询在同一权威事务中完成当前授权和精确成员检查，再以已核版本主键批量读取固定词表及可公开来源。真实隔离网关复用先前浏览器发行的 R1000000000。2,327 项 R81 继承成员与新增版本、目录集合及 Elasticsearch 投影均核对通过。新增知识只在 R1000000000 命中，专题和类型筛选在同一在线发行回读。在线尾延迟两档每条路径各 24 次，192/192 成功。

| 在线探索发行 R1000000000 | 1 客户端 P95 / P99 | 4 客户端 P95 / P99 |
| --- | ---: | ---: |
| 空白浏览 | 1,392 / 3,180 ms | 372 / 382 ms |
| 聚焦关键词 | 691 / 2,714 ms | 168 / 275 ms |
| 宽关键词 | 937 / 1,727 ms | 276 / 392 ms |
| 带筛选的关键词 | 885 / 1,898 ms | 269 / 366 ms |

两档按顺序执行，四条路由均各预热两次，后测的四客户端档位也受先前预热和共享负载影响。单客户端仍有超出 600 毫秒的记录，目标规模与混合负载继续验收。测量位于同一目录的 `online-76c55820/receipt.json`。`authority-optimized-package.log` 记录 Authority 的 9 项 Maven 测试。R81 与 R80 共通过 36 项真实 HTTP 回归，覆盖分面与 MCP 游标、来源撤销、知识撤回、同一令牌失权及权威停机。回执为 `regression-5a8bef2e/receipt.json`。

### 分面路径的增量对照

Authority 对批量成员比对增加稳定标识索引预筛，随后仍按精确版本和当前授权逐条确定成员。在同一事务内通过成员校验的版本主键合并读取分面，保留现有候选和分面行数上限。隔离 MySQL 对照返回相同的 2,328 个成员和 5,042 条分面记录。三轮 `EXPLAIN ANALYZE` 计时总和的中位数，成员复验由 73.70 降至 19.44 毫秒，分面读取由 44.31 降至 22.80 毫秒。计时回执为 `.runtime/bizatlas-v2/business-closure/line-b-final/sql-profile.log`。

修订前后走同一隔离 MySQL 和 Elasticsearch。真实 Gateway 对照验收 R80、R81 和 R1000000000 下 12 组首屏和翻页，结果、可见总数、分面桶相同。用各自返回的游标成功翻页。两组应用预热后交替发起相同请求，每组每档每条路径各 24 次，共 384 次成功返回。合并两轮计算最近秩 P95 / P99，单位为毫秒。

| R1000000000 在线路由 | 1 客户端修订前 | 1 客户端修订后 | 4 客户端修订前 | 4 客户端修订后 |
| --- | ---: | ---: | ---: | ---: |
| 空白浏览 | 872 / 878 | 427 / 555 | 1,170 / 1,183 | 398 / 430 |
| 聚焦关键词 | 220 / 366 | 297 / 435 | 530 / 606 | 235 / 249 |
| 宽关键词 | 517 / 543 | 447 / 794 | 837 / 1,049 | 433 / 519 |
| 带筛选的关键词 | 424 / 521 | 375 / 445 | 686 / 1,081 | 437 / 655 |

四客户端的四条路径 P95 均下降，单客户端聚焦关键词 P95 上升。修订后的四条路径在本次短时对照的汇总 P95 均低于 600 毫秒，单客户端宽关键词的第二轮 P95 为 794 毫秒。目标规模、10 并发读取叠加导入、长时稳定性和 600 毫秒门禁继续验收。逐请求回执为 `.runtime/bizatlas-v2/business-closure/line-b-final/online-c861abbd/ab-latency.json`。

### 独立留出题的实际失败阶段

按冻结题的精确引用核对 R81 原始 Elasticsearch 排序和同一调用者的 Authority 读取。四题的预定证据均已入索引且可读。按原检索 Top 75 计算，一题召回、三题未召回。浏览器前四全部未中。此前助手回执显示四题均未选中预定证据，完整正确回答为 0/4。

| 冻结题 | 预定证据的 Elasticsearch 原始名次 | 浏览器与助手观察 |
| --- | ---: | --- |
| `V2F01` | 82 | 维修分诊规则落在候选窗口之外。助手未选到证据，回答证据不足。 |
| `V2F02` | 32 | ITSM 请求审批规则进入候选窗口，未进入浏览器前四或助手引用。助手选取了任务委托、费用审批和 ERP 主数据片段。 |
| `V2F03` | 466 | 客户身份去重规则落在候选窗口之外。助手引用相近的重复登记情形和无关的财务证据，缺少真实匹配条件。 |
| `V2F04` | 284 | 维修备件规则落在候选窗口之外。助手选取维护成本和团购资源指标，缺少分批退回及核销依据。 |

这四题的已知最早失败落在候选召回或排序。原回答链路由检索结果组装证据，本次没有观察到能把这四题归到错误工具选择的调用轨迹。为避免把上游候选缺失计为模型单独退化，完整回答和多工具选择继续保留各自的独立验收。逐题搜索回执为 `.runtime/bizatlas-v2/business-closure/line-b-final/online-c861abbd/failure-ranks.json`，已存助手回执为 `.runtime/bizatlas-v2/business-closure/assistant-answer/holdout-96857e1f/independent.json`。本次性能修改沿用原排名和冻结样本，质量门禁待通过。

后续独立搜索回执使用同一网关和令牌打开每条预期证据的探索正文，核对精确发行和版本。逐题的 `searchCandidateRanks` 记录搜索排序，`evidenceReadHttp` 记录正文回读状态，`ranks` 只给正文可读的命中计分。403 或 404 保留原始名次和状态。服务错误、非预期状态或正文身份不符会中止当次评估。公开回归仍按既有计分口径。

## 百炼目录向量与部署条件

目录向量查询和装载使用百炼 `text-embedding-v4` 的 1,024 维稠密向量。原生 API 分别以 `text_type=query` 和 `text_type=document` 接收检索词与目录字段。只接受登记的百炼 HTTPS 区域地址，同一端点、模型、维数和协议组成查询与索引共用的配置摘要。该摘要写入 `embeddingProfileSha256`，历史 Nomic 索引的旧字段无法通过新向量过滤。摘要标识配置，模型权重版本仍由服务提供商管理。 [百炼文本向量 API](https://help.aliyun.com/zh/model-studio/text-embedding-synchronous-api)

`BIZATLAS_V2_SEARCH_EMBEDDING_ENABLED` 默认关闭，`BIZATLAS_V2_SEARCH_EMBEDDING_ORIGIN` 默认指向 `https://dashscope.aliyuncs.com`。经确认的参考目录可通过 `rebuild-reference-search.py --embedding-origin <百炼 HTTPS 区域地址>` 构建专用投影，密钥由 `DASHSCOPE_API_KEY` 注入。已有目录恢复可按相同摘要做本地对账。在线向量分支还要求当前可信令牌具有 `search.embedding.external`，只外传检索词。响应限额为 64 KiB，完整接收限时两秒。向量服务失败时返回已核对发行的 BM25 结果。发布知识全文仍按已有 BM25 及当前权威校验路径运行。

单条构拟输入在中国区域的百炼原生接口返回 HTTP 200。`text-embedding-v4` 返回 1,024 维，记录 13 个输入词元，耗时 226 毫秒。这份 L3 接通回执位于 `.runtime/bizatlas-v2/business-closure/remote-ai/bailian-synthetic.json`，输入范围限于构拟文本。搜索 Java 定向测试通过 7 项，Python 构拟响应核对通过。目录建索引、独立检索质量和成本仍待在取得外传许可的输入上验收。

实际 Java 适配器使用同一百炼凭据和构拟查询返回 1024 维向量。当前环境短时冷连接曾触发两秒预算，连接就绪后构拟请求在 1048 ms 完成。词法回退保留；该回执不纳入 600 ms 目标门禁或实际目录召回质量。证据 `.runtime/bizatlas-v2/business-closure/remote-ai/bailian-java-synthetic.json`。

## 百炼构拟目录版本隔离

在隔离 Elasticsearch 9.4.8 用百炼 `text-embedding-v4` 建立 8 条构拟目录向量。使用两个独立物理索引回读模型配置摘要和 1024 维映射，验证原子别名替换及回退。将同一发行命名空间的 768 维测试索引设为回退目标时，在修改别名前拒绝。两次构建各 199 输入 Token，8 次查询共 81 输入 Token。真实 R81 目录和正文均未进入这批供应商调用。 [百炼模型规格](https://www.alibabacloud.com/help/en/model-studio/embedding-rerank-model) · [向量映射](https://www.elastic.co/docs/reference/elasticsearch/mapping-reference/dense-vector)

| 构拟问法 | Top 1 | 单次请求耗时 |
| --- | ---: | --- |
| Elasticsearch BM25 | 7/8 | 7.47–208.30 ms |
| 百炼 kNN | 4/8 | 2.09–5.38 s，含外部调用 |
| RRF | 7/8 | 使用同批词法和向量候选 |

这些样本用于检查索引兼容和观察延迟。RRF 对这批题没有 Top 1 增益。在线目录继续使用原有词法路径，独立留出沿原门禁。Embedding 回执 `.runtime/bizatlas-v2/business-closure/remaining-four/embedding-6cf9dc0b/receipt.json`。

用同一组 8 道构拟题和每题 8 条完整构拟候选调用真实专业 `qwen3-rerank`。Top 1 为 8/8，单次 1.74–6.21 秒，3,168 输入 Token，按北京公开输入费率估算 0.000218592 美元。完整候选包含之前两条召回路径均漏掉的预约题目标，因此这项实验只验证重排质量，线上仍需先找齐授权候选。当前保留为候选，待实际获准目录、正文和图谱召回、端到端保密过滤及在线质量共同达标再判定是否启用。Rerank 回执 `.runtime/bizatlas-v2/business-closure/remaining-four/rerank-receipt.json`。 [百炼 Rerank 规格](https://docs.modelstudio.console.alibabacloud.com/en/model-studio/qwen3-rerank) · [重排接口](https://docs.modelstudio.console.alibabacloud.com/en/model-studio/text-rerank-api)


## 收尾批次的 R81 复验

当前普通路径在隔离 Gateway、Search、Elasticsearch 和 Authority 实际回读冻结 R81 以及在线探索序号 `1000000000`。精确版本的增量候选只在对应发行出现。同一计分表的 R81 应用集前四 33/80，现有 R80/R81 为 4/4，R73 冻结题 0/8，R81 独立留出前四及前二十均为 0/4。新跑未向模型供应商提交真实资料。

两份发行分别按 4 和 10 客户端各走 120 轮，每轮覆盖四种浏览和检索任务。1,920 次响应全成功，其中关键词 P95 如下。既有门槛为 600 ms。

| 发行 | 客户端 | 聚焦关键词 | 宽关键词 | 带筛选关键词 |
| --- | ---: | ---: | ---: | ---: |
| R81 | 4 | 355 ms | 582 ms | 674 ms |
| R81 | 10 | 1,213 ms | 1,514 ms | 1,848 ms |
| 1000000000 | 4 | 394 ms | 581 ms | 593 ms |
| 1000000000 | 10 | 391 ms | 646 ms | 618 ms |

本机隔离测试保留既有容量门禁。持续混合写入、目标知识规模与端到端 AI 深度检索继续单独验收。逐题和 P99 回执 `.runtime/bizatlas-v2/business-closure/final-acceptance/online-a452771c/receipt.json`。

## 分面回执瘦身与词项覆盖试验

在相同 Elasticsearch 索引及隔离 MySQL 快照上，从 Gateway 复验 R80、R81 和在线探索发行 `1000000000`。全量浏览、关键词及带筛选的首屏和续页结果保持一致。新版 Search 配旧版 Authority 的回执一致。R81 全量浏览的 Authority 响应从 674,052 降至 237,318 字节，减少约 65%。每页返回 20 条摘要，并携带 2,327 个精确引用用于授权分页校验。

同一在线探索发行先预热，再以 10 并发分别执行两轮基线和两轮优化，每轮四条链路各 45 次，共 720 次计入统计。每轮只运行当次所需 JVM，保留进程并行测量时的波动回执。单位为毫秒。

| 路径 | 基线 P95 两轮 | 优化 P95 两轮 |
| --- | ---: | ---: |
| 空词浏览 | 631 / 681 | 504 / 521 |
| 聚焦关键词 | 409 / 436 | 339 / 370 |
| 宽关键词 | 633 / 573 | 451 / 570 |
| 带筛选关键词 | 597 / 601 | 520 / 543 |

优化制品四条路径的短时隔离复测均低于 600 ms。对照回执分别为 `.runtime/bizatlas-v2/product-completion/online-fb7f5772/sequential-ab.json` 和 `online-20fc3172/ab-latency.json`。

随后按原四种路径、两份快照、两档并发各复跑 120 轮，1,920 次请求全部成功。下表为 P95，单位为毫秒。同一宿主机期间还有其他独立验收进程，完整轮次的尾延迟门槛仍未通过。详见 `.runtime/bizatlas-v2/product-completion/online-4e56ba0e/full-latency.json`。

| 发行 | 并发 | 空词浏览 | 聚焦关键词 | 宽关键词 | 带筛选关键词 |
| --- | ---: | ---: | ---: | ---: | ---: |
| R81 | 4 | 922 | 673 | 964 | 1,046 |
| R81 | 10 | 744 | 601 | 785 | 902 |
| 1000000000 | 4 | 711 | 431 | 667 | 747 |
| 1000000000 | 10 | 1,444 | 1,135 | 1,626 | 1,612 |

各服务独占测量时，双快照按 10 并发再跑 120 轮，960 次请求全部成功。R81 的四条 P95 为 853、637、836、848 ms。在线发行分别为 614、427、715、586 ms。排除另一套验收服务同机运行后，R81 与在线宽关键词仍有超标路径。详见 `.runtime/bizatlas-v2/product-completion/online-990c82b7/full-latency.json`。

另以隔离 R81/R80 复跑 36 项权限及故障检查。来源撤权、知识撤回会收敛分面计数及选集，旧游标返回 409，同令牌失权返回 403，权威停机返回 503。原 MCP 分页、历史引用和精确版本检查仍通过。回执 `.runtime/bizatlas-v2/product-completion/search-regression-6b943cbb/receipt.json`。

词项覆盖方案沿用 BM25 候选集合，在原全文查询上增加两个跨字段词项覆盖奖励。参数按应用集选定后，固定索引和参数跑原留出。`BIZATLAS_V2_SEARCH_COVERAGE_RANKING` 默认关闭。

| 题集 | BM25 前四 / 前二十 | 加权前四 / 前二十 |
| --- | ---: | ---: |
| R81 应用集 80 题 | 33 / 58 | 46 / 68 |
| R81 独立留出 4 题 | 0 / 0 | 0 / 1 |
| R73 冻结 8 题 | 0 / 1 | 0 / 1 |
| R80/R81 既有 4 题 | 4 / 4 | 4 / 4 |

应用集自然问法前四由 0/6 到 2/6，精确名称 8/8，术语组由 5/6 到 4/6。独立题 V2F02 的 ITSM 审批规则进入第 6 位。机床故障分级、线索身份匹配、备件退料三条预定规则仍未进入前 20。下一步补齐术语、跨系统实体与知识包候选召回，独立留出保持冻结。普通搜索继续走词法路径。真实资料的百炼向量和专业 Rerank 需要供应商用途授权，并沿 AI 深度检索独立评估。逐题回执见 `.runtime/bizatlas-v2/product-completion/online-20fc3172/{baseline,coverage}-quality.json`。

## 权威分面缓存与术语补充召回

Search 记录 Elasticsearch 召回、Authority 往返及分页校验。Authority 记录成员核对、分面聚合和当前页摘要装载。分面按策略修订、精确发行、有序候选和过滤条件使用有界 Caffeine 缓存。每次读取仍先核身份与空间许可，结束时锁读当前策略修订。源许可变化和撤回提交后，旧缓存选集及旧游标随策略修订失效。

候选改用一次 JSON 表物化的试验在 10 并发下出现尾延迟回退，执行计划还出现半连接去重。恢复稳定标识索引分批，仅为当前页从 MySQL 装载标题和摘要。普通搜索维持 BM25。网页新增自然问题中的冻结术语及别名，并给出原发行授权的直接知识引用。隔离 R81 和 R80 通过 40 项真实 HTTP 核验，包含旧 MCP、分面并且与或者、空召回、失权、撤回、来源许可变化、旧游标、权威故障、全角别名和长编码边界。回执 `.runtime/bizatlas-v2/product-completion-phase2/search-regression-3168f9c7/receipt.json`。

冻结评分脚本复验应用集前四 33/80、前二十 58/80，独立留出前四及前二十均 0/4。术语辅助入口按同发行授权单独核验。向量、重排及全文质量仍沿原门禁。10 个独立主体首轮实测 960 个请求全部成功，在线发行四条路径 P95 为 421–538 ms，R81 为 641–772 ms。单主体突发触及既有网关限额，原限流参数继续生效。回执 `.runtime/bizatlas-v2/product-completion-phase2/online-78da4722/`。

同一隔离 MySQL、ES 和网关顺序启动新旧 Search/Authority 制品。两份发行分别使用十个独立签发主体并发读，四种路径各 120 次，新旧共 1,920 次响应全部成功。每次运行均沿相同网关额度。下表为 P95，单位为毫秒。

| 发行 | 空白浏览 | 聚焦查询 | 宽关键词 | 带筛选查询 |
| --- | ---: | ---: | ---: | ---: |
| R81 | 632.70 → 177.29 | 489.44 → 171.09 | 694.62 → 192.85 | 714.71 → 210.12 |
| 在线探索发行 R1000000000 | 636.96 → 160.78 | 434.76 → 157.74 | 657.22 → 180.54 | 663.73 → 180.16 |

Actuator JMX 在新制品记录了 1,060 次分面请求，其中完整成员和分面计算各 93 次，摘要装载均值 8.6 ms。816 次全文召回均值 24.7 ms。Authority 往返均值 103.0 ms，分页核验均值 0.9 ms。统计含预热及 84 题质量评测。目标规模及叠加导入的长时测试仍按原要求执行。证据 `.runtime/bizatlas-v2/product-completion-phase2/online-2f97497b/{full-latency.json,phases.log,quality.json}`。

## 冻结系统与研究包候选

结构召回启用时，系统、模块组成及知识包查询支持冻结目录标题中唯一的标准简称，包括全角字母输入。简称冲突时沿精确系统名或目录键判断。实际 R81 Elasticsearch、Search 和 Authority 通过 8 项定向检查，`ＡＰＳ的模块组成是怎样的` 首屏回读 APS 能力、来源与排程日历，并拒绝从相邻字符串 `XAPS` 提升候选。原应用集前四 33/80、前二十 58/80，旧独立留出仍为 0/4。本轮未重跑性能，默认 BM25 继续保留。回执 `.runtime/bizatlas-v2/concentrated-acceptance/search-alias-b1d2c0f3/receipt.json`。

隔离 Search 可用 `BIZATLAS_V2_SEARCH_STRUCTURED_CANDIDATES_ENABLED=true` 验证。对明确查询系统、模块或研究包的短语，Authority 从同一冻结目录和登记研究包提取少量候选。研究包不可读时继续使用冻结模块的授权成员。最多四个获准前缀并入原选集，保留其余结果的 BM25 顺序、分面、精确发行和策略修订绑定。搜索结果不包含下载许可。普通检索和默认运行沿现有 BM25。

R81 隔离 MySQL 与 Elasticsearch 已验证含 APS 系统和研究包的自然问法、词法召回为空时的权威候选、类型与专题过滤，以及旧版 Authority 接收新增可选字段。继续按原口径验证冻结留出、段落证据、目标 P95、授权向量与专业重排。受共享资源影响的验证保留实际错误和证据。 [本轮技术验收](TECH_ACCEPTANCE.md#剩余工程集中验收)

隔离 MySQL 恢复后，以原题集与计分规则复评。R81 应用集前四为 33/80，前二十为 58/80，独立留出前四及前二十均为 0/4。14 项真实 HTTP 检查通过，包括热分面撤回、来源许可变化、同令牌失权、旧游标和权威停机。证据 `.runtime/bizatlas-v2/engineering-closure/search-regression-3e90cf85/{quality.json,receipt.json}`。

同轮以 10 客户端直连 Search，四条 R81 读路径各 120 次，480 次均有成功回执。P95 分别为空白浏览 2,096 ms、聚焦查询 1,725 ms、宽关键词 2,288 ms、带筛选 1,883 ms。共享主机及恢复后的独立 MySQL 属于本次运行条件。四条路径超过既定 600 ms 门槛。此前双快照、经网关的对照结果保留原环境口径，需在目标独占环境重验。回执同目录 `latency.json`。


### 在线旧版本遮蔽及独立证据评分

在线的知识短列表一次查询最多 150 条候选，按每 25 条当前权威许可核验，只取所需结果，同一核验预算五秒。历史列表仍按 75 条。已回归前 75 条旧版本遮蔽、150 条皆不可读及策略修订变化。独立评分使用原调用者回读每个精确预期正文，分别保存候选名次、可读状态及有效名次。受控的 403 和 404 不计命中，发行、版本、用途不符或依赖故障中止评分。 [逐题复核入口](INDEPENDENT_EVALUATION.md#逐题复核入口)

真实 Elasticsearch 9.4.8、Search、Authority 及隔离 MySQL 完成冻结 R80/R81 的 12 个 HTTP 用例。复验同时检回 APS 与 PLM、排除不匹配专题和类型并保持普通 BM25。原 R81 应用集前四 33/80、前二十 58/80，原留出在前四与前二十均为 0/4。这些是既有用例的回归，现有质量门槛和新的评审题继续单独验收。运行摘要为 `.runtime/bizatlas-v2/parallel-closure/search-frozen-regression.log`。

## AI 专项 R81 检索基线与语义索引

用日常 `15173` 的普通读者会话只读复跑 R81。冻结题 4 条准确证据正文均通过同账号回读（HTTP 200），超过前 40 位的结果再从同一实际 Elasticsearch 索引对照原始名次。没有向供应商传送题目或知识。表中名次为 Elasticsearch 原始候选名次，浏览器普通路径前四和前二十均为 0/4。

| 冻结题 | 原始 BM25 | 既有词项覆盖 | 失败位置 |
| --- | ---: | ---: | --- |
| V2F01 维修分诊 | 82 | 83 | 正文可读，助手历史 75 候选外 |
| V2F02 ITSM 审批 | 32 | 6 | 普通排序未进前二十，词项覆盖进入前二十 |
| V2F03 客户身份去重 | 466 | 470 | 正文可读，候选排序未进有界窗口 |
| V2F04 维修备件退料 | 284 | 289 | 正文可读，候选排序未进有界窗口 |

原 80 道应用题通过日常浏览器入口复跑，前四 33/80、前二十 58/80。对同一索引只读消融时，原词项覆盖前四 46/80、前二十 68/80。试验的问句裁剪、全角归一、标题或正文短语奖励没有取得更好的汇总结果，保留原默认词法和现有配置。该次浏览器测量采用一个客户端，每条路径 12 次，无错误。P95 为浏览 198.33 ms、聚焦关键词 129.30 ms、宽关键词 185.93 ms、带筛选关键词 113.20 ms。容量及 10 并发门槛仍按原条件验收。

助手短列表在已启用的 `BIZATLAS_V2_SEARCH_STRUCTURED_CANDIDATES_ENABLED` 下复用 Authority 冻结系统、别名及研究包候选。对明确查询系统及知识包的问法，最多四条权威精确成员进入前缀，候选由最终成员核验确认。测试覆盖无词法命中时从系统结构返回证据、策略修订变化后整次拒绝。该功能独立于外部模型，适用于已在当前发行登记的系统和知识包。

### 开启获批语义检索

`BIZATLAS_V2_SEARCH_SEMANTIC_ENABLED` 默认关闭。语义短列表保留现有知识 ID@版本回执，并要求调用者具备原有知识搜索与成员权限，以及独立 scope `search.embedding.openai`。在受控浏览器身份客户端中单独登记此 scope，只有实际批准对应角色且设置 `BIZATLAS_V2_WEB_EMBEDDING_OPENAI_ENABLED` 才申请。先从 Authority 核验发行与当前策略；对应模型空间无可用索引时保留本地结果。对获准文本向 OpenAI 调用一次向量接口，将 Elasticsearch kNN 与 BM25 按 RRF 融合，前置的结构候选继续精确回读。返回前以同一策略再次核查成员。长分页和目录百炼路径沿各自现有契约。 [OpenAI Embedding API](https://developers.openai.com/api/reference/resources/embeddings/methods/create)

- 使用既有 Spring AI 2.0.3 向量请求和响应类型。出站适配器采用无代理、无重定向的 HTTP 传输，单请求总超时两秒，响应正文最多 192 KiB，最多两个在途请求。失败或预算不足时使用词法及结构结果。指标记录成功、拒绝、不可用及实际输入 Token，持久账本保留请求预占金额供账单复核。
- 设置 `BIZATLAS_V2_SEARCH_SEMANTIC_{ORIGIN,MODEL,REVISION,DIMENSIONS,CHUNKING}`。默认模型为 `text-embedding-3-small`、1536 维，`text-embedding-3-large` 可配置 3072 维或较小维度。部署配置版本必填，模型权重版本由供应商管理。切片可选 `title-body-480-v1` 和 `title-body-256-v1`，按 Unicode 字符分段并携带标题，每卡最多 12 段。供应商、区域端点、模型、配置版本、维数与切片共同生成配置摘要。
- 设置 `BIZATLAS_V2_SEARCH_SEMANTIC_{NAMESPACE,READ_API_KEY,APPROVAL,LEDGER}`。专用 Elasticsearch Key 只授权相应语义读别名，构建用已有独立维护凭据。部署从环境注入 `BIZATLAS_V2_SEARCH_OPENAI_API_KEY`。批准文件及账本目录使用私有挂载。部署实例与维护命令共享同一持久目录和批准编号，保留账本用于限额和账单核对。
- 私有批准文件绑定 `grantId`、`provider`、`region`、`profileSha256`、`credentialSha256`、`notBefore` 和 `expiresAt`。凭据摘要按实际注入值计算。`query` 按发行保存获准脱敏文本的 SHA-256 数组。`document` 按发行保存 `知识 ID@版本#从零起算的段序号` 到实际外发片段 SHA-256 的映射。`limits` 包括 `nanoUsdPerInputToken`、`maxInputTokens`、`totalRequests`、`dailyRequests`、`requestsPerMinute`、`maxRequestNanoUsd`、`dailyNanoUsd` 和 `totalNanoUsd`，金额以纳美元计。以批准费率乘 UTF-8 字节上界做派发前预占，支持 UTC 日限、滚动分钟限和批准期总限，供应商错误和超时也计入预占。线上以实际账号区域、费率和处理许可审批。 [数据驻留与处理范围](https://developers.openai.com/api/docs/guides/your-data)
- 使用 Python 3.11 或更高版本运行 `v2/scripts/rebuild-semantic-knowledge.py --authority <本机权威地址> --origin <隔离 ES 地址> --namespace <隔离命名空间> --sequence <精确发行> --expected <权威全文条数> --jar <Search 制品>`。新生成向量另启用 `BIZATLAS_V2_SEARCH_SEMANTIC_BUILD_ENABLED`。构建只处理当前发行仍存在的获批准片段。`--reuse-index` 只复用同配置、已冻结物理索引中精确版本和内容摘要相同的向量。完整冻结和回读后使用 `--activate` 原子切换当前发行与模型空间的读别名。`--restore-index` 只恢复同发行、当前策略、当前批准和当前配置的准确物理索引。发行策略修订变化时，旧策略索引无法进入当前的语义候选。
- 权威索引、语义索引和普通分页独立。新版语义功能可关闭后沿原词法继续提供服务。更换模型、维数或切片时先独立构建并评测对应模型空间。专业 Rerank 继续等批准样本和真实效果对照。

### 受控验证与剩余门禁

单个与日常隔离的 Elasticsearch 9.4.8 容器复用现有 Colima，测试包含实际 Search 制品、ES、带签名的本地 JWT，配本地 Authority 和嵌入供应商的构拟回执。分别验证原子别名、增量复用免请求、回切、失败保留别名、同维跨模型拒绝、ES kNN、策略更新后旧向量排除、权限 scope、文本摘要授权、HTTP 短列表、当前权威许可复验、撤权后停止外发。Maven 测试覆盖预算预占、供应商重定向、响应无效、凭据轮换和系统查询结构补召。真实供应商及真实文档向量仍待单独授权。开发题质量目标和独立签收依据后续的冻结评估。证据在专项工作树 `.runtime/bizatlas-v2/ai-search/`，其中 `r81-current-*.json`、`lexical-*.json` 为检索回执，`semantic-smoke-receipt.json` 为本地集成回执。

## R81 归一化词项覆盖对照

从策略修订 81 的 R81 权威投影复制 2,327 张卡到隔离 Elasticsearch 9.4.8，复核输入摘要与原安装相同。原查询与 SmartCN 全文字段负责硬召回。候选受控开关 `BIZATLAS_V2_SEARCH_NORMALIZED_COVERAGE_RANKING` 默认关闭，启用后以 NFKC 规范化及标点分隔产生软奖励词项，在标题、摘要、适用范围和正文上累计查询覆盖。搜索发行、过滤、权威许可和续页签名继续使用原契约。

| R81 题集 | Recall@4 基线 → 候选 | Recall@20 基线 → 候选 | Hit@4 基线 → 候选 | Hit@20 基线 → 候选 |
| --- | ---: | ---: | ---: | ---: |
| 37 道开发题，34 道可评 | 29.41% → 55.88% | 70.59% → 72.06% | 15/34 → 27/34 | 30/34 → 32/34 |
| 原 80 道应用题 | 30.83% → 40.00% | 54.58% → 66.25% | 33/80 → 46/80 | 58/80 → 67/80 |
| 历史 4 道冻结题 | 0% → 0% | 0% → 25.00% | 0/4 → 0/4 | 0/4 → 1/4 |

开发集旧覆盖排序的 Recall@4/20 为 54.41%/69.12%。额外消融中，段落三路的 Recall@4/20 为 54.41%/73.53%，纯 CJK 方案为 38.24%/75.00%，BM25 与 CJK RRF 为 38.24%/77.94%。实验保留为对照。冻结题只用于候选冻结后的复验，新盲测仍待具名评审产生。各方案均未达到开发集 70%/85% 的阶段目标。

开发集 54 项预期证据均在冻结索引且通过词法匹配。归一化后，29 项进入前四，8 项在第 5 至 20 位，8 项在第 21 至 100 位，9 项仍在百名之外。数字权益对账升至第 35 位，权益结果未知仍超出百名。历史冻结题 ITSM 审批升到第 6 位，机床故障第 83 位，线索身份与备件退料仍在百名之外。下一批优先验证业务对象、术语和系统结构候选能否提高这些失败类目的前段覆盖。

开发集顺序单客户端直接 Elasticsearch 的百条诊断 p50/p95 从 22.906/87.843 ms 至 28.811/103.162 ms。另用实际 Gateway、Search、Elasticsearch、Authority 与 MySQL，在相同硬件和 R81 快照上，分别用 10 个读者执行相同四条路径各 120 次。基线与候选均 480/480 成功。关键词 P95（毫秒）分别为聚焦 244.47 → 456.75、宽泛 341.65 → 575.73、筛选 317.13 → 600.83。候选的筛选关键词超过 600 毫秒，暂不启用。关闭开关即可恢复原排序，无需回退别名或重建正式 R81。逐题直接 Elasticsearch 回执由 `v2/scripts/evaluate-r81-lexical-ablation.py` 生成，记录快照摘要、题集摘要及观察窗口。授权后的完整链路回执由 [R81 开发评测](INDEPENDENT_EVALUATION.md#r81-逐题对照) 记录。真实 OpenAI 向量、图谱补召回及专业重排尚无本批质量收益证据。 [外发授权](MODEL_AUTHORIZATION.md#真实账户首轮签收)

## R81 全库语义专项对照

在隔离 Elasticsearch 9.4.8 对同一摘要的 2,327 张已发布卡重新装载并逐条回读。保留 37 道开发题中的 34 道检索可评题和 3 道缺证题，以及历史冻结 4 题。三路使用相同索引、输入和计分。

| 路径 | 开发 Recall@4／20 | 开发 Hit@4／20 | 历史冻结 Hit@4／20 | 开发单客户端直连 P95 |
| --- | ---: | ---: | ---: | ---: |
| BM25 | 29.41%／70.59% | 15／34、30／34 | 0／4、0／4 | 78.91 ms |
| 原词项覆盖 | 54.41%／69.12% | 26／34、31／34 | 0／4、1／4 | 85.42 ms |
| 归一化词项覆盖 | 55.88%／72.06% | 27／34、32／34 | 0／4、1／4 | 90.19 ms |

使用评测工作树 `.runtime/bizatlas-v2/semantic-evaluation/lexical-{development,independentR81}.json` 逐题复查。表内延迟来自顺序直连；原十并发门槛沿上节同环境条件。真实向量、真实 Hybrid/RRF 和专业精排的全量收益待获准向量及查询回执。 [范围及费用](AI_SPECIALTY.md#r81-全库语义和可信答案)

用实际隔离 Gateway、Keycloak、MySQL Authority、Search 及 Elasticsearch，同角色复现上表 Recall 和 Hit。归一化加结构召回的开发集 Recall@4／20 仍为 55.88%／72.06%，历史前二十仍为 1／4，逐题前四及前二十也无变化。十并发各四条路径做 120 次请求，BM25 与归一化均 480／480 成功。聚焦、宽泛、筛选的 P95 分别为 BM25 的 281.69、352.80、310.03 ms 和归一化的 293.06、330.80、347.23 ms。在线候选保留原开关，召回目标仍待达到。证据见评测工作树 `.runtime/bizatlas-v2/semantic-evaluation/baseline-6f097f9f/`。

结构化切片候选使用 `BIZATLAS_V2_SEARCH_SEMANTIC_REVISION=r81-fields-v1` 和 `BIZATLAS_V2_SEARCH_SEMANTIC_CHUNKING=title-section-480-v2`。使用冻结快照生成离线清单时，传入快照摘要、`--knowledge-data knowledge-data`、`--inventory-output` 和实际批准费率对应的 `--nano-usd-per-input-token`。清单保留精确发行、字段位置、摘要、许可待核状态及保守 Token。 [切片和计费口径](AI_SPECIALTY.md#装载范围和费用)

批准装载后改用实时 `--authority`，在隔离 `--origin` 和独立命名空间指定冻结 Search JAR 及私有 `--journal-dir`。构建和查询用不同用途的批准文件和账本。候选构建默认不启用别名。已有候选用 `--resume-index` 对账后续办，未知请求继续占额。仅在核对账单和对应授权后使用 `--retry-failed` 补发。服务降级先关闭语义开关，保留原词法和向量回执。候选索引的实验性启用及回退只在隔离环境沿原精确发行校验执行。

实际 `text-embedding-3-small` 返回 386 个 1,536 维分片和 38 个脱敏查询向量。76 张成功卡覆盖全库 3.27%、已核准卡 100%。逐条回读确认 R81 和策略修订 81。对历史 R80、未发布的 R82 与下一策略修订查询均为 0 条。候选已冻结，无读别名。查读身份仅可读同次隔离 R81 词法与向量物理索引。

| 隔离路径 | 开发 Recall@4／20 | 开发 Hit@4／20 | 历史冻结 Hit@4／20 |
| --- | ---: | ---: | ---: |
| BM25 | 29.41%／70.59% | 15／34、30／34 | 0／4、0／4 |
| 归一化词项覆盖 | 55.88%／72.06% | 27／34、32／34 | 0／4、1／4 |
| 真实向量 | 94.12%／97.06% | 34／34、34／34 | 3／4、3／4 |
| BM25 + 真实向量 + RRF | 83.82%／97.06% | 33／34、34／34 | 1／4、3／4 |
| 归一化词法 + 真实向量 + RRF | 85.29%／97.06% | 34／34、34／34 | 1／4、3／4 |

词法读取全 R81。向量批准优先审阅已知预期引用，覆盖开发 53／54 条和历史 3／4 条证据，开发三道缺证题留在本地。该对照只能验证当前获准范围的可回读和排序收益。新盲测、全库收益及带真实在线向量的十并发性能仍待验证。ES 直连应用 75 条 R81 词法候选和 192 个向量分片去重到 48 张卡，语义分支时间独立于供应商查询时间。报告及候选快照保存在本机专项目录 `.runtime/bizatlas-v2/semantic-openai-20261211/`。 [范围及费用](AI_SPECIALTY.md#r81-全库语义和可信答案)

## R83 搜索实用化候选

2026-12-12 在正式 `15173` 以所有者及普通读者读取 R83，Authority 探索头及策略水位均为 83。2,407 个精确搜索输入从权威分页读取，逐条比对正式 Elasticsearch 的键、版本、摘要与文本，全部一致。发布事件的目录、全文、图谱和媒体回执仍匹配。浏览器普通读者用原 R81 冻结 4 道题在 R83 实测，前四、前二十均为 0/4。冷观测是每个系列首次请求，未清空服务缓存。三个关键词路径的单客户端 P95 为 97／76／54 ms，同一读者 10 个请求同时在途为 271／251／208 ms，四条路径每档各 10 次均为 200。此为压力很轻的当前运行快照。私有回执在原项目 `.runtime/bizatlas-v2/search-assistant-usability/`。

候选将独立的 `knowledgeId@version` 作为精确查找，接受等价全角字母、数字和分隔符。非法无符号版本返回空选集，仍经 Authority 核验发行和权限，不进入 Elasticsearch 或语义路径。混合宽度普通词走原词法排序。关键词输出与分面继续绑定权威当前策略、查询和稳定的精确引用。评测工具增加逐题平均召回率，并拒绝混用同发行不同策略水位。

| 对照 | 已取证结果 |
| --- | --- |
| 同一真实 R83 索引、前后 Java 候选、冻结 Authority 成员夹具 | `cap.project.delivery-dependencies@1` 和全角变体从 20 个近似结果收敛为唯一精确版本，缺失 `@2` 从近似结果收敛为空。模拟失权返回空。 |
| 同一 R83 索引回放原开发题和冻结题，BM25 档 | 37 道开发题中的 34 道可评分题以及 4 道历史冻结题排序持平。开发 Recall@4／20 为 29.41%／70.59%，独立冻结前四和前二十仍 0/4。 |
| 同一 Java 夹具路径，精确与混合词，40 次／档 | 单客户端 P50／P95 从 9.69／13.91 ms 到 9.63／13.70 ms。10 并发从 52.75／96.88 ms 到 19.08／25.45 ms。顺序进行两个试验窗口，范围限此负载。 |
| R81 已存向量的本地融合复算 | 原等权 RRF 冻结前四 1/4。向量权重 2.5 时为 3/4，开发 Recall@4 88.24%，Recall@20 97.06%。纯向量仍为 94.12%／97.06%。原授权样本偏向已知证据。R83 正式策略及默认融合沿当前配置。 |

另在隔离 MySQL 复原正式知识快照，以 2,407 个权威输入初始化独立 Elasticsearch，经 Gateway 和签名的隔离读者会话在真实 Chromium 走首页搜索、详情与助手。合法精确版本返回唯一结果，无效 `@0` 返回 200 和零结果。隔离索引使用沙箱别名重建，原生发布事件仍沿正式回执验证。 [候选端到端回执](AI_SPECIALTY.md#r83-搜索交接与本机业务答案)

R83 增量装载工具支持显式提供 Authority 回执锁定的 SHA-256 原生批清单。按连续基线合并精确输入，每张卡的摘要与当前权威核对，再沿原精确片段授权、既有向量复用、账本、暂停和恢复。清单来源许可只供审阅，实际外发必须逐条授权。清点 2,407 张卡、13,048 片、零已获准或成功。317 张卡的来源引用含 `PARAPHRASE_LINK_ONLY` 待核材料，其他也需核查。全库新增向量覆盖 0/2,407，已授权分母为 0。R83 原生片段审核清单、Java 前后对照和 R81 历史融合回放见任务工作树私有 `search/`。宽泛独立搜索、R83 语义收益和新盲测继续待验。 [本轮授权准备](MODEL_AUTHORIZATION.md#r83-搜索与助手拟授权请求)

## R83 中文问句和业务答案攻坚

从 R83 权威冻结回执重建同一个隔离全文索引，保留 2,407 张精确卡、索引正文及策略水位 83。沿用 34 道开发可答题、3 道缺证题与 4 道历史冻结题。逐条核对 54 个开发引用项和 4 个历史冻结引用项，均在该快照。新搜索候选只用开发题和额外开发题定型，首次冻结为 `6601405`，四道历史题随后才回放。无向量出站或装载。

长中文问句经 SmartCN 取词，去掉问句套话和部分计量表达后增加词项覆盖、标题和正文匹配。原始问法继续参与召回，精确键和短查询走原路径。使用同一全文索引、候选规模和 Authority 核验，配置 `BIZATLAS_V2_SEARCH_FOCUSED_LEXICAL_RANKING` 默认为 `false`。未增加索引、依赖或外部重排。

| 同一 Elasticsearch、Java Search 与冻结成员夹具 | BM25 | 已有归一化 | 本轮候选 |
| --- | ---: | ---: | ---: |
| 34 道开发题 Recall@4／20 | 29.41%／70.59% | 55.88%／72.06% | 61.76%／83.82% |
| 34 道开发题 Hit@4／20 | 15／30 | 27／32 | 29／33 |
| 4 道历史冻结题 Hit@4／20 | 0／0 | 0／1 | 0／2 |

同法复放 32 道额外开发题，Recall@4／20 从 59.38%／78.13% 提升到 68.75%／87.50%。其中 8 道标题和 6 道术语题的前四命中分别保持 8/8、5/6。ES 全排序与 `_explain` 确认四道历史题均有非空的可匹配索引证据，排名从 84／34／472／291 移至 8／6／192／222。CRM 和 EAM 备件仍排在二十名之后。开发题 D05、D10、D15、D17、D33 没有预期证据进入前四。原云端向量对照保留历史样本口径。

使用隔离 OIDC 读者、实际 Gateway／Search／Elasticsearch／Authority 和 R83 MySQL 复跑，同样得到开发 Recall@4／20 的 29.41%／70.59% 至 61.76%／83.82%，历史题 Hit@4／20 的 0/4、0/4 至 0/4、2/4。未参与调参的审查员在候选冻结后封存 10 道新题。两组均回读全部 27 个预期精确引用。新题 Hit@4 从 7/10 提升到 9/10，Hit@20 均为 10/10，Recall@4／20 从 50.00%／86.67% 提升到 56.67%／93.33%。该组为独立工程题，领域签收待办。

相同隔离链路的四条常规搜索各采样 10 次，共 10 个并发工作线程。基线 P95 91–155 ms，候选 156–187 ms。四条路径全部返回有效结果，样本尾延迟上升且仍低于 800 ms 目标。该组使用短词、分面和空词浏览，长问句另按真实浏览器路由测量。

同源 Chromium 会话的浏览器 API 采样包含加载服务端结果。三个常规搜索路径分别并发发出 10 次查询，基线 P95 128–179 ms，最终候选 123–179 ms。最终候选长中文问句单独发出 10 个并发请求，P95 为 222 ms，十次均回读 R83 水位 83。长问句没有对应的浏览器基线组，小样本数据用于核对当前环境。

本批逐题排名、权威回读和逐引用诊断保存在 `.runtime/bizatlas-v2/r83-quality/search/` 与同目录 `runtime/`。向量准出、装载与覆盖见[汇总审阅批次](MODEL_AUTHORIZATION.md#r83-质量攻坚审阅批次)。

### R83 真实向量小批对照

以同一 R83、策略水位 83 及 2,407 卡词法索引对照。OpenAI 向量装载了 30 个专题各一条标题和摘要，覆盖 30 张卡及 30 个片段，占全库卡片 1.25% 和片段 0.23%。隔离 Elasticsearch 逐条读回并封存物理索引，均为 1,536 维，未激活语义别名。38 道题各取得一条真实查询向量，三道本机缺证题未发送。该小批与 54 个开发预期引用项、4 个历史预期引用项及 27 个新工程题预期引用项均无交集。

| 隔离 Elasticsearch 排序 | 34 道开发题 Recall@4／20 | 4 道历史题 Hit@4／20 |
| --- | ---: | ---: |
| BM25 | 29.41%／70.59% | 0／0 |
| 已有归一化词法 | 55.88%／72.06% | 0／1 |
| 纯向量 | 0%／0% | 0／0 |
| BM25 + 等权 RRF | 19.12%／54.41% | 0／0 |
| 归一化词法 + 等权 RRF | 36.76%／64.71% | 0／1 |
| 归一化词法 + 向量权重 2.5 | 0%／0% | 0／0 |

真实向量回执验证了装载、查询和融合链路。缺少预期证据时，向量参与融合会挤占已有词法结果。当前保持词法候选，后续按独立许可扩大可评覆盖后再测排序和在线尾延迟。供应商查询的小样 P95 为 4,154 ms，独立于上节的浏览器常规搜索延迟。私有排序回执为 `runtime/approved-r83-vector-pilot-comparison.json`，向量导出及摘要在 `authorization/a-execution/`。 [范围与费用](MODEL_AUTHORIZATION.md#r83-实际调用回执)

## R83 长问句独立词覆盖候选

### 缺口定位

复用 R83 隔离 Elasticsearch 的 `_analyze`、`_explain`、全候选排序和同策略水位的精确回读。表内预期卡均在 2,407 张卡的冻结投影中，具有正文且原词法可匹配。历史题参与本轮故障定位，按诊断集记录。产品词表没有用于本轮评分，尚需验证用户表达与发行术语之间的映射。

| 诊断题 | 真实 Elasticsearch BM25／归一化／当前焦点词法排名 | 字段和问法差异 |
| --- | --- | --- |
| D05 数字权益退货分流 | 174／34／16 | 标题使用虚拟交付和跨期冲减，问句使用实物、回看权益和订单分流。精确预期卡在正文才交汇订单、权益、数字交付与结算，靠前结果偏向商品和回执验收。 |
| D10 权益补发查证 | 110／140／30 | 标题以未知、乱序和原意图表述；问句以受理、未确认、重复通知和补发表述，正文词项有交集。重复的发放和计时片段参与词项匹配，当前前四是邻近的补发、对账或异常场景。 |
| D15 搜索实验护栏 | 9、117／1、123／17、23 | 样本偏比、停试、空结果与延迟的规则分散在两张卡。SmartCN 拆开点击率及无结果率，焦点化后原先居首的办理规则失去靠前位置。 |
| D17 投放反选范围 | 6／6／6 | 渠道只能正向纳入地区的回退条件写在办理规则正文。标题及正文同义交集更强的相邻预演、产品对照与操作功能在前。 |
| D33 开放平台订阅撤回 | 39／13／16 | 标题含开放平台、授权、回调，正文同时描述订阅、撤回和在途处置。问句的第三方被拆开，应用授权等局部卡片排序在全链路之前。 |
| V2F03 CRM 客户与联系人 | 472／478／192 | 问句未明示 CRM 或联系人，原词法更多命中线索导入与客户档案。预期卡标题的匹配键、联系人意图在问句中缺少直接对应。 |
| V2F04 EAM 备件 | 291／297／222 | 口语使用维修单、配件、退料和耗用，SmartCN 拆开退料、工单和耗用，预期标题使用备件领退。预期正文的退料和工时未形成足够的跨字段覆盖分。 |

既有去噪会移除阿拉伯数字量值和部分中文计数。对示例数值可降噪，但当问句含阈值、有效期或批次条件时，原问句分支是这些词项的保留路径。此次保留该分支及焦点覆盖，在至少有四个独立多字词且存在单字词时，追加一条低权重跨字段覆盖。重复用语和单字仍参与现有分支；补分只计算去重后的多字词。补分只使用当前问句的词项。

`BIZATLAS_V2_SEARCH_DISTINCT_WORD_COVERAGE` 默认 `false`，仅在 `BIZATLAS_V2_SEARCH_FOCUSED_LEXICAL_RANKING` 启用且长问句产生焦点词时生效。同一索引请求追加至多一个可选评分子句。精确版本、候选预算、结构召回、过滤、分页与权威复核继续沿现有入口。

### 单进程离线对照

Java 21、Lucene 10.3.2 SmartCN 及 R83 权威文档冻结副本，`-Xmx512m -XX:ActiveProcessorCount=1`，单并发，每题预热一次后各取样一次。BM25 前 20 逐序与历史 Elasticsearch 回执在 37 道开发及缺证题、4 道历史题完全一致。Lucene 通过混合词项评分近似 `cross_fields`，归一化及焦点排序与真实 Elasticsearch 存在差异。同表数值只比较本机两种焦点配置，禁止与上节 ES 数值计算升幅。nDCG 暂无分级相关性可计。

| 语料及指标 | BM25 | 归一化近似 | 当前焦点词法近似 | 独立词覆盖候选近似 |
| --- | ---: | ---: | ---: | ---: |
| 34 道开发题 Hit@4／20 | 15／30 | 25／31 | 26／30 | 27／33 |
| 34 道开发题宏平均 Recall@4／20 | 29.41%／70.59% | 50.00%／70.59% | 54.41%／75.00% | 55.88%／85.29% |
| 34 道开发题 MRR@20 | 0.3473 | 0.4563 | 0.5681 | 0.5505 |
| 32 道额外开发题宏平均 Recall@4／20 | 59.38%／78.13% | 57.81%／81.25% | 68.75%／85.94% | 68.75%／89.06% |
| 4 道历史诊断题 Hit@4／20 | 0／0 | 0／0 | 0／1 | 0／2 |
| 34 道开发题单机查询 P50／P95 | 1.8／2.1 ms | 3.5／4.4 ms | 3.6／4.6 ms | 3.8／5.3 ms |

| 重点题 | 当前焦点词法 → 独立词覆盖的离线前 4／20 判定 | 预期引用本机排名变化 |
| --- | --- | --- |
| D05 | 未命中／未命中 → 未命中／命中 | 47 → 11 |
| D10 | 未命中／未命中 → 未命中／命中 | 25 → 19 |
| D15 | 未命中／未命中 | 33、59 → 33、59 |
| D17 | 未命中／命中 | 6 → 5 |
| D33 | 未命中／未命中 → 未命中／命中 | 27 → 11 |
| V2F03 | 未命中／未命中 | 163 → 163 |
| V2F04 | 未命中／未命中 | 106 → 109 |

两个焦点变体的全匹配数逐题相同，34 道开发题为 1,917–2,405。这里计量内存查询的全匹配与排序时间，线上继续按既有窗口截取并核验。三个缺证题均出现近邻卡，前 4 与当前焦点词法完全相同。三道题的虚构业务编号在 2,407 张卡标题和正文中的精确出现数均为 0。搜索相关性和助手的缺证判定须分别以各自结果验收。

逐题回执、私有诊断脚本与用例在 `.runtime/bizatlas-v2/r83-next-search/offline/` 的 `lexical-replay.json`、`lexical-per-query.csv`、`R83OfflineRanking.java`、`questions.json`。用审阅制品中的 Lucene/Jackson 依赖和当前 `FocusedLexicalRanking.java` 编译该脚本，依次传入 `search-assistant-usability/r83-authority-documents.json`、上述题单和输出文件。对应历史 ES 逐题证据在 `.runtime/bizatlas-v2/r83-quality/search/r83-search-diagnosis.json`。文档快照 SHA-256 为 `f19e04551828488fbf271458f2ecabfc8acbb9eae31b6f42fdc1ecd21c0518d9`。2026-12-12 19:48（台北）首次对照，19:50–19:51 重跑后 73 道题的排名和候选数一致。以已审阅制品依赖定向编译，两套 Search JUnit 回归合计 30/30，Java 错误治理门禁通过。

本批新候选仍有 MRR 下降，开发 Recall@4 ≥ 80%、Recall@20 ≥ 95% 和历史诊断 Hit@4 ≥ 3/4 的目标未达。新独立工程题、具名领域验收、实际 Gateway／Authority／Elasticsearch、同条件浏览器及在线延迟待验。

### R83 正式入口同题复测

2026-12-12，使用正式 15173 的普通读者 OIDC 会话，经 Web 同源 Gateway、Search、Elasticsearch 和 Authority 请求 R83 首屏 20 项，逐一打开预期精确引用，验证版本及水位。旧版、第一批与第二批各 63 题，单并发、间隔 450 ms、未清缓存，P95 用近秩法，计入首题。时间从浏览器请求发起到收到并解析搜索页 JSON，另测页面可见。两批候选的逐题预期引用排名全部一致。私有回执在 `.runtime/bizatlas-v2/r83-resume/{baseline,phase1,phase2}.json`。

| 样本 | 旧版 Hit@4 / 20 | 上线 Hit@4 / 20 | 旧版 Recall@4 / 20 | 上线 Recall@4 / 20 | MRR@20 前后 | P95 ms 旧版 / 第一批 / 第二批 |
| --- | --- | --- | --- | --- | --- | --- |
| 开发 34 | 15 / 30 | 29 / 33 | 29.41% / 70.59% | 61.76% / 83.82% | 0.3473 → 0.6866 | 557 / 843 / 564 |
| 历史诊断 4 | 0 / 0 | 0 / 2 | 0 / 0 | 0 / 50% | 0 → 0.0729 | 264 / 317 / 619 |
| 原工程 10 | 7 / 10 | 9 / 10 | 50% / 86.67% | 56.67% / 93.33% | 0.4586 → 0.6310 | 252 / 408 / 462 |
| 新工程 12 | 8 / 11 | 12 / 12 | 66.67% / 91.67% | 100% / 100% | 0.4688 → 0.8889 | 382 / 457 / 244 |

新题由独立审查员在候选冻结后编写，每题一个精确引用，题单 SHA-256 `cdc83e6274e50757eb45e583b985bbf0941c7b5f7bdf5699e79c7368a766b600`。工程样本尚待具名领域评审。开发目标 80% / 95% 及历史 Hit@4 ≥ 3/4 要求未达。3 道缺证题上线后仍分别匹配 2,380、2,353、2,262 项宽泛候选，正确拒答需由助手另验。未取得分级相关性标注。

正式页面桌面 1440 与窄屏 390 各一次，订单搜索提交到可见为 825 / 214 ms，精确键为 193 / 190 ms。每角色另做五个词各两并发，10 次请求 P95 分别为 236 / 150 ms。窗口较短，常规请求尾延迟仍有波动。

<details>
<summary>逐题预期引用名次（按原题证据顺序，空位表示前二十未出现）</summary>

| 题号 | 旧版 | 正式两批 | 旧版 / 正式匹配总数 | 第二批 ms |
| --- | --- | --- | --- | --- |
| AI-R81-D01 | 7、6 | 4、3 | 2192 / 2192 | 318 |
| AI-R81-D02 | 2 | 1 | 2405 / 2405 | 1142 |
| AI-R81-D03 | 2、5 | 1、3 | 2283 / 2283 | 394 |
| AI-R81-D04 | 10、— | 1、— | 2327 / 2328 | 263 |
| AI-R81-D05 | — | 18 | 2402 / 2402 | 256 |
| AI-R81-D06 | 5 | 1 | 2370 / 2370 | 278 |
| AI-R81-D07 | 5、— | 1、— | 2352 / 2352 | 564 |
| AI-R81-D08 | 16、4 | 17、3 | 2328 / 2328 | 289 |
| AI-R81-D09 | 12 | 2 | 2352 / 2352 | 365 |
| AI-R81-D10 | — | — | 2233 / 2233 | 233 |
| AI-R81-D11 | 1 | 1 | 1917 / 1917 | 201 |
| AI-R81-D12 | 10、16 | 1、13 | 2387 / 2387 | 300 |
| AI-R81-D13 | 3 | 2 | 2394 / 2394 | 188 |
| AI-R81-D14 | 9、1 | 5、4 | 2215 / 2215 | 419 |
| AI-R81-D15 | 9、— | 17、— | 2364 / 2364 | 290 |
| AI-R81-D16 | —、— | 2、16 | 2350 / 2350 | 246 |
| AI-R81-D17 | 6 | 6 | 2367 / 2367 | 233 |
| AI-R81-D18 | 6 | 1 | 2386 / 2386 | 270 |
| AI-R81-D19 | 6 | 2 | 2366 / 2366 | 206 |
| AI-R81-D20 | 4、— | 2、15 | 1988 / 1988 | 197 |
| AI-R81-D21 | 19、— | 1、— | 2273 / 2302 | 227 |
| AI-R81-D22 | 6、— | 1、— | 2375 / 2378 | 233 |
| AI-R81-D23 | 1 | 1 | 2401 / 2401 | 229 |
| AI-R81-D24 | 1 | 1 | 2386 / 2386 | 166 |
| AI-R81-D25 | 1、— | 1、13 | 2077 / 2090 | 229 |
| AI-R81-D26 | 13、— | 1、— | 2083 / 2083 | 203 |
| AI-R81-D27 | 3、— | 1、— | 1966 / 1966 | 219 |
| AI-R81-D28 | 14 | 4 | 2189 / 2190 | 204 |
| AI-R81-D29 | 20、16 | 4、3 | 2272 / 2272 | 256 |
| AI-R81-D30 | 1、— | 1、— | 2380 / 2380 | 187 |
| AI-R81-D31 | 2、— | 1、— | 2382 / 2382 | 182 |
| AI-R81-D32 | 4、6 | 5、1 | 2398 / 2398 | 235 |
| AI-R81-D33 | — | 16 | 2389 / 2389 | 246 |
| AI-R81-D34 | —、1 | 10、1 | 2382 / 2382 | 188 |
| AI-R81-D35 | 缺证 | 缺证 | 2380 / 2380 | 186 |
| AI-R81-D36 | 缺证 | 缺证 | 2353 / 2353 | 199 |
| AI-R81-D37 | 缺证 | 缺证 | 2262 / 2262 | 171 |
| V2F01 | — | 8 | 2245 / 2258 | 182 |
| V2F02 | — | 6 | 2364 / 2364 | 209 |
| V2F03 | — | — | 2405 / 2405 | 619 |
| V2F04 | — | — | 2388 / 2390 | 251 |
| R83X01 | 6、3、4 | 6、3、4 | 456 / 456 | 143 |
| R83X02 | 2、1、13 | 2、1、13 | 592 / 592 | 141 |
| R83X03 | 4、2 | 4、2 | 361 / 361 | 129 |
| R83X04 | 1、13、— | 1、13、— | 442 / 442 | 121 |
| R83X05 | 2 | 1 | 2247 / 2247 | 430 |
| R83X06 | 13、—、19 | 7、15、10 | 2344 / 2344 | 370 |
| R83X07 | 5、2、3 | 1、6、3 | 2395 / 2395 | 462 |
| R83X08 | 10、6、5 | —、6、2 | 2224 / 2224 | 295 |
| R83X09 | —、—、7 | 13、14、2 | 2372 / 2372 | 228 |
| R83X10 | 7、4、3 | 5、4、3 | 2258 / 2301 | 166 |
| IND01 | 3 | 1 | 2403 / 2403 | 187 |
| IND02 | 1 | 1 | 2297 / 2299 | 160 |
| IND03 | 1 | 1 | 2398 / 2398 | 173 |
| IND04 | 7 | 1 | 2338 / 2342 | 222 |
| IND05 | 2 | 1 | 2385 / 2390 | 224 |
| IND06 | 5 | 1 | 2349 / 2349 | 244 |
| IND07 | 5 | 3 | 2293 / 2293 | 190 |
| IND08 | 2 | 3 | 2320 / 2320 | 182 |
| IND09 | — | 1 | 2346 / 2347 | 203 |
| IND10 | 1 | 1 | 2339 / 2339 | 174 |
| IND11 | 4 | 1 | 2356 / 2356 | 212 |
| IND12 | 2 | 1 | 2323 / 2323 | 196 |

</details>

### R83 隔离补分复核

同一 R83 冷副本分两次串行还原，使用 Search `8513809`、Gateway、Authority 与真实 Elasticsearch SmartCN。两轮均启用焦点词法。单读者、逐题执行，诊断深度 60，首个授权页计时，未主动清缓存。两轮分别建索引，运行环境、索引统计和预热可能影响排序和耗时。时间按 37 题计，排名指标限 34 道可答题。不能直接与正式浏览器 P95 比较。

| 多字词覆盖补分 | Hit@4 / 20 | Recall@4 / 20 | MRR@20 | P50 / P95 ms | 原工程、新工程、历史 Hit@4 |
| --- | --- | --- | --- | --- | --- |
| 开 | 28 / 33 | 60.29% / 83.82% | 0.6723 | 274 / 566 | 9/10、12/12、0/4 |
| 关 | 29 / 33 | 61.76% / 83.82% | 0.6917 | 237 / 503 | 9/10、12/12、0/4 |

从关到开，开发题中预期名次变化为 D05 16→8、D08 17→15、D09 2→3、D14 5/4→6/5、D25 13→15、D31 1→2、D33 16→17。D14 失去前四，D05 仍未入前四。原工程 R83X09 13/14/2→14/15/2，R83X10 5/4/3→6/5/3。新工程及历史题预期名次不变。历史 Hit@20 两轮均为 2/4。D35–37 两轮匹配数均为 2380、2353、2262，助手均正确拒答。保留补分默认关闭，正式制品仅运行原焦点方案。未新增向量调用，旧向量和混合结果沿历史限定样本记录。

逐题读回见本机 `.runtime/bizatlas-v2/r83-resume/isolated/` 下尾号 `245a49e9df36`（开）及 `a9127641eecc`（关）的 `development.private.json`、`engineering.json`、`blind.json` 和 `historic.json`。[助手与规则复核](AI_SPECIALTY.md#r83-本机交接与隔离复验)

### R83 重点词去重对照

2026-12-15，Search `78c6f9e` 增加 `BIZATLAS_V2_SEARCH_FOCUS_TERM_DEDUPLICATION`，默认关闭。在既有焦点词法生效时可单独启用。只调整焦点评分分支的重复词权重，原问、覆盖条件、筛选及精确键路径沿用原有契约。

隔离 Elasticsearch 9.4.8 SmartCN 使用同一 R83 的 2,407 个已核对索引文档。实际两版 Java 制品生成的查询逐条配对。95 道查询的完整精确候选集合一致。3 道无预期证据题参与集合核对，质量分母排除这 3 道。原工程题和历史题用于对照，最近一次独立封存的 12 题单列。

| 样本 | Recall@4，旧版 → 候选 | Recall@20，旧版 → 候选 | MRR@20，旧版 → 候选 |
| --- | ---: | ---: | ---: |
| 主开发 34 | 61.76% → 61.76% | 83.82% → 85.29% | 0.6917 → 0.7094 |
| 额外开发 32 | 68.75% → 68.75% | 87.50% → 90.63% | 0.5979 → 0.6049 |
| 原工程 10 | 56.67% → 60.00% | 93.33% → 96.67% | 0.6310 → 0.5810 |
| 独立封存 12 | 100% → 100% | 100% → 100% | 0.8889 → 0.8889 |

原工程 R83X07 的首条预期结果从第 1 降至第 2。R83X08 的三条预期结果从 21、6、2 移至 20、4、2。历史诊断前四命中仍为 0/4，前二十仍为 2/4，开发集质量目标 80%／95% 仍未达。候选保持默认关闭。42 项 Search 验证通过。用最终开启与关闭制品的 95 份 Java 查询复算，分别匹配已测候选与原方案。证据在 `.runtime/bizatlas-v2/r83-ranking-next/`。ES 配对耗时有升有降，完整链路性能按实际回执评价。

真实隔离 Gateway、两版 Search、同一 Authority、MySQL 与 Elasticsearch 配对复测上述 95 道，质量数值完全复现。逐题核对首屏条目是同一发行的精确版本，两版总数和分面一致。两版均通过未授权 403、精确键唯一命中、同实例续页无重复及跨实例旧游标 409。私有回执为 `.runtime/bizatlas-v2/r83-cache-search-next/quality-aef9d20cd02e/paired.json`。本次共享服务、交替题序的窗口用于证明质量与契约，端到端性能以专用容量窗口核定。

### R83 开头词项覆盖对照

2026-12-15，候选 `b906eb9` 增加默认关闭的 `BIZATLAS_V2_SEARCH_FOCUS_OPENING_COVERAGE`。焦点词法和重点词去重均启用时，选前五个不同的多字符词，命中至少三个时以较低权重补分。以至少三个有效词为准入条件。短词、精确引文、引号问句及原始授权候选的查询语义沿用原契约。

隔离 Elasticsearch 9.4.8 SmartCN 使用同一份 R83 冻结索引、2,407 个精确文档。先用开发题选择候选，再复跑原工程、独立封存和历史诊断。现行焦点及两类候选的精确候选集合逐题一致。最终制品三种模式各生成 95 份查询，285 份均与对应评分输入匹配。

| 样本 | 现行焦点 Recall@4／20 | 去重候选 Recall@4／20 | 去重加开头词项 Recall@4／20 |
| --- | ---: | ---: | ---: |
| 主开发 34 | 61.76%／83.82% | 61.76%／85.29% | 63.24%／86.76% |
| 额外开发 32 | 68.75%／87.50% | 68.75%／90.63% | 68.75%／90.63% |
| 原工程 10 | 56.67%／93.33% | 60.00%／96.67% | 60.00%／96.67% |
| 独立封存 12 | 100%／100% | 100%／100% | 100%／100% |

主开发 MRR@20 从 0.69168 升到 0.70984，D32 的两条预期结果从第 5、1 名移动到第 4、2 名。原工程组 MRR@20 从 0.6310 降至 0.5810，继承上一轮去重候选的相对顺序取舍。历史诊断前四仍为 0/4、前二十 2/4，主开发 80%／95% 目标仍未达到，默认排序继续采用现行焦点方案。制品及冻结评测见 `.runtime/bizatlas-v2/r83-recall-next/`。 [引用校验性能](PERFORMANCE_PLAN.md#第八批--类型前置与精确引用)

以最终制品通过隔离 Gateway、Search、Authority、真实 MySQL 和 Elasticsearch 配对运行 95 题，上表的两端 Recall 复现。逐题总数、分面和策略水位一致，精确键、未授权 403、同实例下一页、跨实例游标 409 均通过。私有逐题回执在 `.runtime/bizatlas-v2/r83-cache-recall/quality-1c7546e67954/paired.json`。
