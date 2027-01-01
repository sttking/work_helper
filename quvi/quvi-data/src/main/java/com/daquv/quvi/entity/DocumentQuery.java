package com.daquv.quvi.entity;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import com.daquv.quvi.util.Utf8Text;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Document Query — 문서를 내는 SELECT 하나. version 마다 자기 행을 갖고, 문장 본문은 text_store 에 행 id 로 산다.
 *
 * <p>{@code ref} 는 version 이 바뀌어도 같은 문장을 가리킨다 — fork·merge 가 행에 새 id 를 주므로 Document 의 좌표는
 * id 가 아니라 ref 를 든다. 함정: 행을 복사할 때 ref 를 새로 따면 그 문장의 Document 가 전부 은퇴하고 새로 선다.
 *
 * <p>계약 — {@code keyColumns} 는 Document identity 의 모양이라, 이 문장의 Document 가 서 있는 동안 바뀌지 않는다.
 */
@Entity
@Table(name = "quvi_document_query")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DocumentQuery {

    public static final String STATUS_SUCCESS = "success";
    public static final String STATUS_FAILED = "failed";

    public static final int MAX_RUN_MESSAGE = 4000;

    private static final String KEY_SEPARATOR = ",";

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_document_query")
    @SequenceGenerator(name = "seq_quvi_document_query",
            sequenceName = "seq_quvi_document_query", allocationSize = 1)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "version_id")
    private Long versionId;

    @Column(name = "ref", nullable = false)
    private Long ref;

    @Column(name = "universe_source_id", nullable = false)
    private Long universeSourceId;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "description", length = 4000)
    private String description;

    @Column(name = "operator_user_id", length = 100)
    private String operatorUserId;

    /** 출력 계약의 키 컬럼 이름들을 쉼표로 이은 것 — {@code doc_key} 또는 {@code doc_key_1,doc_key_2}. */
    @Column(name = "key_columns", nullable = false, length = 1000)
    private String keyColumns;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "has_updated_at", nullable = false)
    private Boolean hasUpdatedAt;

    @Column(name = "last_run_status", length = 20)
    private String lastRunStatus;

    @Column(name = "last_run_message", length = MAX_RUN_MESSAGE)
    private String lastRunMessage;

    @Column(name = "last_run_at")
    private LocalDateTime lastRunAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    public List<String> keyColumnList() {
        List<String> parts = new ArrayList<>();
        if (keyColumns == null) {
            return parts;
        }
        for (String raw : keyColumns.split(KEY_SEPARATOR)) {
            if (!raw.isBlank()) {
                parts.add(raw.trim());
            }
        }
        return parts;
    }

    public static String formatKeyColumns(List<String> columns) {
        return String.join(KEY_SEPARATOR, columns);
    }

    public boolean updatedAtPresent() {
        return Boolean.TRUE.equals(hasUpdatedAt);
    }

    public void recordRun(String status, String message) {
        this.lastRunStatus = status;
        // 컬럼 폭은 바이트다 — 글자 수로 자르면 한글 실패 문구가 Oracle 등에서 폭을 넘어 실패 기록까지 함께 사라진다.
        this.lastRunMessage = Utf8Text.truncateToBytes(message, MAX_RUN_MESSAGE);
        this.lastRunAt = LocalDateTime.now();
    }
}
