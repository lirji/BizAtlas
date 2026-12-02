# BizAtlas · Java 后端工程结构与代码质量

- 本轮工作以 R75 的 `cc38383` 为基线，完成公共契约、模块拆分、稳定编码、研究包查询和工程约束，代码提交截止 `365a684`。 [规范、回归及保留事项](docs/technical-design/08-Java工程规范与重构.md)
- 本机 15173 已使用重构后的服务，读取 R75 `be108cb322a7245e`。17 张表重启前后行数和摘要一致。详细证据、备份引用和持久化回归结果在 `.runtime/java-refactoring/`。交付以 `main` 和 [BizAtlas CI](https://github.com/lirji/BizAtlas/actions/workflows/bizatlas-ci.yml) 为准。
- 既有 `.idea/` 与本机运行资料保留。后续工程与内容分别从 [路线](ROADMAP.md) 和 [内容台账](KNOWLEDGE_PROGRESS.md) 恢复。此前的 [餐饮和教育方案交付](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r7475-餐饮教育培训与行业方案入口) 已通过 [R75 基线 CI](https://github.com/lirji/BizAtlas/actions/runs/46777791721)。
