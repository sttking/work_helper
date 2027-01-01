package com.daquv.quvi.dto.prospector;

import java.time.LocalDateTime;
import java.util.List;

/** Prospector 가 turn 하나를 읽은 기록과, 그 기록의 목록. */
public final class ProspectorReads {

    private ProspectorReads() {}

    /** {@code READING} 은 읽기가 시작할 때 범위에 든 까닭과 함께 적히고 끝에서 덮인다. 기록 없는 active 행도 목록이 그렇게 보인다. */
    public enum Result { READ, FAILED, SKIPPED, READING }

    public enum Skip { ASKER_GONE, ASKER_LEFT_UNIVERSE }

    /** 범위에 든 까닭 — 표시가 없이 "모든 turn" 으로 든 것은 {@code ALL}. */
    public enum Why { SIGNALLED, EDITED, VOC, ALL }

    /**
     * 실행 행 하나에 붙는 기록. 읽는 동안 정해지는 값만 둔다 — 질문·시각·사람은 실행 행과 원 turn 에서 읽는다.
     *
     * @param model       실제로 부른 LLM. null 이면 부르기 전에 끝났다
     * @param tokens      부르기 전에 끝났으면 null
     * @param suggestions 남긴 Suggestion 수. 부르기 전에 끝났으면 null
     * @param audit       이 읽기가 Detection 읽기도 겸했다. Detection 읽기가 없던 때 읽은 행은 null. 이름은 저장된 JSON 의 것이라
     *                    바꾸지 않는다
     * @param anomalies   이 읽기가 세운 Detection 수. 부르기 전에 끝났거나 Detection 읽기가 아니면 null
     */
    public record Record(Result result, Skip skip, String error, List<Why> why, String model, Long tokens,
                         Integer suggestions, Boolean audit, Integer anomalies) {

        /** Detection 읽기가 없던 때의 모양. */
        public Record(Result result, Skip skip, String error, List<Why> why, String model, Long tokens,
                      Integer suggestions) {
            this(result, skip, error, why, model, tokens, suggestions, null, null);
        }
    }

    public record Item(String runId, String sourceWorkflowId, LocalDateTime readAt, String asker, String question,
                       List<Why> why, String model, Long tokens, Integer suggestions, Result result, Skip skip,
                       String error) {}

    /**
     * @param capped  기간 안의 가장 최근 {@code ProspectorReadsService.SCAN_CAP} 건만 보았다
     * @param waiting 이 Universe 에서 Prospector 가 남겨 아직 판정되지 않은 Suggestion 수
     */
    public record Page(int total, long tokens, boolean capped, int waiting, int page, int size, List<Item> items) {}

    /** @param listable provider 가 모델 목록을 주지 않으면 false — 화면은 이름을 직접 받는다 */
}
