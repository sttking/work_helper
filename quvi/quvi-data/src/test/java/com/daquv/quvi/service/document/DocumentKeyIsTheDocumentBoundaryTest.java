package com.daquv.quvi.service.document;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;

import com.daquv.quvi.entity.Document;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Document 는 Document Query 결과의 행 하나다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>행 하나가 문서 하나이고, 맥락 컬럼은 이름과 값으로 본문 앞에 붙는다.</li>
 *   <li>한 Document Key 가 행 둘 이상으로 나오면 그 문서는 읽지 않는다 — 어느 행이 그 문서인지 정할 수 없다.</li>
 *   <li>Document identity 는 (문장의 ref, 키 값) 이다 — 문장 이름과 무관하고, 같은 수치는 표기(1·1.0)가 달라도 같다.</li>
 *   <li>Document Key 에서 유도한 이름도 인용 {@code [[이름]]} 으로 가리킬 수 있다 — 인용 괄호와 줄바꿈이 남지 않는다.</li>
 * </ul>
 *
 * Rule: DOC-I1, DOC-I3, DOC-I21
 */
class DocumentKeyIsTheDocumentBoundaryTest {

    @Test
    @DisplayName("행 하나가 문서 하나이고 맥락 컬럼이 머리로 붙는다")
    void oneRowIsOneDocument() throws Exception {
        String document = DocumentRenderer.render(List.of("DOC_KEY", "author", "BODY"),
                List.<Object[]>of(new Object[]{7, "kim", "첫 메시지"}));

        assertThat(document).isEqualTo("author: kim\n\n첫 메시지");
        assertThat(document).as("계약 컬럼은 본문에 섞이지 않는다").doesNotContain("7");
    }

    @Test
    @DisplayName("한 키가 두 행으로 나오면 그 문서는 읽지 않는다")
    void repeatedKeyIsNotRead() {
        assertThatThrownBy(() -> DocumentRenderer.render(List.of("doc_key", "body"), List.of(
                new Object[]{7, "a"}, new Object[]{7, "b"})))
                .isInstanceOf(DocumentRenderer.DuplicateKeyException.class)
                .hasMessageContaining("유일");
    }

    @Test
    @DisplayName("doc_seq 는 계약 컬럼이 아니다 — 내면 맥락 컬럼으로 실린다")
    void docSeqIsJustContext() throws Exception {
        assertThat(DocumentRenderer.render(List.of("doc_key", "doc_seq", "body"),
                List.<Object[]>of(new Object[]{7, 3, "본문"}))).isEqualTo("doc_seq: 3\n\n본문");
    }

    @Test
    @DisplayName("doc_key_ 로 시작해도 번호가 아니면 맥락 컬럼이다 — 출력 계약이 맥락 컬럼으로 보는 것을 문서 글도 싣는다")
    void docKeyPrefixedNameIsContext() throws Exception {
        List<String> columns = List.of("DOC_KEY_1", "doc_key_2", "doc_key_type", "body");

        assertThat(DocumentQueryContract.of(columns).contextColumns()).containsExactly("doc_key_type");
        assertThat(DocumentRenderer.render(columns, List.<Object[]>of(new Object[]{7, "A", "공지", "본문"})))
                .isEqualTo("doc_key_type: 공지\n\n본문");
    }

    @Test
    @DisplayName("Document identity 는 문장의 ref 와 키 값이다 — 수치 표기가 달라도 같은 문서다")
    void identityIsQueryAndKeyValues() {
        DocumentKey fromEnumeration = new DocumentKey(1L, 9L, List.of(BigInteger.valueOf(42), "A-1"));
        DocumentKey fromStoredJson = DocumentKey.parse(fromEnumeration.toJson());

        assertThat(fromStoredJson.identityKey()).isEqualTo(fromEnumeration.identityKey());
        assertThat(DocumentKey.identityKey(9L, List.of(new BigDecimal("42.0"), "A-1")))
                .isEqualTo(fromEnumeration.identityKey());
        assertThat(DocumentKey.identityKey(10L, List.of(42, "A-1")))
                .as("다른 문장의 같은 키 값은 다른 원천이다")
                .isNotEqualTo(fromEnumeration.identityKey());
        assertThat(DocumentKey.identityKey(9L, List.of("42", "A-1")))
                .as("문자 '42' 와 수치 42 는 다른 키다 — 다시 짚을 때 비교가 달라진다")
                .isNotEqualTo(fromEnumeration.identityKey());
    }

    @Test
    @DisplayName("원천 이름이 상한을 넘으면 자르지 않고 키 전체의 지문으로 갈아 끼운다")
    void longNamesStayDistinct() {
        String longName = "q".repeat(250);
        String a = DocumentNames.of(longName, new DocumentKey(1L, 9L, List.of("x".repeat(10) + "1")));
        String b = DocumentNames.of(longName, new DocumentKey(1L, 9L, List.of("x".repeat(10) + "2")));

        assertThat(a).hasSizeLessThanOrEqualTo(Document.MAX_NAME).doesNotEndWith(".md");
        assertThat(a).as("잘라서 같은 이름이 되면 둘째 문서의 원천이 서지 못한다").isNotEqualTo(b);
    }

    @Test
    @DisplayName("색인 전 이름은 문장 이름 뒤에 Document Key 값을 붙인 것이고 파일 확장자를 달지 않는다")
    void standInNameIsQueryNameAndKey() {
        DocumentKey key = new DocumentKey(1L, 9L, List.of(42, "A-1"));

        assertThat(DocumentNames.of("thread", key)).isEqualTo("thread#42|A-1");
        assertThat(DocumentNames.digested("thread", key)).startsWith("thread#~").doesNotEndWith(".md");
    }

    @Test
    @DisplayName("문장 이름이나 키 값에 인용 괄호·줄바꿈이 있어도 색인 전 이름은 인용할 수 있는 꼴이다")
    void standInNameIsACitationTarget() {
        DocumentKey key = new DocumentKey(1L, 9L, List.of("[공지]\n휴가"));

        assertThat(DocumentNames.of("[사내] 규정", key)).isEqualTo("사내 규정#공지 휴가");
        assertThat(DocumentNames.digested("[사내] 규정", key)).startsWith("사내 규정#~").doesNotContain("[", "]");
    }
}
