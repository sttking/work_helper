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
 * Suggestion 목록이 있는 turn — Universe·turn 마다 한 행. 목록 본문은 한없이 자라 text_store(SUGGESTION)에 있고, Universe 의 큐는
 * 이 표로 찾는다. Universe 해체가 함께 지운다.
 */
@Entity
@Table(name = "quvi_suggestion_turn")
@IdClass(SuggestionTurnId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SuggestionTurn {

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Id
    @Column(name = "workflow_id", nullable = false)
    private String workflowId;
}
