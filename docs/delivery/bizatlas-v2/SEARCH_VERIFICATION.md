# R81 参考目录检索验证

独立 Java 21 搜索进程使用同一冻结 R81 来源摘要及 175 个模块。Lucene 10.3.2 建立本机索引，SmartCN 分析中文及中英混合标题，BM25 分别匹配标题和摘要。结果返回精确发行、源摘要和有序模块键。已验签 `catalog.read` 仍为必要条件。 [HTTP 契约](CONTRACTS.md#参考目录搜索) · [Lucene SmartCN](https://lucene.apache.org/core/10_3_2/analysis/smartcn/index.html)

| 检索词 | 专题 | 预期模块排名 |
| --- | --- | --- |
| PLM 工程变更 | 制造业 | 1 |
| 设备维修 复机 | 制造业 | 1 |
| 有限产能 排程 | 制造业 | 1 |
| ITSM 服务目录 | IT 服务管理 | 1 |
| 应用发布 | AI 应用平台 | 1 |
| 波次出库 | 仓储管理 | 1 |

已实测拒绝无令牌和缺 scope、拒绝过大结果数、未知发行没有替代结果、专题过滤、空结果、重复检索顺序一致。证据为 `.runtime/bizatlas-v2/search-build.log` 与 `.runtime/bizatlas-v2/search-lucene-r81.log`。六条用例以既知模块作为题目目标，用于核对模块召回。AI 原固定八题、独立盲测和 Elasticsearch/MySQL 对比按各自语料续做。
