# V2 本机 AI 接入与参考目录验证

Spring AI 2.0.3 支持当前 Boot 4.0.10。LangChain4j 也提供 Boot 4 starter、模型接口和结构化输出。BizAtlas 采用 Spring AI 作为 V2 主框架，复用现有 Spring 依赖、运行治理和模型用量接口。已有 V1.x 业务助手继续提供原有使用入口。 [Spring AI 2.0.3](https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/) · [LangChain4j Spring Boot](https://docs.langchain4j.dev/tutorials/spring-boot-integration/)

首批制品先持调用者令牌读取真实 R81 模块，再把模块标题、摘要和问题提交给回环 Ollama。令牌只用于目录。固定提示 `reference-intent-v1` 返回三个枚举值之一，模型无法提供回执中的目录来源或业务事实。两种模型均为已安装版本，配置拒绝远程地址及其他模型。实际回执记录模型摘要、Prompt 版本和输入输出 Token。 [Ollama Chat](https://docs.spring.io/spring-ai/reference/api/chat/ollama-chat.html)

| 模型 | 实测范围 | 实际用量 |
| --- | --- | --- |
| Qwen3 8B | PLM 工程变更审批页面设计，返回 `DESIGN_REFERENCE` | 输入 263，输出 9 |
| Llama 3.1 | PLM 工程变更概念解释，返回 `KNOWLEDGE_LOOKUP` | 输入 271，输出 11 |

两次回执逐字段匹配同一 R81 来源摘要和原模块。错误 scope 返回 403，未知模块返回 404，本机模型离线时命令失败。证据为 `.runtime/bizatlas-v2/assistant-r81-final.log` 与 `assistant-r81-receipt.json`。业务答案、历史会话、问题自动定位图谱起止点、流式、MCP、规则覆盖及固定八题与盲测继续验收。

## 图谱取证与生成后复查

Qwen3 8B 使用 R81 在线图谱返回的两个业务关系和三个精确版本，判断 PLM 工程变更与 BOM 工艺路线依赖的学习意图。模型输入 438 Token，输出 11 Token。回执中的关系方向、条件与证据摘要来自经过权威检查的路径。

在实际模型完成后、CLI 返回前，于独立 MySQL 副本撤回第一条关系。CLI 二次取证时收到空路径，停止返回先前回执，无关路径继续可读。验收范围为指定起止点的图谱取证、真实模型分类和生成后复查。运行证据为 `.runtime/bizatlas-v2/grounded-graph-r81.log` 与 `grounded-graph-r81-receipt.json`。 [在线读取](GRAPH_VERIFICATION.md#在线读取)
