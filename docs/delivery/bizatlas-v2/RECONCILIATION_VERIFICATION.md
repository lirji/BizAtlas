# R81 搜索投影对账与可靠消息验证

独立执行器从冻结 R81 目录接受精确发行、来源摘要和 175 个模块的预期总数。MyBatis-Plus、Mapper XML 与 Flyway 管理专用 MySQL。对账请求和 `ReferenceReconciliationRequested.v1` 在一个事务登记，事件使用同一个稳定 UUID 作为业务键及消费幂等键。该事件只携带发行定位、摘要和数量。

- 投递用 InnoDB 行锁和租约领取，提交后才发送。收到 RocketMQ 确认再落回执。断连按递增时间重试，最多八次。租约丢失后旧执行者不能确认，允许下游看到重复消息。
- 消费时核对消息键、事件版本和数据库中的原请求。Elasticsearch 在一次搜索响应返回总数量与精确发行及摘要的命中数量。对账结果和 Inbox 一次提交，再确认 MQ 位点。
- 实际 RocketMQ 5.5.1、MySQL 8.4.11、Elasticsearch 9.4.8 联调通过。重复登记和变更来源用例验证原记录只保留一份。消息服务失联后恢复发布，搜索失联时保留未消费位点，搜索恢复后核对 175/175，重复消息只保留一个业务结果和 Inbox 回执。

使用发布的 RocketMQ 二进制，校对官方 SHA-512。隔离 Docker 容器只映射必要的回环端口。系统级死信处置、治理发行和跨存储水位仍待接入。运行证据见 `.runtime/bizatlas-v2/reconciliation-r81-retry.log` 和 `reconciliation-r81-final.log`。 [Apache RocketMQ 发布](https://rocketmq.apache.org/download/)

## 实际调度

从 XXL-JOB 3.5.0 官方标签构建 Admin，以独立 MySQL 库启动。在同一私有网络命名空间启动 BizAtlas 执行器。Admin 用应用令牌核验自动注册，执行器只装载固定 BEAN 任务。Admin 和执行器端口均无宿主映射，GLUE 禁用。

通过 Admin 的管理接口建立两个周期任务。先定时投递 R81 请求并核对 Outbox 已确认，再定时消费，用同一 Elasticsearch 别名核对 175/175。实际 SQL 回读一条 Inbox。任务表保存两个任务的触发和回调状态 200。一次重叠投递按配置记为丢弃，且没有额外发布。验证后停用两个任务并停止执行器。回执见 `.runtime/bizatlas-v2/xxl-r81-final.log` 和 `xxl-r81-receipt.json`。 [XXL-JOB 3.5.0](https://github.com/xuxueli/xxl-job/releases/tag/3.5.0)

## 治理撤回事件投递

真实治理事务已撤回 R81 演练库中的精确知识版本。单次投递命令以 MySQL 时间领取一条，RocketMQ 确认前保留待投递状态。断开消息服务后尝试计数为 1 且未确认。恢复后两进程并发，数据库总尝试为 2，只有一个进程写入确认，消息服务可以按同一事件 UUID 查到实际消息。初跑发现共享数据库默认使用 UTC+08，修复后以 UTC 初始化可领取时间并重新演练。证据为 `.runtime/bizatlas-v2/governance-relay-r81.log` 与 `governance-relay-r81-receipt.json`。 [事件 Schema](../../../v2/knowledge-authority/events/knowledge-version-withdrawn-v1.schema.json)
