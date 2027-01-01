package com.daquv.quviagent.scim;

/**
 * SCIM 의 오류 하나 — 문이 RFC 7644 의 Error 모양({@code status}·{@code scimType}·{@code detail})으로 답한다. {@code code} 는 감사 줄의
 * 거절 이름이다. 받은 값은 글에 싣지 않는다.
 */
final class ScimError extends RuntimeException {

    private final int status;
    private final String scimType;
    private final String code;

    ScimError(int status, String scimType, String code, String detail) {
        super(detail, null, false, false);
        this.status = status;
        this.scimType = scimType;
        this.code = code;
    }

    int status() {
        return status;
    }

    /** null 이면 맞는 것이 없다. */
    String scimType() {
        return scimType;
    }

    String code() {
        return code;
    }

    static ScimError notFound(String what) {
        return new ScimError(404, null, "notFound", what + " not found");
    }

    static ScimError invalidValue(String detail) {
        return new ScimError(400, "invalidValue", "invalidValue", detail);
    }

    static ScimError invalidFilter(String detail) {
        return new ScimError(400, "invalidFilter", "invalidFilter", detail);
    }

    static ScimError invalidPath(String detail) {
        return new ScimError(400, "invalidPath", "invalidPath", detail);
    }

    static ScimError invalidSyntax(String detail) {
        return new ScimError(400, "invalidSyntax", "invalidSyntax", detail);
    }

    static ScimError mutability(String detail) {
        return new ScimError(400, "mutability", "mutability", detail);
    }

    static ScimError uniqueness(String code, String detail) {
        return new ScimError(409, "uniqueness", code, detail);
    }
}
