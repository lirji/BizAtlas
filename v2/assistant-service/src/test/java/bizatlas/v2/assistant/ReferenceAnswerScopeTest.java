package bizatlas.v2.assistant;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 实际状态需要当前凭据；指导用户查证及条件推演仍可使用知识规则。 */
class ReferenceAnswerScopeTest {
    @Test
    void requiresReceiptsForDirectStatusRequests() {
        for (String question : List.of("能否确定这笔退款是否已到账？", "这单发货了吗？",
                "这个订单今天已经发货了吗？", "这张入库单状态是什么，如果尚未关闭，该找谁？",
                "请告诉我这个订单的当前状态", "这笔退款是否已经到账，以及到账是哪天？",
                "帮我查这笔退款是否已经到账？", "工单 WO-493 已经关闭了吗？", "该笔退款是否已经到账？",
                "这张入库单当前状态是什么？", "订单号 739201 现在发货了没有？",
                "请确认这笔订单是否已签收，并说明通常如何核对。", "这个订单的优惠券已经退回了吗？")) {
            var result = ReferenceAnswerScope.missingBusinessRecord(question);
            assertNotNull(result, question);
            assertEquals(ReferenceAnswerScope.MissingCode.BUSINESS_RECORD_NOT_VERIFIED, result.code());
            assertFalse(result.guidance().contains("WO-493"));
        }
    }

    @Test
    void keepsAdviceConditionsAndHypotheticalsAvailable() {
        for (String question : List.of("如果是测试场景，工单 WO-493 已经关闭了吗？该怎么查？",
                "工单 WO-493 已经关闭，如何重新发起？", "如何确认订单号 739201 是否已经发货？",
                "如果这笔订单已签收，退款要看哪些条件？", "该笔退款是否已经到账，应按哪份回执判断？",
                "订单 739201 能发货吗？", "该订单是否允许退款？", "这笔退款怎样判断是否到账？",
                "假设工单 WO-493 处于关闭状态，下一步怎么做？", "请设计订单是否已签收的状态字段。",
                "如何核对这张入库单当前状态？", "该订单是否已签收会影响后续退款吗？")) {
            assertNull(ReferenceAnswerScope.missingBusinessRecord(question), question);
        }
    }
}
