package com.daquv.quvi.service.queryguard.gate.similarity;

import java.util.List;

/**
 * 한 연결의 판정 이력 전량을 <b>권위에서</b> 읽어 오는 자리.
 *
 * <p>판정이 같은 프로세스 안으로 들어오면서 생긴 seam 이다. 종전에는 pool 이 프로세스 밖에 있어
 * "아직 못 받았다" 는 상태가 있었고, 그 사이에는 이웃이 없다는 답이 나가 게이트가 조용히 열려
 * 있었다. 이제 판정하는 쪽이 권위 옆에 있으므로 <b>첫 판정 전에 스스로 채운다</b> — 이 인터페이스가
 * 그 통로다.
 *
 * <p>구현은 권위(quvi-data 의 Query Guard SQL 이력)를 읽는 쪽이 가지고, 판정 쪽은 <b>언제 부를지만</b> 안다.
 */
public interface SafePoolSource {

    /** 그 연결의 현재 이력 전량 — 빠른 기준점(SAFE)과 느린 증거(timeout 실측·운영자 강등). */
    List<SafePoolEntry> loadSafeEntries(long dbConnectionId);

    /** {@link #loadSafeEntries} 가 safe/timeout 을 파생하는 그 연결의 지금 임계(ms). */
    long executeCapMs(long dbConnectionId);
}
