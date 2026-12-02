package bizatlas.common;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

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
}
