package com.daquv.quviagent.identity;

import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * 요청의 신원 토큰을 검증해 그 사람의 키를 낸다. 서명·{@code iss}·{@code aud}·{@code exp} 를 배포가 설정한 신뢰 발급자 기준으로
 * 보는 구현이 이 자리를 채운다(S2g).
 *
 * <p>계약: 헤더가 없거나, 모양이 틀리거나, 검증에 실패하면 비어 있다 — 검증하지 않은 값으로 사람을 만들지 않는다. 구현이 없는 배포는
 * 이것을 쓰는 면을 켜지 못한다.
 */
public interface IdentityVerifier {

    /** @param authorization {@code Authorization} 헤더 값, 없으면 null */
    Optional<PersonKey> verify(String authorization);

    /**
     * 요청보다 오래 사는 연결이 되묻는 것 — 이 토큰을 받아 간 로그인과 그 계정이 아직 서 있는가. 토큰의 만료는 보지 않는다: 열린
     * 연결은 토큰보다 오래 산다.
     *
     * @param authorization 방금 {@link #verify} 를 통과한 값
     */
    default BooleanSupplier standing(String authorization) {
        return () -> true;
    }
}
