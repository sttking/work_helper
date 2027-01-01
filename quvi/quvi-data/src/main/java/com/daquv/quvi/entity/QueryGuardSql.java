package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Query Guard 가 아는 물리 SQL 하나 — <b>생명주기의 정체성</b>.
 *
 * <p><b>행은 그대로 두고 {@link #state} 만 바꾼다</b> — 이력은 {@link QueryGuardStateChange} 에 append 된다.
 * ⛔ 상태별 테이블로 쪼개지 말 것: 전이마다 행을 지우고 새로 만들면 같은 SQL 의 정체성이 끊겨
 * (a) 강등 이력을 담을 자리가 없고 (b) "이 SQL 이 전에도 문제였나"를 답할 수 없고 (c) 본문이
 * text_store 를 옮겨 다닌다.</p>
 *
 * <p>물리 SQL 본문은 컬럼이 아니라 {@code quvi_text_store}({@code YAJA_SQL}, field="sql_text")에
 * 분할 저장한다(CLAUDE.md). 상태와 무관하게 <b>한 번만</b> 저장된다.</p>
 *
 * <p>{@link #sqlHash} 는 리터럴·대소문자를 보존하는 정확-일치 해시다 — pool 의 보관·비교 단위는
 * 실제로 DB 에 실행되는 물리 SQL 이기 때문이다.
 * 표기만 다른 동일 SQL 의 과분할은 막되, 리터럴이 다르면 다른 SQL 로 본다(스캔량이 자릿수로
 * 갈리므로).</p>
 */
@Entity
@Table(name = "quvi_yaja_sql")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueryGuardSql {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_yaja_sql")
    @SequenceGenerator(name = "seq_quvi_yaja_sql", sequenceName = "seq_quvi_yaja_sql", allocationSize = 1)
    private Long id;

    @Column(name = "db_connection_id", nullable = false)
    private Long dbConnectionId;

    @Column(name = "sql_hash", length = 64, nullable = false)
    private String sqlHash;

    /** 현재 소속. 전이는 이 값의 UPDATE + {@link QueryGuardStateChange} append 로 이뤄진다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "state", length = 16, nullable = false)
    private QueryGuardSqlState state;

    @Enumerated(EnumType.STRING)
    @Column(name = "added_via", length = 16)
    private QueryGuardAddedVia addedVia;

    /** 마지막 전이 시각. "언제부터 이 상태인가" — 목록 정렬·시효 표시에 쓰인다. */
    @Column(name = "state_changed_at", nullable = false)
    private LocalDateTime stateChangedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /**
     * 야간 재검증·승격이 실측 없이 끝난 마지막 시도 시각(실행 오류·본문 없음·관문 제외 등) — 재검증만 쓰던 때의 컬럼
     * 이름을 그대로 둔다. 실측이 붙은 시도는 관측이 남으므로 여기에 적지 않고, 상태가 바뀌면 지운다. 재검증 순서에서는
     * 마지막 야간 실측보다, 승격 순서에서는 상태 진입보다 늦으면 이것을 순서 키로 쓴다.
     */
    @Column(name = "revalidation_attempted_at")
    private LocalDateTime revalidationAttemptedAt;
}
