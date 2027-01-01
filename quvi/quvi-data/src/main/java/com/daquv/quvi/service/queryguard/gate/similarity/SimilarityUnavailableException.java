package com.daquv.quvi.service.queryguard.gate.similarity;

/**
 * 유사도 판정을 얻지 못했음을 알리는 실패 신호.
 *
 * <p><b>왜 빈 결과가 아니라 예외인가</b>: 빈 {@link SimilarityResult} 는 게이트에서 "판정 근거 없음
 * → PASS"로 읽힌다. 모델이 죽었는데 그걸 빈 결과로 뭉개면 <b>막아야 할 순간에 통과</b>시키는,
 * 오류비용 비대칭이 가장 비싼 방향의 사고가 난다. 그래서 판정 자체의 실패는 예외로
 * 드러내 게이트가 fail-closed(BLOCK)로 귀결하게 한다("model down → BLOCK").</p>
 *
 * <p>{@code QueryGuardGateService.evaluate} 의 {@code catch (Exception)} 가 이를 받아
 * {@code BLOCK_SIMILARITY_UNAVAILABLE} 로 처리한다. unchecked 인 이유는 판정 경로가
 * 검사 예외를 던지지 않기 때문이다.</p>
 */
public class SimilarityUnavailableException extends RuntimeException {

    public SimilarityUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
