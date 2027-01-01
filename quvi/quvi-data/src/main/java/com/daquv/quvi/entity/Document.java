package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import com.daquv.quvi.util.Utf8Text;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Document Query 가 낸 문서 하나의 좌표와 색인 항목. 본문은 두지 않는다 — 정본은 고객 DB 이고 {@code rawHash}
 * 는 마지막으로 읽은 본문의 checksum 이다.
 *
 * <p>sequence 만 옛 이름({@code seq_quvi_origin})으로 남는다 — 표를 개명해도 sequence 는 개명하지 않는 것이 규약이다.
 *
 * <p>{@code name} 은 Universe 안에서 유일하다 — agent 가 이름으로 문서를 짚는다. 색인 전에는 Document
 * Key 에서 유도한 이름이고, LLM 이 쓴 이름이 들어오면 그것으로 바뀐다.
 */
@Entity
@Table(name = "quvi_document",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_quvi_document_universe_id_name",
                columnNames = {"universe_id", "name"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Document {

    public static final String SOURCE_DOCUMENT_QUERY = "DOCUMENT_QUERY";

    /** 사람이 문장을 거뒀다. 결정이라 되살리는 길은 다시 등록하는 것이다. */
    public static final String RETIRED_UNDESIGNATED = "UNDESIGNATED";
    /** 끝까지 센 열거에서 그 Document Key 가 사라졌다. */
    public static final String RETIRED_SOURCE_GONE = "SOURCE_GONE";

    /** name·description 이 아직 쓰이지 않았거나 본문이 바뀌어 다시 써야 한다. */
    public static final String INDEX_PENDING = "PENDING";
    public static final String INDEX_INDEXED = "INDEXED";
    /** 마지막 시도가 실패했다 — 키에서 유도한 이름으로 검색에는 들어 있고 다음 정합에서 다시 쓴다. */
    public static final String INDEX_FAILED = "FAILED";

    public static final int MAX_NAME = 200;
    public static final int MAX_DESCRIPTION = 1000;
    public static final int MAX_INDEX_ERROR = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_origin")
    @SequenceGenerator(name = "seq_quvi_origin", sequenceName = "seq_quvi_origin", allocationSize = 50)
    @Column(name = "document_id", nullable = false)
    private Long documentId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "name", nullable = false, length = MAX_NAME)
    private String name;

    /** 마지막으로 읽은 본문의 checksum. 한 번도 읽지 않았으면 null. */
    @Column(name = "raw_hash", length = 64)
    private String rawHash;

    @Column(name = "source_type", nullable = false, length = 32)
    private String sourceType;

    /** Document Key JSON — 이 문서의 좌표다. identity 는 이름이 아니라 이것이다. */
    @Column(name = "source_ref", length = 1024)
    private String sourceRef;

    /** 마지막으로 본 변경 토큰. 값싼 증거가 없는 문장이면 null. */
    @Column(name = "source_version", length = 256)
    private String sourceVersion;

    @Column(name = "description", length = MAX_DESCRIPTION)
    private String description;

    @Column(name = "index_state", nullable = false, length = 16)
    private String indexState = INDEX_PENDING;

    @Column(name = "index_error", length = MAX_INDEX_ERROR)
    private String indexError;

    @Column(name = "indexed_at")
    private LocalDateTime indexedAt;

    /** 마지막으로 본문(또는 변경 토큰)을 확인한 시각 — 토큰이 없는 문장이 다시 읽을 때를 정하는 기준이다. */
    @Column(name = "checked_at")
    private LocalDateTime checkedAt;

    /** name·description 을 쓴 시점의 본문 checksum — {@code rawHash} 와 다르면 다시 쓴다. */
    @Column(name = "indexed_hash", length = 64)
    private String indexedHash;

    @Column(name = "retired_at")
    private LocalDateTime retiredAt;

    @Column(name = "retired_reason", length = 32)
    private String retiredReason;

    /**
     * 연속 소멸 관측 횟수 — 끝까지 센 열거에서 연속 N회 없어야 은퇴한다. 한 번의 관측으로 은퇴하면 원천의
     * 일시적 재적재(지웠다 다시 넣기)가 문서를 검색에서 뺀다. 다시 보이면 0 으로 돌아간다.
     */
    @Column(name = "gone_streak", nullable = false)
    private int goneStreak;

    @Column(name = "index_failure_kind", length = 20)
    @Enumerated(EnumType.STRING)
    private DocumentIndexFailure indexFailureKind;

    @Column(name = "index_attempts", nullable = false)
    private int indexAttempts;

    /** 이 시각 전에는 다시 쓰지 않는다. null 이면 다음 정합에서 쓴다. */
    @Column(name = "next_attempt_at")
    private LocalDateTime nextAttemptAt;

    /** 마지막으로 생성이 실패한 시각 — {@code checkedAt} 은 본문이 그대로임을 확인할 때마다 밀리므로 실패 시각이 될 수 없다. */
    @Column(name = "index_failed_at")
    private LocalDateTime indexFailedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Builder
    public Document(Long universeId, String name, String sourceRef) {
        this.universeId = universeId;
        this.name = name;
        this.sourceType = SOURCE_DOCUMENT_QUERY;
        this.sourceRef = sourceRef;
    }

    public void updateSourceVersion(String sourceVersion) {
        this.sourceVersion = sourceVersion;
    }

    public void updateRawHash(String rawHash) {
        this.rawHash = rawHash;
    }

    public boolean isRetired() {
        return this.retiredAt != null;
    }

    public int recordGone() {
        return ++this.goneStreak;
    }

    public void clearGone() {
        this.goneStreak = 0;
    }

    public void retire(String reason) {
        if (this.retiredAt == null) {
            this.retiredAt = LocalDateTime.now();
        }
        this.retiredReason = reason;
    }

    /** 거둔 문장이 다시 main 에 올랐다 — 거둠은 사람의 결정이라 그 결정이 되돌려지면 문서도 돌아온다. */
    public void reinstate() {
        this.retiredAt = null;
        this.retiredReason = null;
        this.goneStreak = 0;
    }

    /**
     * LLM 이 쓴 항목을 받아 색인 완료로 둔다. 이름은 처음 성공한 한 번만 받는다 — 이름은 인용·Eval Case·agent 가 짚는
     * 주소라 본문이 바뀌어 다시 써도 옮기지 않는다. 이름을 바꾸는 것은 사람이 쓴 항목이다.
     */
    public void indexed(String name, String description, String contentHash) {
        if (!hasGeneratedName()) {
            this.name = fit(name, MAX_NAME);
        }
        this.description = fit(description, MAX_DESCRIPTION);
        this.indexedHash = contentHash;
        this.indexedAt = LocalDateTime.now();
        restoreIndexed();
    }

    /** 실패를 지우고 이미 쓴 항목으로 돌아간다 — 항목을 쓴 본문({@code indexedHash})이 지금 본문과 같을 때만 부른다. */
    public void restoreIndexed() {
        this.indexFailureKind = null;
        this.indexAttempts = 0;
        this.nextAttemptAt = null;
        this.indexFailedAt = null;
        this.indexState = INDEX_INDEXED;
        this.indexError = null;
    }

    public void checkedNow() {
        this.checkedAt = LocalDateTime.now();
    }

    /** 쓰지 못한 문서가 검색에서 비지 않도록 본문 앞부분을 임시 설명으로 둔다 — 이미 쓴 설명이 있으면 건드리지 않는다. */
    public void standIn(String snippet) {
        if (this.description == null || this.description.isBlank()) {
            this.description = fit(snippet, MAX_DESCRIPTION);
        }
    }

    /** LLM 이 이름을 한 번이라도 썼는가 — 색인 전 이름은 Document Key 에서 유도한 것이다. */
    public boolean hasGeneratedName() {
        return this.indexedAt != null;
    }

    /** 이번 실패까지 같은 종류로 이어 실패한 횟수 — 종류가 바뀌면 1 부터 다시 센다. */
    public int attemptsAfter(DocumentIndexFailure kind) {
        return kind == this.indexFailureKind ? this.indexAttempts + 1 : 1;
    }

    public void indexFailed(DocumentIndexFailure kind, String error, LocalDateTime nextAttemptAt) {
        this.indexAttempts = attemptsAfter(kind);
        this.indexFailureKind = kind;
        this.nextAttemptAt = nextAttemptAt;
        this.indexFailedAt = LocalDateTime.now();
        this.indexState = INDEX_FAILED;
        this.indexError = fit(error, MAX_INDEX_ERROR);
    }

    // 컬럼 폭은 바이트다 — Oracle 은 VARCHAR2(n) 을 바이트로 재서 한글 문구를 글자 수로 자르면 폭을 넘고, 넘으면 저장이 실패해
    // 한 바퀴의 색인이 중단된다. 서로게이트 쌍도 쪼개지 않는다.
    private static String fit(String value, int maxBytes) {
        return Utf8Text.truncateToBytes(value, maxBytes);
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
