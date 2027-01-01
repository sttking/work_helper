package com.daquv.quvi.entity;

import com.daquv.quvi.util.Strings;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Code Mapping 의 헤더 — 사람이 쓰는 정의라 SL version 마다 자기 행을 갖는다.
 *
 * <p>계약: (universeId, versionId, columnHint) 가 자연키. fork 는 행을 새 id 로 복사하고, merge 는 diff 로
 * mapping 하나씩 반영한다 — 통째로 덮어쓰는 경로가 없다.
 *
 * <p>함정: 수집 상태·auto 값을 이 행에 다시 두지 말 것. 그것은 수집이 관측한 것이라 version 들이
 * {@link CodeCollection} 으로 함께 쓴다 — 행에 두면 main 에서 돌린 수집이 branch 행을 못 바꾸고, merge 가
 * 옛 관측으로 새 관측을 덮는다.
 */
@Entity
@Table(name = "quvi_code_mapping")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class CodeMapping {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_code_mapping")
    @SequenceGenerator(name = "seq_quvi_code_mapping", sequenceName = "seq_quvi_code_mapping", allocationSize = 50)
    private Long id;

    @Column(name = "column_hint", nullable = false)
    private String columnHint;

    @Column(name = "description", length = 4000)
    private String description;

    @Column(name = "collection_query", length = 4000)
    private String collectionQuery;

    /** 비면 Column Hint 한 column 의 코드다. 표기는 {@code CombinedColumns} 가 정한다. */
    @Column(name = "combined_columns", length = 1000)
    private String combinedColumns;

    /**
     * 수집 문장의 담당자 — 이 문장이 누구의 권한으로 고객 DB 에 나가는가.
     *
     * <p>문장과 같은 행에 사는 이유: 그 문장을 쓴 사람이 그것이 무엇을 읽는지 아는 유일한 사람이다.
     * 무효가 되면 수집은 실패로 끝난다 — 다른 신원으로 대신하지 않는다.
     */
    @Column(name = "collection_operator_user_id", length = 100)
    private String collectionOperatorUserId;

    @Column(name = "schedule", length = 20)
    @Builder.Default
    private String schedule = "manual";

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    /** 계약: 기동 시 이동 전의 옛 행만 비어 있다 — app 이 만드는 행은 언제나 version 을 든다. */
    @Column(name = "version_id")
    private Long versionId;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    /**
     * 계약: 부분 수정 — null 인 인자는 그 필드를 그대로 둔다. 빈(공백뿐인) description 은 설명을 지운다. 지워야 하는 경로는
     * {@link #replaceDefinition} 을 쓴다.
     * 함정: 지운 설명을 빈 글자로 두지 말 것 — Oracle 만 빈 글자를 null 로 읽어, 다른 DB 에서는 설명 없는 main 과 diff 가 난다.
     */
    public void update(String columnHint, String description, String collectionQuery, String schedule) {
        if (columnHint != null) this.columnHint = columnHint;
        if (description != null) this.description = Strings.blankToNull(description);
        if (collectionQuery != null) this.collectionQuery = collectionQuery;
        if (schedule != null) this.schedule = schedule;
    }

    /** 계약: 통째로 덮는다 — null 은 그 필드를 비운다. */
    public void replaceDefinition(String description, String collectionQuery, String combinedColumns, String schedule) {
        this.description = description;
        this.collectionQuery = collectionQuery;
        this.combinedColumns = combinedColumns;
        this.schedule = schedule;
    }

    /** 계약: null 은 조합을 비운다 — 한 column 의 코드로 돌아간다. */
    public void changeCombinedColumns(String combinedColumns) {
        this.combinedColumns = combinedColumns;
    }

    public void assignOperator(String operatorUserId) {
        this.collectionOperatorUserId = operatorUserId;
    }
}
