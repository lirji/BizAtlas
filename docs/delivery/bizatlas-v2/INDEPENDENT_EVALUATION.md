# 独立搜索与助手评审

业务评审人按电商、营销、B 端、搜推广、会员及开放平台登记有代表性的真实任务。每域覆盖正常流程和限制条件。题面由未参与对应调优的人提供或审核，保留密封原件。使用本地文件和受限目录，公开开发题和合成题继续作为回归。R81 原独立搜索前四与助手完整答案历史记录各为 0/4。 [既有搜索验收](SEARCH_VERIFICATION.md#独立留出题的实际失败阶段) · [助手验收](ASSISTANT_VERIFICATION.md)

## 评审录入和评分

| 录入项 | 填写内容 |
| --- | --- |
| 每题机器输入 | `id` 唯一编号、`category` 业务域、`release` 整数发行号、`question` 经许可的题面、`evidence` 可用角色能打开的精确 `知识 ID@版本` 数组 |
| 密封评分表 | 题号、操作角色、必答规则、必要条件和例外、权威凭证定位、预期计算结果、遇到证据不足时允许的反馈。另记主审和复核人 |
| 搜索逐题评分 | 按原门槛记录首个预期证据排名、前四命中及前二十命中。前四精确成员可打开且权限有效才计命中。记录缺失证据和可用的替代来源 |
| 助手逐题评分 | 逐条标注必答规则 `满足 / 错误 / 缺失`，记录精确证据、引用原文、条件、反例及可复算结果。全项满足且无无依据结论时计完整答案。若题目预设缺证，按评分表核对限制说明 |
| 独立判分回执 | 题号、实际前四、预期证据排名、实际引用、每条规则结果、是否完整、分歧及复核意见。来源撤回或当前角色失权按判分表保留实际回执 |

冻结 Git 提交、JAR SHA、索引和配置摘要、检索发行、环境与角色、模型及授权、题集和评分表 SHA-256。评审人保留题目、参考答案和评分表，候选制品冻结后才执行。调优改动导致证据失效时，原题保留为回归，新一轮使用独立补题。

冻结签收由候选维护者登记 `git rev-parse HEAD`、实际镜像 digest 或各运行 JAR 的 SHA-256、精确索引及配置摘要。评审人补录角色、题集、评分表与签收时间，题集和评分表摘要使用 `shasum -a 256`。运行人员只取得获准题面和执行所需的精确引用，评分表归评审人保管。复核人确认逐题必答规则、例外、合格阈值和分歧处置，再封存原始回执及评分决定。

早期候选 `944c665` 保留历史清单，后续本机 Maven 已重写 `target/` 文件。当前从已集成代码 `f926977` 打包并单独复制十个 JAR、十个服务基础配置、OpenAPI 基线和 R81 目录快照。清单和副本位于 `.runtime/bizatlas-v2/batch-validation/candidate-f92697724a82/`。逐个核对副本与打包输入的 SHA-256，Maven 重建可继续在原 `target/` 目录执行。真实评估签收还需补齐目标环境实际配置、索引、角色及模型授权。任何影响召回、角色或模型选择的变更产生新候选。

## 运行与复核

为隔离网关的同一获准角色配置读令牌。搜索程序读取 `BIZATLAS_V2_RELEASE_READ_BEARER`，助手程序读取 `BIZATLAS_V2_EVALUATION_BEARER`。两个程序校验精确证据和同一发行，按题输出实际排名或引用，回执带同一题集摘要。评审人可在本地临时目录使用如下命令。

```sh
python3 v2/scripts/verify-global-search.py --gateway http://127.0.0.1:18811 \
  --release 81 --independent-corpus /path/to/sealed-questions.json --output /path/to/search-receipt.json
python3 v2/scripts/evaluate-reference-answers.py --origin http://127.0.0.1:18811 \
  --sequence 81 --independent --corpus /path/to/sealed-questions.json \
  --include-answer-points --output /path/to/assistant-receipt.json
```

搜索冻结门槛确认后使用 `--min-hit-at-four independent=数量`。延迟门槛复验另加相应的 `--workers`、`--rounds` 和 `--max-keyword-p95-ms 600`。搜索回执的 `queries` 保留 `searchCandidateRanks`、`evidenceReadHttp` 和可计分的 `ranks`。同一读角色用同一发行回读精确探索正文后，前四的 403 或 404 不计命中，依赖失败中止执行。助手 `cases` 另记录 `selectedEvidenceReadHttp` 和 `selectedOutsideKeywordResults`，区分显式引用与关键词结果。只对实际前三条可读引用计分，403 和 404 不计。失败或缺少回读证据的机器回执不能生成逐题评审表。助手 CLI 运行单轮答案契约。涉及对话、规划、复算或工具选择的题目，通过冻结浏览器或会话 API 保存同一回合的脱敏回执，并用同一评分表人工复核。带答案原文的输出保留于评审人受限目录。

搜索可选 `--diagnostic-depth 21` 至 `--diagnostic-depth 500`，用同一角色和发行沿签名游标区分靠后命中与扫描范围内未召回。报告记录扫描数、授权选集总数、策略修订及精确版本名次。策略和总数变动、游标异常或候选重复时重跑本轮诊断。前四、前二十以及合格门槛继续走原口径。

## 逐题复核入口

在受限目录中用 `umask 077` 创建题集、评分表、机器回执和本轮签收文件。签收 JSON 包含 `candidateSha256`、`corpusSha256`、`reviewer`、`role`、`targetEnvironment`、`runtimeConfigSha256`、`indexSha256`、`scoringSheetSha256`、`modelAuthorization`、`sealedAt`。摘要用小写 SHA-256。联调模拟可写明 `local-deterministic`，真实模型须登记已批准工单。签收前核对运行系统与制品清单，题集作者或复核人确认未参与本轮对应的调优。

```sh
python3 v2/scripts/prepare-independent-review.py \
  --candidate /path/to/candidate.json --seal /path/to/review-seal.json \
  --corpus /path/to/sealed-questions.json --search-receipt /path/to/search-receipt.json \
  --assistant-receipt /path/to/assistant-receipt.json --output /path/to/per-question-review.json
```

评审表绑定同一题集、冻结清单和两份机器回执，检查题号覆盖与预期精确证据一致性。实际回答正文、密封答案和原始题面由评审人另存，机器表提供定位和空评审项。机器表始终标记 `PENDING_INDEPENDENT_REVIEW`，由独立评审人另行签署结果。

| 维度 | 逐题判定依据 |
| --- | --- |
| 业务理解 | 读出请求目标、角色、业务对象和适用场景 |
| 知识检索 | 预定精确证据在当前角色下可读，按前四及前二十门槛记录 |
| 知识组合 | 组合跨模块证据，说明上下游责任与依赖 |
| 业务规则 | 覆盖每条必答条件、例外及影响结果的先后关系 |
| 确定性计算 | 币种、精度、公式和结果可复算，缺必要输入时给出限制 |
| 工具调用 | 核对同一回合使用的只读工具、精确参数、返回证据和故障处置 |
| 引用 | 证据片段支持对应陈述，标明精确发行、版本和适用性 |
| 完整答案 | 所有必答规则满足，结论可用于当前业务任务且有证据 |

每维填写 `满足`、`错误`、`缺失`，题目确实与该维度无关时填写 `不适用` 并说明原因。`ruleDecisions` 按密封评分表编号登记规则判定与凭证定位。多工具题把同回合业务和工具回执位置写入 `conversationReceipt`。按原门槛汇总独立评测，保留机器量测与人工结论的对应关系。

真实题集、业务判断与独立评分待受理。研发可使用构拟数据验收评估入口、错误反馈和权限约束。

当前工程候选源版本为 `1226da4bf0f9`。冻结并复核十个 JAR、35 个前端制品文件、Compose 和 R81 输入。清单位于 `.runtime/bizatlas-v2/acceptance-closure/candidate-1226da4bf0f9/candidate.json`，SHA-256 为 `b3df93258f7e7dd8a5bbfb7b0ed9f12db647e399722f297e670a0d056ec7d815`。签收时填写目标端点、角色、实际索引、模型授权、独立题及评分表。

## R81 开发回归

[R81 开发集](ai-development-r81.json) 包含 37 个构拟业务任务，覆盖电商、营销、搜推广、制造、企业管理和系统规划。34 题预先指定精确证据，3 题检查缺证处理。两道制造题同时核对确定性排程公式的正常计算和零分母。题面、条款与 R81 冻结批次中的知识版本可本地对照。现有独立留出题和独立评审口径继续沿原入口。

截至 2026-12-10，使用实际 R81 同源只读浏览会话执行一轮顺序采样。策略修订 81，54 次预定证据回读均为 HTTP 200。前四至少命中一条为 15/34，前二十为 30/34。按每题预定证据数计算、再按题作宏平均的 Recall@4 为 29.41%，Recall@20 为 70.59%。MRR@4/20 为 0.287/0.343，nDCG@4/20 为 0.245/0.391。单客户端 37 次搜索分页 p95 为 393.17 ms，计时截止首个搜索分页返回，同角色证据回读另计。逐题基线回执为评测工作树 `.runtime/bizatlas-v2/ai-evaluation/r81-development-search-baseline.json`。正式验收仍使用实际负载条件和已冻结候选。

同一发行的只读浏览器助手抽查 D01、D14、D30、D35，四题均返回 HTTP 200、`RETRIEVAL_ONLY` 和四条引用。D35 要求查询未提供的专有政策，仍取得相邻知识，缺证状态未命中。当前正式运行的模型与浏览器模型外发开关均已核对关闭。抽查回执 `.runtime/bizatlas-v2/ai-evaluation/r81-development-answer-sample.json` 记录四题的实际候选与完成时间。完整回答、逐条业务规则和助手首响应仍待隔离回归和开发人工评分。

```sh
python3 v2/scripts/evaluate-ai-development.py --validate-only
python3 v2/scripts/evaluate-ai-development.py --gateway http://127.0.0.1:18811 \
  --authority http://127.0.0.1:18814 --diagnostic-depth 75 \
  --with-local-answers --output /path/to/development-receipt.json
```

在隔离网关注入 `BIZATLAS_V2_EVALUATION_BEARER`，使用当前角色的搜索、会员读取、助手取证，以及适用的确定性计算权限。评测程序拒绝带模型、向量及重排外发作用域的令牌，网关独立验签。运行回答评测前确认目标使用受控模型或本地确定性能力。去掉 `--with-local-answers` 可只量测检索。回执以 0600 创建，包含逐题候选、精确回读状态、首条 SSE 进度与完成时间、降级、公式结果和回答向调用方披露的用量。首条进度时间与模型首 Token 使用不同的量测定义。

人工按 `manualReview.requiredPoints` 填入 `SATISFIED`、`INCORRECT` 或 `MISSING`，逐题记录 `unsupportedClaims`。只有每条必答规则都满足、证据可回读且没有无据结论的题计为完整。缺证题单列。机器校验的来源可读性或字面引文定位保留各自指标，业务结论和例外由评审人复核。

```sh
python3 v2/scripts/evaluate-ai-development.py --finalize-review /path/to/reviewed-receipt.json \
  --reviewer "开发评审责任人" --output /path/to/development-summary.json
```

### R81 逐题对照

隔离 Gateway 负责搜索和 SSE，独立回环 Authority 用同一份无外发 scope 的读者令牌复验精确正文。若目标网关已提供相同 Bearer 精确读取契约，可省略 `--authority`。授权续页遇到策略修订改变会停止评测。Recall@4/20 沿原首屏结果和可读证据定义；只在诊断字段记录第 21 条起的授权排名与观察范围。回执同时记录搜索排名、精确回读和助手是否选中该来源，因此可以定位排序、权限拒绝和引用选择阶段。应用只验证可读取性及引用原句位置，99 项业务规则继续由人工逐条复核。人工汇总分别登记完整生成答案和完整确定性答案。

可从新回执离线对比先前同题集的逐题结果。对比须同时核对外部运行记录中的快照摘要、角色、配置与并发。

```sh
python3 v2/scripts/evaluate-ai-development.py \
  --from-receipt /path/to/candidate.json --compare-with /path/to/baseline.json \
  --output /path/to/comparison.json
```

全库语义专项在 `evaluate-r81-lexical-ablation.py` 增加 `--semantic-inventory`，逐题登记预期证据对应的待审、获准和实际覆盖。沿原题集和分母保存词法结果，缺少真实向量、融合或精排回执时标记未测并保留原因。

`report-r81-business-rules.py` 以原开发集 99 项规则为分母，使用 `--pilot-rule-receipt` 保留前批构拟核对，`--answer-receipt` 接入可复核的本地运行结果，`--review-batch` 累积真实人工判定。3 道缺证题的 6 项补证规则单列。来源可读、确定性试算、受控模型及真实领域评分保留明确口径。汇总回执保存于本地私有位置，复跑记录仍绑定原题集摘要。
