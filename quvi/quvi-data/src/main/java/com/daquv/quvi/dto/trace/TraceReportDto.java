package com.daquv.quvi.dto.trace;

import java.time.LocalDateTime;

/**
 * 그 턴이 만들었거나 다룬 보고서의 좌표 — 발화 상세가 그 보고서로 건너가는 손잡이다.
 *
 * <p>계약: {@code createdAt}/{@code updatedAt} 은 <b>보고서의</b> 시각이지 이 턴의 시각이 아니다.
 * 그래서 "이 턴 뒤에 고쳐졌나" 는 {@code madeHere} 인 턴에서만 뜻이 있다 — 작업 턴은 애초에 남이
 * 만든 보고서를 건드린 것이라 언제나 "고쳐진 뒤" 가 된다.
 */
public record TraceReportDto(
        Long reportId,
        String title,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        boolean madeHere,
        /**
         * 이 턴이 내놓은 그림과 지금 링크가 여는 것이 어긋났나. 시각은 <b>보고서의</b> 것이라 이 턴이 만든
         * 보고서에서만 뜻이 있다 — 작업 턴은 남이 만든 보고서를 건드린 것이라 언제나 "만든 뒤" 가 되고,
         * 그걸 어긋남이라 부르면 매번 거짓 경고가 뜬다.
         */
        boolean changedSinceSaved) {

    /** 파생 판정은 여기서만 정한다 — 호출자가 같은 규칙을 다시 쓰지 않게 이 factory 로만 만든다. */
    public static TraceReportDto of(Long reportId, String title, LocalDateTime createdAt,
                                    LocalDateTime updatedAt, boolean madeHere) {
        return new TraceReportDto(reportId, title, createdAt, updatedAt, madeHere,
                madeHere && updatedAt != null && createdAt != null && updatedAt.isAfter(createdAt));
    }
}
