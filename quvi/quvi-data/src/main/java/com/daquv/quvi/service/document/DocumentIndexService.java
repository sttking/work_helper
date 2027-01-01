package com.daquv.quvi.service.document;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.repository.DocumentRepository;
import com.daquv.quvi.service.sl.DescriptionCitations;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Document Index — Document Query 를 정합해 문서를 세우고 거두고, 쓰여 있는 항목을 찾고 본문을 읽는다.
 *
 * <p>quvi-data 는 항목(name·description)을 쓰지 않는다 — 쓰지 않은 문서는 쓰는 쪽이 생길 때까지 PENDING 으로 남는다.
 * 검색은 질문이 올 때마다 RDB 의 Document 행과 version 의 쓴 항목에서 바로 한다 — 인스턴스 사이에 맞출 파생 상태가 없다.
 * 본문은 여기 없고 읽을 때 고객 DB 에서 가져온다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentIndexService {

    private final DocumentRepository documentRepository;
    private final DocumentEntries entries;
    private final DocumentReconcileService reconcileService;
    private final DocumentContentSource contentSource;
    private final DocumentSqlRunner sqlRunner;

    /**
     * @param stood 이번에 새로 선 문서
     * @param retired 이번에 은퇴한 문서
     * @param indexed 항상 0 — quvi-data 는 항목을 쓰지 않는다
     * @param failed 항상 0 — 쓰지 않은 문서는 실패가 아니라 PENDING 이다
     * @param readFailed 열거를 끝까지 못 해 문서 집합을 판정하지 않았다
     */
    public record Refreshed(int documents, int stood, int retired, int indexed, int failed, boolean readFailed) {

        static Refreshed none() {
            return new Refreshed(0, 0, 0, 0, 0, false);
        }

        Refreshed plus(Refreshed other) {
            return new Refreshed(documents + other.documents, stood + other.stood, retired + other.retired,
                    indexed + other.indexed, failed + other.failed, readFailed || other.readFailed);
        }
    }

    /** active main 의 문장 하나의 정합 — 문서를 세우고 거둘 뿐 항목은 쓰지 않는다. {@code force} 는 호출부 호환으로 남았고 쓰이지 않는다. */
    public Refreshed refresh(DocumentQuery query, boolean force) {
        DocumentReconcileService.Reconciled reconciled = reconcileService.reconcile(query);
        return new Refreshed(reconciled.documents(), reconciled.stood(), reconciled.retired(), 0, 0,
                reconciled.failed());
    }

    // ─── 검색 ─────────────────────────────────────────────────────────

    /** 이 version 에서 서 있는 문서의 항목에서 질의어를 찾는다. 인용 괄호는 점수에서 뺀다 — 괄호는 단어가 아니다. */
    List<DocumentSearch.Hit> find(Long universeId, Long versionId, String query, Integer k) {
        List<DocumentSearch.Entry> corpus = entries.standing(universeId, versionId).stream()
                .map(e -> new DocumentSearch.Entry(e.name(), e.description(),
                        e.description() == null ? null : DescriptionCitations.strip(e.description())))
                .toList();
        return DocumentSearch.rank(corpus, query, k);
    }

    /** 문서 함수를 풀어 낸 agent 문장을 실행한다. */
    public SqlResult execute(String sql) {
        return sqlRunner.run(sql);
    }

    /** 이 Universe 에 이름으로 읽을 수 있는 문서가 하나라도 있는가. */
    public boolean hasDocuments(Long universeId) {
        return documentRepository.countByUniverseIdAndRetiredAtIsNull(universeId) > 0;
    }

    // ─── 읽기 ─────────────────────────────────────────────────────────

    /** {@link #read} 의 한 구간. {@code nextOffset} 이 null 이면 끝이다. */
    public record Slice(String name, int offset, int length, int totalChars, Integer nextOffset, String text) {}

    /**
     * 문서 한 건의 본문 구간을 고객 DB 에서 읽는다 — 담당자 권한으로, 호출 시점의 내용을.
     *
     * @param maxChars 한 번에 돌려줄 글자 수 상한 (읽기 예산)
     * @throws DocumentReadRefusal 이름이 없거나 은퇴했거나 읽지 못했을 때 — 이유가 agent 에게 그대로 돌아간다
     */
    public Slice read(Long universeId, Long versionId, String name, int offset, Integer length, int maxChars) {
        Document document = entries.byName(universeId, versionId, name)
                .map(DocumentEntries.Effective::document)
                .orElseThrow(() -> new DocumentReadRefusal("이 이름의 Document 가 없습니다: '" + name
                        + "' — DOCUMENT_SEARCH 가 돌려준 name 을 그대로 쓰세요."));
        DocumentContentSource.Content content;
        try {
            content = contentSource.fetch(document);
        } catch (IOException e) {
            // 실패 사유에는 Document Key·Document Query 이름과 고객 DB 의 거부 원문이 실린다 — log 에는 요약만 남기고
            // agent 에는 실패의 갈래만 돌려준다.
            log.warn("[document-index] DOCUMENT_READ 실패 documentId={} name='{}': {}",
                    document.getDocumentId(), name, DocumentReadFailure.logSummary(e));
            throw new DocumentReadRefusal("Document '" + name + "' 의 본문을 읽지 못했습니다 — " + readFailureReason(e));
        }
        // 항목을 쓰는 쪽도 이 함수로 읽는다 — 여기서 남기지 않으면 쓴 항목이 견줄 checksum 이 없어 본문이 바뀌어도 drift 가 되지 않는다.
        if (!Objects.equals(content.checksum(), document.getRawHash())) {
            documentRepository.recordRawHash(document.getDocumentId(), content.checksum());
        }
        String body = content.body();
        int total = body.length();
        int from = Math.max(0, Math.min(offset, total));
        int want = length == null ? maxChars : Math.max(1, Math.min(length, maxChars));
        int to = Math.min(total, from + want);
        if (to < total && to > from && Character.isHighSurrogate(body.charAt(to - 1))) {
            to--; // 서로게이트 쌍을 가르지 않는다
        }
        return new Slice(name, from, to - from, total, to < total ? to : null, body.substring(from, to));
    }

    // agent 가 답에서 "잠시 뒤 다시" 와 "사람이 고쳐야 읽힌다" 를 가를 수 있게 갈래마다 오래 갈지를 함께 말한다.
    private static String readFailureReason(IOException e) {
        DocumentReadFailure.Kind kind = e instanceof DocumentReadFailure failure
                ? failure.kind() : DocumentReadFailure.Kind.CUSTOMER_DB;
        return switch (kind) {
            case WITHDRAWN -> "이 Document 를 낸 Document Query 가 active main 에서 거둬졌습니다."
                    + " 사람이 문장을 되살리기 전에는 계속 읽히지 않습니다.";
            case STATEMENT -> "이 Document 를 낸 Document Query 를 실행할 수 없습니다 (본문이 비었거나 읽기 전용이 아니거나"
                    + " DB Source 가 풀리지 않음). 사람이 문장을 고치기 전에는 계속 읽히지 않습니다.";
            case OPERATOR -> "이 Document 를 낸 Document Query 의 Operator 가 없거나 더 이상 유효하지 않습니다."
                    + " 다른 신원으로 대신 읽지 않으며, 사람이 Operator 를 다시 정하기 전에는 계속 읽히지 않습니다.";
            case NO_ROW -> "Document Query 가 지금 이 Document 의 행을 내지 않습니다. 원본에서 지워졌거나 문장·권한이"
                    + " 바뀌었을 수 있습니다.";
            case DUPLICATE_KEY -> "Document Query 가 이 Document 의 Document Key 로 행을 둘 이상 내 어느 행이 이 Document"
                    + " 인지 정할 수 없습니다. 사람이 문장을 고치기 전에는 계속 읽히지 않습니다.";
            case QUERY_GUARD -> "Query Guard 가 이 Document 를 낸 Document Query 의 읽기를 운영 DB 에 무겁다고 판정해 실행하지"
                    + " 않았습니다. 사람이 문장을 가볍게 고치거나 Query Guard 판정이 바뀌기 전에는 계속 읽히지 않습니다.";
            case CUSTOMER_DB -> "고객 DB 가 Operator 권한의 읽기를 거부했거나 실행하지 못했습니다 (권한 거부·문장 오류·연결"
                    + " 장애 중 무엇인지는 가를 수 없음). 일시 장애라면 다시 읽으면 읽힐 수 있습니다.";
        };
    }

    /** DOCUMENT_READ 가 응답으로 돌려주는 거절 — 문서 이름이 틀렸거나 읽지 못한 것이라 agent 가 고쳐 다시 부른다. */
    public static class DocumentReadRefusal extends RuntimeException {
        public DocumentReadRefusal(String message) {
            super(message);
        }
    }
}
