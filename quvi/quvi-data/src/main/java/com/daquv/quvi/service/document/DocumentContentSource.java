package com.daquv.quvi.service.document;

import java.io.IOException;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.util.Hashes;

import lombok.RequiredArgsConstructor;

/**
 * 문서 하나의 본문을 고객 DB 에서 읽는다. 정본은 고객 DB 이고 quvi-data 는 사본을 두지 않는다.
 *
 * <p><b>이 클래스는 소멸을 관측하지 않는다.</b> 문서 하나를 짚어 0행이 나온 것은 문서가 사라진 것일 수도, 문장·권한이
 * 바뀐 것일 수도 있어 가를 수 없다. 무엇이 사라졌는지는 끝까지 센 열거({@link DocumentReconcileService})만 판정한다.
 */
@Component
@RequiredArgsConstructor
public class DocumentContentSource {

    /** 토큰의 유도 방식이 바뀌면 형태로 드러나게 하는 접두어. */
    private static final String STAMP_PREFIX = "t:";

    private final DocumentQueryReader reader;

    /** @param checksum 본문 바이트의 sha256 — 변경 판정의 기준 */
    /**
     * @param body     맥락 컬럼 머리와 본문을 합친 문서 글 — 설명을 짓고 바뀜을 재는 것
     * @param bodyText 본문 컬럼만 — 항목이 싣는 고객 글은 본문 앞부분뿐이라(DOC-I4) 대신 설명은 여기서 자른다
     */
    public record Content(String body, String checksum, String bodyText) {
        public Content(String body, String checksum) {
            this(body, checksum, body);
        }
    }

    /**
     * 열거가 낸 한 Document Key 의 (갱신시각 최댓값, 행 수) 에 그 열거를 낸 문장의 지문({@link #statementStamp})을 붙인 것이
     * 토큰이다 — 행 수를 함께 쓰는 것은 키가 유일하지 않게 된 것도 토큰이 움직여 다시 읽히게 하려는 것이다. 갱신시각이
     * 없으면 {@code null}: 값싼 증거가 없어 내용을 읽는다. 0행이어도, 갱신시각 컬럼은 있으나 그 값이 비어 있어도 {@code null}.
     */
    public static String versionOf(DocumentQuery query, DocumentQueryReader.Listed listed, String statementStamp) {
        if (!query.updatedAtPresent()) {
            return null;
        }
        // 비어 있는 갱신시각은 본문이 고쳐져도 움직이지 않는다 — 토큰으로 삼으면 행 수만 남아 편집을 영영 못 본다.
        if (listed.rows() == 0 || listed.maxUpdatedAt() == null) {
            return null;
        }
        return STAMP_PREFIX + listed.maxUpdatedAt() + "/n:" + listed.rows() + "/s:" + statementStamp;
    }

    /** 문서 글을 정하는 문장(본문과 DB Source)의 지문. */
    public static String statementStamp(DocumentQueryReader.Located at) {
        // 갱신시각·행 수는 문장이 무엇을 어떻게 읽는지 모른다 — 맥락 컬럼을 더하거나 본문 식을 고친 수정이 main 에 오르면
        // 모든 문서의 글이 바뀌는데 그 쌍은 그대로라, 지문이 없으면 어느 문서도 다시 읽히지 않는다. 지문이 바뀐 다음 정합은
        // 문서마다 한 번 읽고 checksum 이 정한다 — 글이 같으면 LLM 은 부르지 않는다.
        return Hashes.sha256Hex(at.query().getUniverseSourceId() + "\n" + at.sql(), 8);
    }

    /**
     * @throws IOException 문서가 0행일 때도 — 빈 문서를 내면 내용이 비워진 것으로 읽혀 설명이 교정된다.
     *                     갱신은 보류되고 설명은 그대로다. 키가 유일하지 않으면
     *                     {@link DocumentRenderer.DuplicateKeyException}
     */
    public Content fetch(Document document) throws IOException {
        DocumentKey key = DocumentKey.parse(document.getSourceRef());
        DocumentQueryReader.Located at = locate(key);
        DocumentQueryReader.Rows rows = reader.document(at, key);
        if (rows.rows().isEmpty()) {
            throw new DocumentReadFailure(DocumentReadFailure.Kind.NO_ROW, "Document Query '" + at.query().getName()
                    + "' 이 이 키의 행을 내지 않았습니다: " + key.key() + " — 사라졌는지는 다음 열거가 판정합니다.");
        }
        String body = DocumentRenderer.render(rows.columns(), rows.rows());
        return new Content(body, Hashes.sha256Hex(body), DocumentRenderer.bodyOf(rows.columns(), rows.rows()));
    }

    private DocumentQueryReader.Located locate(DocumentKey key) throws IOException {
        if (key.queryRef() == null) {
            throw new DocumentReadFailure(DocumentReadFailure.Kind.WITHDRAWN,
                    "이 Document 를 낸 Document Query 가 더 이상 없습니다.");
        }
        return reader.locateOnMain(key.universeId(), key.queryRef());
    }
}
