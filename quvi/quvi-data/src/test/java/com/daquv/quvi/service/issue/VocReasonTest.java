package com.daquv.quvi.service.issue;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 화면(report.js)이 content 첫 줄에 {@code [사유 라벨] 사유} 로 싣는 모양에서 사유를 읽는다.
 *          라벨은 브라우저 언어로 찍히므로 라벨 글자에 기대지 않아야 하고, 그 모양이 아니면 사유는 없다. 알림에는 신고 화면의
 *          고정 목록에 드는 사유만 나간다.
 *
 * Rule: VOC-I8
 */
class VocReasonTest {

    @Test
    void 한국어_라벨_첫_줄에서_사유를_읽는다() {
        assertThat(VocReason.of("[사유] 데이터가 틀려요\n\n상세 설명")).isEqualTo("데이터가 틀려요");
    }

    @Test
    void 영어_라벨도_같은_모양이면_읽는다() {
        assertThat(VocReason.of("[Reason] Wrong data\n\ndetail")).isEqualTo("Wrong data");
    }

    @Test
    void 사유_뒤_본문은_사유에_섞이지_않는다() {
        assertThat(VocReason.of("[사유] A\n[이건 본문] B")).isEqualTo("A");
    }

    @Test
    void 화면을_거치지_않은_모양이면_사유가_없다() {
        assertThat(VocReason.of(null)).isNull();
        assertThat(VocReason.of("")).isNull();
        assertThat(VocReason.of("그냥 본문")).isNull();
        assertThat(VocReason.of("[사유]")).isNull();
        assertThat(VocReason.of("[사유] \n본문")).isNull();
    }

    @Test
    void 알림에는_고정_목록의_사유만_나간다() {
        assertThat(VocReason.listedOf("[사유] 의도는 맞는데, 데이터가 틀려요\n\n상세")).isEqualTo("의도는 맞는데, 데이터가 틀려요");
        assertThat(VocReason.listedOf("[Reason] It misread what I meant\n\ndetail")).isEqualTo("It misread what I meant");
    }

    @Test
    void 목록에_없는_첫_줄은_알림에_사유로_나가지_않는다() {
        // 등록을 직접 부르면 첫 줄에 질문·답·쿼리를 적을 수 있다 — 그 글이 "사유" 로 알림에 실리면 안 된다.
        assertThat(VocReason.of("[사유] 매출 합계가 1,234,567 원")).isEqualTo("매출 합계가 1,234,567 원");
        assertThat(VocReason.listedOf("[사유] 매출 합계가 1,234,567 원\n본문")).isNull();
        assertThat(VocReason.listedOf("[Reason] SELECT * FROM sales")).isNull();
    }
}
