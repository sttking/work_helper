package com.daquv.quvi.entity;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "quvi_eval_case")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class EvalCase {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_test_sql")
    @SequenceGenerator(name = "seq_quvi_test_sql", sequenceName = "seq_quvi_test_sql", allocationSize = 1)
    private Integer id;

    /**
     * 계약: null 금지. anchor 라 비면 조회가 실패가 아니라 <b>빈 결과</b>가 된다
     * ({@code WHERE universe_id = NULL}).
     */
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    /**
     * 이 행이 속한 Semantic Layer version. 계약: 쓰기 경로에서 null 금지 — null 은 version 축 이전의 행이고
     * 기동 이관이 모든 version 으로 펼친 뒤 지운다.
     */
    @Column(name = "version_id")
    private Long versionId;

    /**
     * version 을 가로지르는 Eval Case 의 신원. 행 id 는 version 마다 다르고(사본은 새 id) 질문은 고칠 수
     * 있으며 display_no 는 삭제마다 당겨지므로, fork·diff·merge·결과 이관은 이 값으로만 짝을 찾는다.
     */
    @Column(name = "case_key", length = 36)
    private String caseKey;

    /**
     * (Universe, version)-local 표시 번호. 사람·agent·화면 공용 reference (raw PK id 는 내부 join key).
     * append-only 부여(version 별 max+1), compact 외 불변. diff 대상이 아니라 merge 뒤 Branch 와 main 의 번호가
     * 다를 수 있다.
     */
    @Column(name = "display_no", nullable = false)
    private Integer displayNo;

    @Column(name = "ignore_row_order")
    private Boolean ignoreRowOrder;

    @Column(name = "ignore_column_order")
    private Boolean ignoreColumnOrder;

    @Column(name = "allow_extra_column")
    private Boolean allowExtraColumn;

    @Column(name = "allow_wider_range")
    private Boolean allowWiderRange;

    @Column(name = "code_label_equivalent")
    private Boolean codeLabelEquivalent;

    @Column(name = "tolerance")
    private Double tolerance;

    // input_question 은 더 이상 컬럼이 아니다 — 길이 무제한 질문은 quvi_text_store
    // (entity_type=EVAL_CASE, field_name="inputQuestion") 에 분할 저장한다. goldSql 과 동일 경로 —
    // 쓰기/읽기는 EvalCrudService 등에서 TextStoreService 로.

    @Column(name = "condition_cols", length = 4000)
    private String conditionCols;

    @Column(name = "max_nl2sql_time_ms")
    private Long maxNl2sqlTimeMs;

    @Column(name = "max_sql_exec_time_ms")
    private Long maxSqlExecTimeMs;

    @Column(name = "max_total_tool_calls")
    private Integer maxTotalToolCalls;

    /** 이 Eval Case 를 통과해야 하는 가장 낮은 Effort Preset — 그 단계와 그 위 단계의 run 이 판정한다. null = 단계 판정에 들지 않는다. */
    @Column(name = "pass_level", length = 16)
    private String passLevel;

    /** 이 Eval Case 를 돌릴 Eval Profile 이름. null = 실행한 사람의 Request Attribute 로 돈다. */
    @Column(name = "eval_profile", length = 30)
    private String evalProfile;

    /** 사람이 정한 Eval 의 쪽. null = case_key 로 정한다({@link EvalSplit#of}) — 자동 값을 쓰지 않는다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "eval_split", length = 16)
    private EvalSplit evalSplit;

    /**
     * Starter Question 의 Gold 뽑기에서 뺐으면 {@code FALSE}, 뽑히면 null — {@code TRUE} 를 쓰지 않는다. 뽑히는 값이 둘이면
     * 같은 케이스가 version 사이 diff 에 고침으로 선다.
     */
    @Column(name = "starter_draw")
    private Boolean starterDraw;

    /**
     * turn 0 이 기대하는 종류({@code OutcomeType} 이름). null = 미선언이라 SQL 을 기대한다 — {@code PRODUCES_SQL} 을 쓰지 않는다:
     * 값이 있는 케이스는 turn 축 경로로 채점되므로, 기본값을 채우면 모든 케이스가 그 경로로 넘어간다.
     */
    @Column(name = "turn0_outcome_type", length = 30)
    private String turn0OutcomeType;

    /** turn 0 Gold 의 실행 좌표(binding id). null = 실행 시점에 유도한다. */
    @Column(name = "turn0_gold_source_id")
    private Long turn0GoldSourceId;

    /**
     * 이 케이스가 어디서 왔나. 계약: <b>등록 경로가 정하고 요청 본문에서 오지 않는다.</b>
     * null 은 이 축이 생기기 전 행이라 출처를 모르는 것이지 저작물이 아니다.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "promotion_basis", length = 30)
    private PromotionBasis promotionBasis;

    @OneToMany(mappedBy = "test", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @Builder.Default
    private List<EvalCaseToolLimit> toolLimits = new ArrayList<>();

    /**
     * 계약: null 인 항목은 <b>null 로 저장된다</b> — 기본값으로 바꾸지 않는다. null 은 미지정이 아니라
     * "전역 설정을 따름"이라는 값이고, 여기서 concrete 값을 박으면 그 케이스는 전역 변경에 영영
     * 반응하지 않는다.
     */
    public void update(Boolean ignoreRowOrder, Boolean ignoreColumnOrder,
                       Boolean allowExtraColumn, Boolean allowWiderRange, Boolean codeLabelEquivalent,
                       Double tolerance) {
        this.ignoreRowOrder = ignoreRowOrder;
        this.ignoreColumnOrder = ignoreColumnOrder;
        this.allowExtraColumn = allowExtraColumn;
        this.allowWiderRange = allowWiderRange;
        this.codeLabelEquivalent = codeLabelEquivalent;
        this.tolerance = tolerance;
    }
}
