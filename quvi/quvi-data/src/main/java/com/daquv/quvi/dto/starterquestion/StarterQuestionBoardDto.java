package com.daquv.quvi.dto.starterquestion;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 저작 화면이 읽는 판 — 문항과 그 gold 뒷받침, 그리고 상한.
 *
 * @param goldUnavailable gold 를 못 읽었을 때. 이때 {@code gold} 는 전부 {@code null} 이지만 그것은
 *                        "뒷받침 없음" 이 아니다 — 둘을 한 값으로 뭉치면 화면이 모르는 것을 없다고
 *                        단정한다
 * @param goldDraw        고정 문항 아래에 통과한 gold 를 뽑아 세우는 칸 수. 0 은 뽑지 않음
 * @param drawCandidates  지금 뽑힐 수 있는 gold 수(turn 0 이 SQL 기대, 마지막 실행 통과, 문항과 같은 문구 제외). {@code null} 은 못 읽음 —
 *                        0 과 뭉치면 후보가 없는 Universe 로 보인다
 */
public record StarterQuestionBoardDto(List<Row> questions, int maxPerUniverse, int maxLength,
                                      boolean goldUnavailable, int goldDraw, int maxGoldDraw,
                                      Integer drawCandidates, UtteranceDraw utteranceDraw) {

    /**
     * 발화 뽑기의 칸 수와 후보 수(SQ-C6). 후보와 근거는 검토 화면의 것이다({@link UtteranceReviewDto}).
     *
     * @param simple          단순 칸 수. {@code null} 은 못 읽음 — 0(꺼짐)과 뭉치면 켜진 뽑기가 꺼진 것으로 보인다
     * @param compound        복합 칸 수. {@code simple} 과 같다
     * @param awaiting        검토 대기 수. {@code null} 은 못 읽음 — 0 과 뭉치면 기다리는 후보가 없는 것으로 보인다. 승인·거절 수도 같다
     * @param operatorUserId  칸을 켠 사람 — 확인 실행이 그 사람으로 돈다. 꺼져 있으면 null
     * @param operatorRefusal 그 사람으로 확인 실행을 돌릴 수 없는 사유({@code UtteranceVerifier} 의 값), 돌릴 수 있으면 null
     */
    public record UtteranceDraw(Integer simple, Integer compound, int maxSlots, Integer awaiting, Integer approved, Integer rejected,
                                String operatorUserId, String operatorRefusal) {
    }

    /**
     * 마지막 수확의 기록(SQ-C6). {@code RUNNING} 이 오래 가면 도는 중이 아니라 끊긴 것이다 — 그 판정은 읽는 쪽이 한다.
     *
     * @param counts 단계별 건수, 키는 수확 기록의 상수
     */
    public record Report(LocalDateTime at, boolean dryRun, String status, String reason,
                         Map<String, Integer> counts, List<Candidate> candidates) {
    }

    /** @param fate 고른 문장의 행방 */
    public record Candidate(String kind, String sentence, String original, int askers, String fate) {
    }

    public record Row(Long starterQuestionId, String question, int sortOrder, boolean active,
                      GoldSupport gold) {
    }

    /** @param lastRunPassed {@code null} 은 실패가 아니라 판정 없음이다 */
    public record GoldSupport(Integer evalCaseId, Integer displayNo, Boolean lastRunPassed) {
    }
}
