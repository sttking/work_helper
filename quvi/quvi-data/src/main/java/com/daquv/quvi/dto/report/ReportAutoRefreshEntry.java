package com.daquv.quvi.dto.report;

/**
 * 운영자의 자동 갱신 목록 한 줄 — 누구의 보고서인가 + 그 보고서의 자동 갱신 창이 그리는 것과 같은 한 벌.
 *
 * @param ownerName 표시 이름. 이름이 없는 계정이면 아이디다
 * @param settings  감시 후보({@code candidates})는 비어 온다 — 목록은 훑고 멈추는 자리라 고를 일이 없고,
 *                  후보 뽑기는 보고서마다 외부 홉이다
 */
public record ReportAutoRefreshEntry(String ownerUserId, String ownerName, ReportAutoRefreshView settings) {
}
