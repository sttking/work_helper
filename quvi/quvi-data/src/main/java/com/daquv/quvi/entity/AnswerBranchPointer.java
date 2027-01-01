package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 사람의 답을 agent 가 그 Universe 에서 마지막으로 고쳐 온 Branch — Universe·사람마다 한 행. Universe 해체와 계정 삭제가 함께
 * 지운다.
 */
@Entity
@Table(name = "quvi_answer_branch_pointer")
@IdClass(AnswerBranchPointerId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AnswerBranchPointer {

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "version_id", nullable = false)
    private Long versionId;
}
