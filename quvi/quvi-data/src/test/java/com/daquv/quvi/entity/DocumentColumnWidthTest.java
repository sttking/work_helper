package com.daquv.quvi.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

/**
 * Purpose: incident — 한글 LLM 설명·오류 문구·이름이 컬럼 폭(바이트)을 넘으면 Oracle 에서 문서 저장이 실패해 한 바퀴의 색인이
 * 중단된다. Document 가 컬럼에 싣는 값은 글자 수가 아니라 UTF-8 바이트로 자른다.
 */
class DocumentColumnWidthTest {

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    @Test
    void koreanValuesFitTheirColumnsInBytes() {
        Document document = Document.builder().universeId(1L).name("a#1.md").sourceRef("{}").build();

        document.indexed("상".repeat(150), "설".repeat(700), "h");
        assertThat(bytes(document.getName())).isLessThanOrEqualTo(Document.MAX_NAME);
        assertThat(bytes(document.getDescription())).isLessThanOrEqualTo(Document.MAX_DESCRIPTION);

        document.indexFailed(DocumentIndexFailure.TRANSIENT, "오".repeat(400), LocalDateTime.now());
        assertThat(bytes(document.getIndexError())).isLessThanOrEqualTo(Document.MAX_INDEX_ERROR);
        assertThat(document.getIndexError()).isNotEmpty();
    }

    @Test
    void aStandInFromTheStartOfAKoreanBodyFitsTheDescriptionColumn() {
        Document document = Document.builder().universeId(1L).name("a#1.md").sourceRef("{}").build();

        document.standIn("본".repeat(500));

        assertThat(bytes(document.getDescription())).isLessThanOrEqualTo(Document.MAX_DESCRIPTION);
    }
}
