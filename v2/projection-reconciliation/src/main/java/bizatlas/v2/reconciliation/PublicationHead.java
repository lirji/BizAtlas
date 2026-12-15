package bizatlas.v2.reconciliation;

import bizatlas.contract.error.ValidationException;
import java.util.UUID;

/** Authority 在一次读取中提供的发行指针、冻结输入及回执计数。旧目录没有原生发布事件。 */
record PublicationHead(long manifestId, long releaseNo, String eventId, String batchSha, String searchSha,
                       Integer expectedCards, Long policyEpoch, Integer verifiedComponents, long headEpoch) {
    PublicationHead {
        if (manifestId <= 0 || releaseNo <= 0 || headEpoch < 0) throw new ValidationException(TaskErrorCode.SCHEDULED_INPUT_INVALID);
    }

    /** 仅策略水位变化不改变原生发行内容，下一次登记仍按新水位获得独立键。 */
    boolean samePublication(PublicationHead other) {
        return equals(new PublicationHead(other.manifestId, other.releaseNo, other.eventId, other.batchSha,
                other.searchSha, other.expectedCards, other.policyEpoch, other.verifiedComponents, headEpoch));
    }

    /** 仅在原生引用完整时登记；预装中、缺失回执或异常来源交给下次调度重读并立即告警。 */
    void requirePublished() {
        if (eventId == null || !UUID.fromString(eventId).toString().equals(eventId)
                || batchSha == null || !batchSha.matches("[0-9a-f]{64}")
                || searchSha == null || !searchSha.matches("[0-9a-f]{64}")
                || expectedCards == null || expectedCards <= 0 || policyEpoch == null || policyEpoch < 0
                || !Integer.valueOf(4).equals(verifiedComponents)) {
            throw new ValidationException(TaskErrorCode.SCHEDULED_DIVERGENCE);
        }
    }
}
