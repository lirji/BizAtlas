package bizatlas.v2.authority.domain;

import java.util.regex.Pattern;

import bizatlas.contract.error.ValidationException;

/** 解析治理命令的权威空间。省略空间延续既有参考空间契约。 */
public final class GovernanceWorkspace {
    private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9.-]{0,190}");

    private GovernanceWorkspace() {}

    public static String key(String value) {
        if (value == null) return ExactKnowledge.WORKSPACE;
        if (!KEY.matcher(value).matches()) throw new ValidationException(WorkspaceAccountErrorCode.INVALID_REQUEST);
        return value;
    }
}
