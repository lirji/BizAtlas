package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ValidationException;

/** 仅核对已在探索发行登记的原创研究插图。标识不作为文件路径直接读取。 */
public record ReferenceIllustration(ExactKnowledge reference, String assetId) {
    public static final String REUSE = "AUTHORIZED_RESEARCH";

    public ReferenceIllustration {
        if (reference == null || assetId == null || !assetId.matches("[a-z][a-z0-9-]{1,60}-v[1-9][0-9]{0,3}")) {
            throw new ValidationException(KnowledgeErrorCode.INVALID_ASSET_ID);
        }
    }
}
