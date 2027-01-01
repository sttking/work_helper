package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Support Call 하나가 대상으로 한 turn — 호출마다 한 행이고, 대상 turn 의 상세가 대상 쪽 index 로 호출을 찾는다. 대상이 없는
 * 호출은 행이 없다. turn 을 지우는 쪽이 호출·대상 어느 쪽으로든 함께 지운다(FK 없음).
 *
 * <p>{@code relation} 은 {@code SupportCallRecorder.Relation} 이름이다 — 읽는 쪽이 모르는 이름은 없는 것으로 읽는다.
 */
@Entity
@Table(name = "quvi_support_call_link")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class SupportCallLink {

    @Id
    @Column(name = "call_workflow_id", length = 255, nullable = false)
    private String callWorkflowId;

    @Column(name = "subject_workflow_id", length = 255, nullable = false)
    private String subjectWorkflowId;

    @Column(name = "relation", length = 30, nullable = false)
    private String relation;
}
