package com.daquv.quvi.dto.common;

/**
 * 한 instance 가 아직 하고 있는 일.
 *
 * @param requests 답하고 있는 요청의 수 — 열어 둔 알림 스트림은 빼고
 * @param jobs     이 instance 가 쥐고 도는 배경 작업의 수 — lease, Pipeline 실행, Query Guard 사이클, 예약 수집, 가중치 재탐색
 * @param drained  멈춰도 되는가 — 둘 다 0 이다. 앞단에서 빼지 않은 instance 도 한가하면 true 다
 */
public record InstanceStateResponse(String instance, String boot, int requests, long jobs, boolean drained) {
}
