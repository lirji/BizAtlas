package bizatlas.common;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import bizatlas.contract.error.ErrorCode;
import bizatlas.contract.error.InfrastructureException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class WireCompatibilityTest {
    @Test void rowAndDigestPreserveFrozenRepresentation() {
        var payload = Rows.row("release", 75, "nextCursor", null, "omitted", null, "parentKey", null);
        assertEquals(List.of("release", "nextCursor", "parentKey"), new ArrayList<>(payload.keySet()));
        var json = JsonMapper.builder().build();
        var node = json.readTree("{\"label\":\"候选\",\"missing\":null}");
        assertEquals("候选", JsonFields.textField(node, "label"));
        assertNull(JsonFields.textField(node, "missing"));
        assertEquals("\"候选\"", JsonFields.wire(node, "label"));
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                HexFormat.of().formatHex(ContentDigest.sha256("abc")));
    }

    @Test void securityFailureKeepsWireCodeAndPublicMessage() {
        var request = new MockHttpServletRequest();
        request.setAttribute("traceId", "fixed-test-trace");
        var failure = ApiError.payload(request, ApiError.problem(ApiError.Code.ACCESS_DENIED));
        assertEquals("FORBIDDEN", failure.get("code"));
        assertEquals(403, failure.get("status"));
        assertEquals("请求未通过访问校验", failure.get("message"));
        assertEquals("fixed-test-trace", failure.get("traceId"));
        assertEquals("urn:bizatlas:problem:forbidden", failure.get("type"));
    }

    @Test void internalValidationIdentityAndCauseAreIsolatedFromWirePayload() {
        var cause = new IllegalArgumentException("内部解析细节");
        var error = ApiError.invalid(ApiError.Code.INVALID_RESOURCE_ID, cause);
        var wire = ApiError.payload(new MockHttpServletRequest(), error);
        assertEquals("INVALID_ARGUMENT", wire.get("code"));
        assertEquals("草稿或插图标识无效", wire.get("message"));
        assertSame(cause, error.getCause());
        assertSame(ApiError.Code.INVALID_RESOURCE_ID, error.error());
        assertEquals(ErrorCode.FailureCategory.VALIDATION, error.error().category());
        assertFalse(wire.containsValue(cause.getMessage()));
        var io = new InfrastructureException(ApiError.Code.READ_RETRY, "依赖回执暂不可用", cause);
        assertInstanceOf(java.io.IOException.class, io);
        assertSame(cause, io.getCause());
    }
}
