package com.daquv.quvi.service.federation;

/**
 * 동시 Query Scope 상한 도달 — 이 질의는 substrate 를 열지 못했다.
 *
 * <p>다른 federation 실패와 갈라 두는 이유는 <b>말할 내용이 다르기</b> 때문이다. 추출 실패는 그
 * 문장의 문제라 agent 가 고쳐 쓸 수 있지만 이것은 문장과 무관한 자원 상태다 — 좁혀 쓰라고 말하면
 * 고칠 수 없는 것을 고치라는 신호가 된다.
 */
public class FederationScopeLimitException extends RuntimeException {

    private final int limit;

    public FederationScopeLimitException(int limit) {
        super("동시에 진행 중인 federation 질의가 상한(" + limit + ")에 도달해 이번 질의는 여러 소스를"
                + " 합칠 수 없습니다. 잠시 후 다시 시도하거나, 한 소스만으로 답할 수 있는 질문으로 나눠 주세요.");
        this.limit = limit;
    }

    public int getLimit() {
        return limit;
    }
}
