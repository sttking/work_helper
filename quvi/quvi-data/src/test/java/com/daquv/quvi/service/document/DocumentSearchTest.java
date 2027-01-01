package com.daquv.quvi.service.document;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.document.DocumentSearch.Entry;
import com.daquv.quvi.service.document.DocumentSearch.Hit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 질의와 어휘가 겹치는 문서만 후보가 되고, 조사가 질의 쪽에 붙든 색인어 쪽에 붙든 찾으며, 후보 수는
 * 기본 10 최대 50 으로 묶인다.
 *
 * Rule: DOC-C2
 */
class DocumentSearchTest {

    private final List<Entry> entries = List.of(
            new Entry("환불 규정 v3", "환불 가능 기간과 예외 조건, 카드 취소 절차를 설명한다."),
            new Entry("개인정보 처리방침", "수집 항목과 보관 기간, 파기 절차."),
            new Entry("2026년 3분기 회의록", "매출 목표와 환불 정책 변경 논의."),
            new Entry("키로만 선 문서#7.md", null));

    @Test
    @DisplayName("질의와 어휘가 겹치는 문서만 후보가 된다")
    void findsDocumentsByNameOrDescription() {
        assertThat(names(DocumentSearch.rank(entries, "환불", null)))
                .containsExactly("환불 규정 v3", "2026년 3분기 회의록");
    }

    @Test
    @DisplayName("질의어가 더 많이 나오는 문서가 앞선다")
    void moreOccurrencesRankHigher() {
        List<Hit> hits = DocumentSearch.rank(entries, "환불", null);

        assertThat(hits.get(0).name()).isEqualTo("환불 규정 v3");
        assertThat(hits.get(0).score()).isGreaterThan(hits.get(1).score());
    }

    @Test
    @DisplayName("낱말이 여럿이면 어느 낱말이든 맞는 문서가 후보가 되고 점수 순으로 돌려준다")
    void anyMatchedWordMakesACandidate() {
        List<Hit> hits = DocumentSearch.rank(entries, "환불 절차", null);

        assertThat(names(hits)).contains("환불 규정 v3", "개인정보 처리방침", "2026년 3분기 회의록");
        assertThat(hits).isSortedAccordingTo((a, b) -> Double.compare(b.score(), a.score()));
        assertThat(hits).allSatisfy(h -> assertThat(h.score()).isGreaterThan(0));
    }

    @Test
    @DisplayName("색인어에 조사가 붙어 있어도, 질의에 조사가 붙어 있어도 찾는다")
    void koreanParticleIsBridgedBothWays() {
        List<Entry> glued = List.of(new Entry("보고서", "매출액은 전년 대비 늘었다"));
        List<Entry> plain = List.of(new Entry("매출액 보고서", "분기 매출액 추이"), new Entry("인사 규정", "휴가와 근태"));

        assertThat(names(DocumentSearch.rank(glued, "매출액", null))).containsExactly("보고서");
        assertThat(names(DocumentSearch.rank(plain, "매출액은", null))).containsExactly("매출액 보고서");
    }

    @Test
    @DisplayName("다른 낱말이 그대로 든 문서가 k 건 이상이어도 조사로만 이어지는 문서를 점수에 넣는다")
    void particleBridgeHoldsWhenOtherWordFillsK() {
        List<Entry> corpus = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            corpus.add(new Entry("근태 규정 " + i, "출퇴근 기록과 지각 조퇴 결근 처리 기준, 휴가 신청 절차와 승인 단계 " + i));
        }
        corpus.add(new Entry("매출액", null));

        assertThat(names(DocumentSearch.rank(corpus, "매출액은 규정", 10))).contains("매출액");
    }

    @Test
    @DisplayName("대소문자는 가리지 않고, 설명이 없는 문서는 이름으로만 찾는다")
    void caseInsensitiveAndNullDescription() {
        assertThat(names(DocumentSearch.rank(entries, "문서#7", null))).containsExactly("키로만 선 문서#7.md");
        assertThat(names(DocumentSearch.rank(List.of(new Entry("FAQ Guide", null)), "faq", null)))
                .containsExactly("FAQ Guide");
    }

    @Test
    @DisplayName("겹치는 글자가 없는 문서는 후보가 아니다")
    void unrelatedDocumentsAreNotCandidates() {
        assertThat(DocumentSearch.rank(entries, "휴가", null)).isEmpty();
    }

    @Test
    @DisplayName("빈 질의는 아무것도 찾지 않는다")
    void blankQueryFindsNothing() {
        assertThat(DocumentSearch.rank(entries, "   ", null)).isEmpty();
    }

    @Test
    @DisplayName("후보 수는 기본 10, 최대 50, 최소 1 로 묶인다")
    void candidateCountIsBounded() {
        List<Entry> many = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            many.add(new Entry("규정 " + i, "규정 본문 요약 " + i));
        }

        assertThat(DocumentSearch.rank(many, "규정", null)).hasSize(10);
        assertThat(DocumentSearch.rank(many, "규정", 3)).hasSize(3);
        assertThat(DocumentSearch.rank(many, "규정", 500)).hasSize(50);
        assertThat(DocumentSearch.rank(many, "규정", 0)).hasSize(1);
    }

    private static List<String> names(List<Hit> hits) {
        return hits.stream().map(Hit::name).toList();
    }
}
