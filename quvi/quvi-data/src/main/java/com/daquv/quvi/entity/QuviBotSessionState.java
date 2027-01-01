package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

/**
 * agent session 하나의 짧은 값 — session 마다 한 행. 대화 본문과 목록은 text_store 에 있다. 칸은 각자 따로 쓰이므로 고친 칸만
 * UPDATE 한다. session 을 지우는 쪽이 함께 지운다(FK 없음).
 */
@Entity
@Table(name = "quvi_quvibot_session_state")
@DynamicUpdate
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QuviBotSessionState {

    @Id
    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    // 이 session 이 튜닝 중인 Branch. null = main.
    @Column(name = "version_id")
    private Long versionId;

    // 이 session 의 agent 가 마지막으로 안 Branch 의 표식(BranchNote). null = 아직 아무 Branch 도 듣지 않았다.
    @Column(name = "agent_branch", length = 255)
    private String agentBranch;

    // 첫 turn 을 연 사람 — 목록에 서기 전의 대화가 누구 것인지 가른다.
    @Column(name = "started_by", length = 100)
    private String startedBy;

    // runTest 가 끝난 횟수. null = 0.
    @Column(name = "eval_run_count")
    private Integer evalRunCount;

    // 화면 기록의 조각(text_store "transcript:<n>") 수 — 0 번부터 이만큼. null = 조각으로 나누기 전의 session 이거나 기록이 없다.
    @Column(name = "transcript_segments")
    private Integer transcriptSegments;
}
