package com.daquv.quviagent.commandrule;

/**
 * 묻는 이유의 종류 — 무엇 때문에 묻는지 세기 위해 기록에 남는 값. 규칙의 코드가 정한 이름뿐이라 명령·경로·값을 싣지 않는다.
 *
 * <p>⚠ {@code wire} 는 기록에 저장된다 — 이름을 바꾸면 앞의 기록과 따로 세어진다.
 */
public enum AskKind {
    ALWAYS_ASK("always-ask"),
    SECRET_SLOT("secret-slot"),
    PRIVILEGE("privilege"),
    PUSH("push"),
    // 시작 디렉토리 안에 쓰는 것과 /tmp 에 쓰는 것은 따로 센다 — 남의 것을 덮어쓰는 일과 무게가 다르다.
    PUSH_WORK("push-work"),
    PUSH_TMP("push-tmp"),
    PUSH_STARTUP("push-startup"),
    PUSH_SECRET("push-secret"),
    // 읽기 전용 목록
    UNLISTED("unlisted"),
    READ_OPTION("read-option"),
    // 셸
    SYNTAX("syntax"),
    NEWLINE("newline"),
    SUBSTITUTION("substitution"),
    HEREDOC("heredoc"),
    REDIRECT("redirect"),
    REDIRECT_WORK("redirect-work"),
    REDIRECT_TMP("redirect-tmp"),
    EXPANSION("expansion"),
    ENV_PREFIX("env-prefix"),
    ENV_SET("env-set"),
    TMP("tmp"),
    INLINE_CODE("inline-code"),
    WRAPPER("wrapper"),
    // 묻는 목록의 명령
    DELETE("delete"),
    DELETE_TMP("delete-tmp"),
    FILES("files"),
    EDITOR("editor"),
    PROCESS("process"),
    PACKAGES("packages"),
    DISK("disk"),
    ACCOUNTS("accounts"),
    REMOTE("remote"),
    RUNS_OTHER("runs-other"),
    DATABASE("database"),
    SECRETS("secrets"),
    DEPLOY("deploy"),
    GIT("git"),
    GITHUB("github"),
    CONTAINER("container"),
    SERVICE("service"),
    CURL("curl"),
    ARCHIVE("archive"),
    NETWORK("network"),
    SYSTEM("system"),
    CLOUD("cloud"),
    OTHER("other");

    private final String wire;

    AskKind(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }
}
