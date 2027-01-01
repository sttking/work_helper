package com.daquv.quviagent.identity;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

/**
 * 등록된 밖의 서버 하나에만 닿는 토큰 — quring 이 그 서버의 인가 서버로서 찍는다. 사람({@code sub})과 {@code aud} 에 더해 {@code
 * scopes} 만 싣고, quvi 의 claim 은 싣지 않는다. 쓸 수 없는 계정이면 비어 있다. 호출마다 부르고 담아 두지 않는다.
 */
public interface RegisteredServerTokens {

    Optional<String> mintFor(String userId, String audience, Set<String> scopes);

    /** 위와 같되 토큰이 {@code lifetime} 만 산다 — 한 번 쓰고 마는 토큰(결과 파일 링크의 ticket)이 길게 남지 않게. */
    Optional<String> mintFor(String userId, String audience, Set<String> scopes, Duration lifetime);
}
