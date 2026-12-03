package bizatlas.v2.authority.interfaces;

import java.util.List;

import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.ReadMcpCatalog;
import bizatlas.v2.authority.application.VerifyMembership;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;

/** 向 STDIO 适配器提供现有浏览投影缺少的分类清单、全景系统和关系精确版本。 */
@RestController
class McpCatalogApi {
    private final ReadMcpCatalog read;

    McpCatalogApi(ReadMcpCatalog read) {
        this.read = read;
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/mcp/domains")
    ResponseEntity<List<ReadMcpCatalog.Domain>> domains(@AuthenticationPrincipal Jwt user, @PathVariable String sequence) {
        return confirmed(read.domains(AuthorityApi.identity(user), ExactKnowledge.parseNumber(sequence)));
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/mcp/atlas")
    ResponseEntity<ReadMcpCatalog.Atlas> atlas(@AuthenticationPrincipal Jwt user, @PathVariable String sequence) {
        return confirmed(read.atlas(AuthorityApi.identity(user), ExactKnowledge.parseNumber(sequence)));
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/mcp/maps/{topic:[a-z0-9][a-z0-9-]{0,79}}/modules/{module}")
    ResponseEntity<ReadMcpCatalog.ModuleNotes> module(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
            @PathVariable String topic, @PathVariable String module) {
        long release = ExactKnowledge.parseNumber(sequence);
        ExactKnowledge.parseReference(release, module + "@1");
        return confirmed(read.moduleNotes(AuthorityApi.identity(user), release, topic, module));
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/mcp/relations/{id}/{version}")
    ResponseEntity<List<ReadMcpCatalog.Edge>> relations(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                        @PathVariable String id, @PathVariable String version) {
        return confirmed(read.relations(AuthorityApi.identity(user), ExactKnowledge.parse(sequence, id, version)));
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Void> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler({SystemException.class, DataAccessException.class, TransactionException.class, JacksonException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }

    private static <T> ResponseEntity<T> confirmed(VerifyMembership.Read<T> reading) {
        AuthorityApi.requireVisible(reading.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reading.value());
    }
}
