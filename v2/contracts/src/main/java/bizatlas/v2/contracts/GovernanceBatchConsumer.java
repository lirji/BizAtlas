package bizatlas.v2.contracts;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.common.message.MessageQueue;

/** 治理投影先提交业务效果，再向 Broker 确认本批完成的物理队列位置。 */
public final class GovernanceBatchConsumer {
    private static final int MAX_POLLS = 120;
    private static final long POLL_MILLIS = 5_000;

    private GovernanceBatchConsumer() {
    }

    /** 同一治理消费组持续复用已记录的位点，新组从保留的事件开头追平。 */
    public static DefaultLitePullConsumer consumer(String group, String nameserver) {
        var consumer = new DefaultLitePullConsumer(group);
        consumer.setNamesrvAddr(nameserver);
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setAutoCommit(false);
        consumer.setPullBatchSize(4);
        consumer.setPullThreadNums(2);
        consumer.setPullThresholdForAll(32);
        consumer.setPullThresholdForQueue(8);
        return consumer;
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
            total += poll(consumer, poll, handler, confirmed);
        }
        return total;
    }

    /** 复用常驻组的连接与队列分配。任一批失败后退出客户端，由持久位点恢复。 */
    public static void follow(DefaultLitePullConsumer consumer, BooleanSupplier running, Handler handler,
                              Consumer<BatchReceipt> confirmed) throws Exception {
        consumer.start();
        for (int poll = 1; running.getAsBoolean() && !Thread.currentThread().isInterrupted(); poll++) {
            poll(consumer, poll, handler, confirmed);
        }
    }

    private static int poll(DefaultLitePullConsumer consumer, int poll, Handler handler,
                            Consumer<BatchReceipt> confirmed) throws Exception {
        var messages = consumer.poll(POLL_MILLIS);
        if (messages.isEmpty()) {
            return 0;
        }
        // 每个物理队列各自确认。持久化或 Broker 确认可失败，业务按原事件身份重做。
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
        confirmed.accept(new BatchReceipt(poll, messages.size(), List.copyOf(positions)));
        return messages.size();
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
