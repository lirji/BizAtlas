package bizatlas.v2.contracts;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;

import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.common.message.MessageQueue;

/** 治理投影先提交业务效果，再向 Broker 确认本批完成的物理队列位置。 */
public final class GovernanceBatchConsumer {
    private static final int MAX_POLLS = 120;
    private static final long POLL_MILLIS = 5_000;

    private GovernanceBatchConsumer() {
    }

    /** 限定独立维护命令的拉取次数，缺省仍只拉一个批次。 */
    public static int limit(String[] args) {
        if (args.length == 0 || args.length > 2) {
            throw new ValidationException(MessageErrorCode.POLL_ARGUMENT_COUNT);
        }
        int polls = args.length == 1 ? 1 : Integer.parseInt(args[1]);
        if (polls < 1 || polls > MAX_POLLS) {
            throw new ValidationException(MessageErrorCode.POLL_LIMIT_OUT_OF_RANGE);
        }
        return polls;
    }

    /**
     * 按物理队列记录下一条偏移量。先逐条提交领域结果，再确认仍拥有对应的队列分配。
     * 当批中途失败时，已提交领域结果可能再次被消费，调用方要以持久化事件身份收敛重复效果。
     *
     * @param confirmed 只接收对应队列位置已经向 Broker 确认的批次
     * @return 本次执行确认的消息数
     */
    public static int run(DefaultLitePullConsumer consumer, int polls, Handler handler,
                          Consumer<BatchReceipt> confirmed) throws Exception {
        consumer.start();
        int total = 0;
        for (int poll = 1; poll <= polls; poll++) {
            var messages = consumer.poll(POLL_MILLIS);
            if (messages.isEmpty()) {
                continue;
            }
            // 每个分区有独立水位。同一批消息不能用一个全局最大值确认。
            var offsets = new LinkedHashMap<MessageQueue, Long>();
            for (var message : messages) {
                handler.apply(message);
                var queue = new MessageQueue(message.getTopic(), message.getBrokerName(), message.getQueueId());
                offsets.merge(queue, message.getQueueOffset() + 1, Math::max);
            }
            if (!consumer.assignment().containsAll(offsets.keySet())) {
                throw new SystemException(MessageErrorCode.CONSUMER_ASSIGNMENT_CHANGED);
            }
            // 无参 commitSync 只更新客户端位置。这里等待 Broker 响应后才报告批次成功。
            consumer.commit(offsets, false);
            var positions = new ArrayList<QueuePosition>(offsets.size());
            for (var entry : offsets.entrySet()) {
                var queue = entry.getKey();
                long next = entry.getValue();
                consumer.getOffsetStore().updateConsumeOffsetToBroker(queue, next, false);
                positions.add(new QueuePosition(queue.getTopic(), queue.getBrokerName(), queue.getQueueId(), next));
            }
            total += messages.size();
            confirmed.accept(new BatchReceipt(poll, messages.size(), List.copyOf(positions)));
        }
        return total;
    }

    /** 投影应用由各领域负责，正常返回表示对应副作用已提交。 */
    @FunctionalInterface
    public interface Handler {
        void apply(MessageExt message) throws Exception;
    }

    /** 只包含已收到 Broker 响应的批次结果与位置。 */
    public record BatchReceipt(int poll, int acknowledged, List<QueuePosition> positions) {}

    /** 物理队列位置是下一条读取偏移量。 */
    public record QueuePosition(String topic, String broker, int queueId, long nextOffset) {}
}
