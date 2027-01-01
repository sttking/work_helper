package com.daquv.quvi.dto.report;

import java.util.List;

/**
 * PPT 한 벌 — 사용자가 띄워 담은 화면마다 한 장(상세 화면·모달·다른 페이지도 그 사람이 띄운 대로).
 * {@code slides} 의 차례가 곧 슬라이드 차례이고, {@code title} 은 파일 이름이 된다.
 */
public record ReportDeckLayout(
        String title,
        List<ReportSlideLayout> slides) {
}
