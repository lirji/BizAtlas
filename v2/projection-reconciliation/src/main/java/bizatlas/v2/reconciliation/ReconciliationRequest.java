package bizatlas.v2.reconciliation;

import bizatlas.contract.error.ValidationException;

import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** 事件内容固定到可重放的来源目录，不携带知识正文或账号数据。 */
record ReconciliationRequest(String requestId, long releaseNo, String sourceSha256, int expectedModules) {
    ReconciliationRequest {
        if (requestId == null || !UUID.fromString(requestId).toString().equals(requestId)
                || releaseNo < 1 || releaseNo > 0xffff_ffffL || sourceSha256 == null || !sourceSha256.matches("[a-f0-9]{64}")
                || expectedModules < 1 || expectedModules > 10_000) {
            throw new ValidationException(TaskErrorCode.REQUEST_SOURCE_MISSING);
        }
    }

    static ReconciliationRequest fromSnapshot(String requestId, JsonNode snapshot) {
        var modules = snapshot.path("modules");
        if (!modules.isArray()) {
            throw new ValidationException(TaskErrorCode.SOURCE_MODULES_MISSING);
        }
        return new ReconciliationRequest(requestId, snapshot.path("sequence").asLong(),
                snapshot.path("sourceSha256").asString(), modules.size());
    }
}
