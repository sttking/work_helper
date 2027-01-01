package com.daquv.quvi.dto.report;

import java.util.List;

/**
 * 고른 구역이 슬라이드 어디에 놓이는지 — 파일을 만들지 않고 자리만 돌려준다. 고르는 창의 미리보기가
 * 이것으로 그려진다: 담는 규칙(다시 쌓기·칸 나누기·배율)은 파일을 만들 때와 같은 코드가 답한다.
 *
 * <p>좌표는 슬라이드 pt 이고 원점은 슬라이드 좌상단이다. {@code index} 는 보낸 요소 목록의 자리이며,
 * 칸 경계를 넘나드는 배경 상자는 조각마다 한 번씩 같은 {@code index} 로 돌아온다.
 * {@code scale} 은 그 조각이 실린 칸의 배율 — 글자 크기를 화면 값에서 옮길 때 쓴다.
 */
public record ReportSlidePlan(
        double slideWidth,
        double slideHeight,
        int columns,
        List<Placement> placements) {

    public record Placement(
            int index,
            double x,
            double y,
            double w,
            double h,
            double scale) {
    }
}
