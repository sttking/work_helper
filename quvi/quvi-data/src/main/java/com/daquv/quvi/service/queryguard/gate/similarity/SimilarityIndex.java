package com.daquv.quvi.service.queryguard.gate.similarity;

/**
 * 한 연결의 pool 로 세운 색인 — 안이 무엇인지는 {@link SimilarityBackend} 만 안다.
 *
 * <p>바깥이 알아야 하는 것은 <b>몇 건이 실제로 들어갔나</b> 하나뿐이다. 받은 수와 다를 수 있고
 * (읽히지 않은 항목), 그 차이는 운영자에게 보이는 유일한 신호다.
 */
public interface SimilarityIndex {

    int size();
}
