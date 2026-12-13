# R83 Gateway 与 Nacos 资源基线

2026-12-13 本机只读复查。**两项服务均在触及内存硬限额，当前证据支持优先排查本地内存与线程开销，暂不增加 JVM 堆。** Nacos 最近两小时未见 Full GC，Gateway 缺少堆及直接内存分项。尚无同窗流量数据证明回收引起了搜索尾延迟。

## 样本和预算

正式 Docker 上下文 `colima-bizatlas-v2-local`，Compose 项目 `bizatlas-v2-formal`，时区 UTC+8。Docker 可见 4 vCPU、13946.94 MiB，21 项容器硬限额合计 12384 MiB。按[运行约束](../../../v2/runtime/FORMAL.md)预留 1280 MiB 后，预算差额 282.94 MiB。该值来自上限之和，不能代表实时空闲或建议分配量。未施加负载、开启诊断、变更配置或重启服务。

| 观察项 | Gateway | Nacos |
| --- | ---: | ---: |
| 当前容器启动时间（12 月 12 日） | 20:16:38 | 20:07:53 |
| 健康状态 / 重启次数 | healthy / 0 | healthy / 0 |
| CPU 配额 / 内存硬限额 | 1 核 / 384 MiB | 1 核 / 672 MiB |
| JVM 启动参数 | Xmx 256 MiB，ActiveProcessorCount 2 | Xms 128、Xmx 320、Xmn 96 MiB |
| 08:23:48 memory.current | 381.98 MiB | 668.66 MiB |
| anon / file / inactive_file | 346.95 / 30.96 / 10.67 MiB | 623.09 / 35.22 / 3.91 MiB |
| JVM 线程数 / 容器交换占用 | 64 / 0 | 210 / 0 |
| 同分钟两次 memory.events 的 max | 79 → 80 | 1499 → 1506 |
| 两次 pgscan / pgsteal 增量（页） | 64 / 64 | 448 / 448 |
| 两次内存压力 full 累计增量 | 6086 µs | 5263 µs |
| 两次 oom / oom_kill | 均为 0 / 0 | 均为 0 / 0 |

采样依据为 Docker inspect 的生命周期、资源约束及 PID 1 的 JVM 内存参数白名单，线程数取 /proc/1/status。容器内读取 cgroup v2 的 memory.current、memory.max、memory.stat、memory.swap.current、memory.events 与 memory.pressure。inactive_file 是 file 的子集。短暂执行采样命令也会计入 cgroup，触限计数和页回收只能说明有压力，不能用于计算业务请求的失败率。变更实例后重设基数。配置对应[本机服务参数](../../../v2/runtime/compose.acceptance.local.yaml)及[正式覆盖](../../../v2/runtime/compose.formal.yaml)。

## GC 和观测边界

Nacos 在本次启动使用 JDK 17.0.17、Serial GC。仅分析既有日志 `/home/nacos/logs/nacos_gc.log.6` 和 `nacos_gc.log` 中的暂停结束行，按 GC 序号去重。自启动至 08:20 共有 180 次暂停，4 次 Full GC 全部发生在启动后首分钟。06:20 至 08:20 的 GC(156)–GC(179) 共 24 次 Young GC，暂停 P95 按第 23 个顺序统计量为 159.859 ms，最大 166.797 ms。日志中每次回收后均为 119 MiB，精度为整数 MiB。最后一次 08:19:18 记录堆 196 → 119 MiB，日志容量 246 MiB，Metaspace 使用 93187 KiB。样本未覆盖受控峰值。

Gateway 现有指标导出开关关闭，管理端口仅暴露健康检查，未见 JVM 启动参数配置 GC 文件日志。两项服务的 anon 都高于各自堆上限，但 anon 含已驻留的堆页、元空间、线程栈及其他本地分配。GC 后存活量、堆提交量与 cgroup 驻留量不能直接相减来计算直接内存。

## 隔离调优顺序

1. 沿[容量验收](CAPACITY_VERIFICATION.md)分窗复现。固定镜像、拓扑、发行、流量与连接复用条件，分启动、稳定、突增和恢复窗口。优先在容器外采样，按相同时间戳并排记录请求 P95/P99、错误、内存压力、限额事件、页回收、CPU 限流及 GC 暂停。基础窗口与诊断窗口分开，避免将诊断成本归入业务流量。
2. Gateway 先在隔离指标窗口核对堆、直接缓冲池、线程数、连接等待与 Netty 分配。若线程调度或并发缓冲过多，保持 1 核配额和 256 MiB 堆，对照 ActiveProcessorCount 2 与 1，验证路由、限流、授权、长连接、取消和恢复，不预设线程会随该参数成比例减少。
3. Nacos 先在隔离副本区分线程池、元空间、代码缓存与本地分配，测注册、发现、配置更新和订阅重连。若原生分项不足，可在独立诊断窗口使用 JVM 本地内存跟踪对照启动与稳态。仅在确认具体线程池有闲置冗余后单项调节，比较 GC 后存活量、配置传播时间及连接失败数。
4. 保持[性能计划](PERFORMANCE_PLAN.md)的原有门禁。若压力未减、尾延迟恶化、注册或披露异常，撤销隔离参数并重测原配置。若仍需增额，先重算 21 项硬限额及预留。正式变更按现有授权与回退流程另行处理。
