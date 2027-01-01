package com.daquv.quvi.entity;

/**
 * Issue 가 가리키는 대상의 종류와 그 ref 의 모양. BRANCH·PULL_REQUEST·PULL_REQUEST_REF 의 ref 는 branch 의 versionId 다.
 * BRANCH·PULL_REQUEST 는 닫는 연결 — 그 Branch 가 merge 되면 그것을 가리키는 열린 Issue 가 닫힌다. PULL_REQUEST_REF 는
 * 같은 Pull Request 를 참조만 한다. 나머지도 가리킴일 뿐 상태를 옮기지 않는다.
 */
public enum IssueLinkType {
    /** ref = workflowId (Trace 의 turn) */
    TRACE,
    /** ref = VOC id */
    VOC,
    /** ref = Suggestion id */
    SUGGESTION,
    /** ref = Eval Case id */
    EVAL_CASE,
    /** ref = branch versionId */
    BRANCH,
    /** ref = PR 이 열린 branch 의 versionId */
    PULL_REQUEST,
    /** ref = PR 이 열린 branch 의 versionId — merge 돼도 닫지 않는다 */
    PULL_REQUEST_REF;

    /** 요청이 보낸 이름 → 종류. Agent Test 시절의 {@code TEST_CASE} 도 받는다 — 옛 client 와 남은 대화 기록이 그 이름으로 보낸다. */
    public static IssueLinkType parse(String name) {
        return "TEST_CASE".equals(name) ? EVAL_CASE : valueOf(name);
    }

    /** 이 Universe 의 Branch 만 받는 연결 — ref 가 branch 의 versionId 다. */
    public boolean pointsAtBranch() {
        return this == BRANCH || this == PULL_REQUEST || this == PULL_REQUEST_REF;
    }

    public boolean closesOnMerge() {
        return this == BRANCH || this == PULL_REQUEST;
    }
}
