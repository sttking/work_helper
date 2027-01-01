package com.daquv.quviagent.group;

/** Group·Request Attribute 의 바꿈이나 읽기를 거절했다 — 문이 {@code status} 와 {@code code} 로 답한다. 받은 값은 글에 싣지 않는다. */
public final class GroupRejected extends RuntimeException {

    private final String code;
    private final int status;

    GroupRejected(String code, int status, String message) {
        super(message, null, false, false);
        this.code = code;
        this.status = status;
    }

    public String code() {
        return code;
    }

    public int status() {
        return status;
    }

    static GroupRejected invalid(String message) {
        return new GroupRejected("request.invalid", 400, message);
    }

    static GroupRejected forbidden(String message) {
        return new GroupRejected("auth.forbidden", 403, message);
    }

    static GroupRejected unread() {
        return new GroupRejected("group.newerVersion", 409, "part of this was written by a newer version of this server; try again once its deploy is over");
    }

    static GroupRejected notFound() {
        return new GroupRejected("group.notFound", 404, "no such Group");
    }
}
