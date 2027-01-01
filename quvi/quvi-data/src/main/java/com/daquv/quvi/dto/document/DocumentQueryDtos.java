package com.daquv.quvi.dto.document;

import java.time.LocalDateTime;
import java.util.List;

/** Semantic Layer 화면 Document 탭용 DTO — web_quvi 가 JSON 으로 소비한다. */
public final class DocumentQueryDtos {

    private DocumentQueryDtos() {}

    /**
     * @param confirmRetire 수정이 기존 문서을 은퇴시킬 때 그 규모를 본 뒤 다시 보내는 확인. 없으면 규모만
     *                      돌려주고 저장하지 않는다
     */
    public record SaveRequest(String name, String description, String sql, Long universeSourceId,
                              String operatorUserId, Boolean confirmRetire) {}

    /**
     * @param id  문장의 ref — version 이 바뀌어도 같은 문장을 가리킨다. 화면은 이것으로 짚는다
     * @param sql 목록에서는 null — 본문은 한 건 조회에서만 싣는다
     * @param lastRunStatus active main 의 문장이 마지막으로 돈 결과. 관측이라 version 마다 따로 두지 않는다
     */
    public record View(Long id, String name, String description, Long universeSourceId,
                       String operatorUserId, List<String> keyColumns, boolean hasUpdatedAt,
                       String lastRunStatus, String lastRunMessage,
                       LocalDateTime lastRunAt, long standingDocuments, long retiredDocuments,
                       LocalDateTime createdAt, LocalDateTime updatedAt, String sql) {}

    /** @param error 이 문서를 렌더하지 못한 사유. 있으면 body 는 null */
    public record Sample(List<Object> key, String body, String error) {}

    /**
     * 저장 없이 문장을 한 번 실행해 본 결과.
     *
     * @param documentsCapped 문서 수가 상한에서 끊겼다 — {@code documents} 는 "그 이상"
     * @param duplicateKeys 행 둘 이상으로 나온 Document Key 수 — 하나라도 있으면 저장하지 않는다
     * @param retiring 수정일 때 새 문장이 내지 않는 기존 문서 수. 새 등록이거나 문서 수가 끊겼으면 null
     */
    public record Preview(List<String> keyColumns, boolean hasUpdatedAt,
                          List<String> contextColumns, int documents, boolean documentsCapped,
                          int duplicateKeys, int nullKeyRows, List<Sample> samples,
                          List<String> warnings, Integer retiring) {}

    /**
     * @param saved false 면 은퇴 확인이 필요해 저장하지 않았다 — {@code preview.retiring} 이 그 규모
     */
    public record SaveResult(boolean saved, View query, Preview preview) {}

    /** 문서 하나의 항목 쓰기 — 비운 칸은 지금 값을 둔다. */
    public record EntryRequest(String name, String description) {}

    /** @param retiringDocuments 이 지움이 main 에 오르면 은퇴할 문서 수 */
    public record Deleted(Long id, int retiringDocuments) {}

    /**
     * 문장이 낸 문서 하나 — 이 version 이 보는 항목과 Document Indexer 가 쓴 항목.
     *
     * @param name        이 version 의 이름 — 쓴 항목이 있으면 그것
     * @param generatedName Document Indexer 의 이름 — 쓰기 전에는 Document Key 에서 유도한 이름
     * @param written     이 version 에서 사람이나 agent 가 쓴 항목이 있다
     * @param drifted     쓴 뒤에 본문이 바뀌었다
     * @param state       STANDING | RETIRED
     * @param indexState  INDEXED | PENDING | FAILED
     * @param indexFailureKind FAILED 일 때 그 종류. 다시 쓰는 시기를 정한다
     * @param nextAttemptAt 이 시각 전에는 다시 쓰지 않는다. null 이면 다음 정합 또는 본문이 바뀔 때
     * @param indexFailedAt 마지막으로 생성이 실패한 시각. 이 칸이 생기기 전에 실패한 문서는 다시 실패할 때까지 null
     */
    public record DocumentView(Long documentId, String name, String description, String generatedName,
                               String generatedDescription, boolean written, boolean drifted, String writtenBy,
                               String state, String retiredReason, String indexState, String indexError,
                               String indexFailureKind, LocalDateTime nextAttemptAt, LocalDateTime indexFailedAt,
                               LocalDateTime indexedAt, LocalDateTime updatedAt) {}
}
