package bizatlas.v2.authority.interfaces;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.BusinessHttpStatus;
import org.springframework.http.ResponseEntity;

/** 审核、发行和撤回统一映射领域分类，沿用现有空响应体契约。 */
final class PublicationHttpErrors {
    private PublicationHttpErrors() {}

    static ResponseEntity<Void> rejected(BusinessException failure) {
        return ResponseEntity.status(BusinessHttpStatus.resolve(failure.error())).build();
    }
}
