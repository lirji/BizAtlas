# BizAtlas · Java 后端工程结构与代码质量

- 当前任务来自用户第二份附件《Java 后端工程结构与代码质量专项重构》。上一任务 R74–75 已完成并经远程 CI 验证，本机日常 R75。 [内容交付](docs/delivery/bizatlas-v1/DELIVERY_STATUS.md#r7475-餐饮教育培训与行业方案入口) · [R75 验证](https://github.com/lirji/BizAtlas/actions/runs/46777791721)
- 当前目录为原仓库，基线 `cc38383`，分支 `refactor/java-backend-structure`，已有未跟踪 `.idea/`。 [工程基线、问题与批次](docs/technical-design/08-Java工程规范与重构.md)
- 附件已核对。阶段依次为公共契约与运行配置、业务模块迁移、规范与完整回归。保留既有部署方式、数据、HTTP、知识交换、发行、权限及运行配置。生产代码变更先以基线 CI 和本机 Maven 测试保护。
- 本机证据在 `.runtime/java-refactoring/`。已查阅专项规范业务建模、配置、持久化、接口契约、并发与验证、容量及发布治理，以及个人栈相关章节。接续从 J01 的实际代码和验证状态开始。
- J01 的编译、七项单元测试、验收 R75 启动和 23 项 HTTP 操作已通过。证据为 `.runtime/java-refactoring/j01-{unit,start,http}.log`。接续 J02，先分离身份访问及 Mapper，再迁移依赖该边界的模块。
- J02 身份包、会话与独立 XML 已验证。日志 `.runtime/java-refactoring/j02-identity-{unit,start,http}.log`。进行规划迁移，随后整理知识读取、助手与生产的数据依赖。
- 规划包的编译、七项单测、R75 启动及 R74/R75 项目创建与精确导出通过，见 `.runtime/java-refactoring/j02-planning-{unit,start,http}.log`。下一步迁移助手并拆出已发行正文和资产的读取。
