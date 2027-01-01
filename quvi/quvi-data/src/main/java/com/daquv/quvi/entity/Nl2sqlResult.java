package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * NL2SQL 결과의 소유 기록 — 누가 언제 만든 결과이고 봉인됐는가. 항목별 본문(SQL·답변)은 quvi_text_store 에
 * entity_type='NL2SQL_RESULT', entity_id=workflowId 로, 결과 행은 quvi_nl2sql_result_row 에 있다
 * ({@code Nl2sqlResultStorageService}).
 */
@Entity
@Table(name = "quvi_nl2sql_result")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Nl2sqlResult {

    @Id
    @Column(name = "workflow_id", length = 255, nullable = false)
    private String workflowId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    // 봉인 표시 셋 — 섰을 때만 TRUE 이고 아니면 NULL 이며, 한 번 서면 내리지 않는다. sealed = 이 turn 의 저장물을 at-rest 암호화했다.
    // 나머지 둘 = 그 열람자(일반 사용자·운영자 화면)에게 가릴 값에 닿았다. 쓰기는 Nl2sqlResultRepository 의 mark* UPDATE, 읽기는 그
    // exists* 질의뿐이다 — 한 turn 의 항목을 여럿이 함께 적으므로 행 전체를 쓰면 다른 쪽이 세운 표시를 옛값으로 덮고, 이미 읽은 entity
    // 는 그 뒤의 UPDATE 를 모른다. 어느 쪽이든 원본이 나간다.
    @Column(name = "sealed")
    @Getter(AccessLevel.NONE)
    private Boolean sealed;

    @Column(name = "sealed_for_users")
    @Getter(AccessLevel.NONE)
    private Boolean sealedForUsers;

    @Column(name = "sealed_for_operators")
    @Getter(AccessLevel.NONE)
    private Boolean sealedForOperators;

    @Builder
    public Nl2sqlResult(String workflowId, String userId, LocalDateTime createdAt) {
        this.workflowId = workflowId;
        this.userId = userId;
        this.createdAt = createdAt != null ? createdAt : LocalDateTime.now();
    }
}
