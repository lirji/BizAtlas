# R81 搜索投影对账与可靠消息验证

独立执行器从冻结 R81 目录接受精确发行、来源摘要和 175 个模块的预期总数。MyBatis-Plus、Mapper XML 与 Flyway 管理专用 MySQL。对账请求和 `ReferenceReconciliationRequested.v1` 在一个事务登记，事件使用同一个稳定 UUID 作为业务键及消费幂等键。该事件只携带发行定位、摘要和数量。

- 投递用 InnoDB 行锁和租约领取，提交后才发送。收到 RocketMQ 确认再落回执。断连按递增时间重试，最多八次。租约丢失后旧执行者不能确认，允许下游看到重复消息。
- 消费时核对消息键、事件版本和数据库中的原请求。Elasticsearch 在一次搜索响应返回总数量与精确发行及摘要的命中数量。对账结果和 Inbox 一次提交，再确认 MQ 位点。
- 实际 RocketMQ 5.5.1、MySQL 8.4.11、Elasticsearch 9.4.8 联调通过。重复登记和变更来源用例验证原记录只保留一份。消息服务失联后恢复发布，搜索失联时保留未消费位点，搜索恢复后核对 175/175，重复消息只保留一个业务结果和 Inbox 回执。

使用发布的 RocketMQ 二进制，校对官方 SHA-512，使用隔离 Docker 容器只映射必要的回环端口。阶段后续将接入真正的治理发行事件与调度，补齐系统级死信处置和跨存储水位。运行证据见 `.runtime/bizatlas-v2/reconciliation-r81-retry.log` 和 `reconciliation-r81-final.log`。 [Apache RocketMQ 发布](https://rocketmq.apache.org/download/)
