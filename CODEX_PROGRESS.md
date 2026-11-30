# BizAtlas · 知识详情整改

- 分支 `feat/knowledge-detail-remediation`，基线 `d0f32fb`。原有 `.idea/` 保留。设计基线见 [Design System](docs/design-system/README.md)。
- R14–R17 已分批录入本地 Java/MySQL。430 个最新版详情已经逐卡对照发布快照与真实浏览器。41 个业务任务样本覆盖八专题和十二知识类型，其中 5 个普通页只记可读性检查。账户 v1 的 R13 真实回读已验证。
- 当前编辑进度及尚待复核的 346 项，以 [存量质量台账](knowledge-data/quality-reading/存量质量台账.md#整改验收口径) 为准。逐项回执见 [验收证据](knowledge-data/quality-reading/remediation-evidence.json)。后续优先查原正文不足、空缺的流程与指标口径、重复的通用关系说明。
- 运行证据在 `.runtime/detail-remediation/`。复现使用 `scripts/audit_knowledge_details.py` 对照 430 项，再用 `frontend/scripts/audit-details.mjs` 核对实际页面。图文入口为 `.runtime/detail-remediation/index.html`，全量测试日志为 `.runtime/detail-remediation/full-17.log`。
