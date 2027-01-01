package com.daquv.quvi.dto.eval;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 한 run 의 결과를 견줄 기준과 case 마다 짝지은 것. 짝은 raw id 가 아니라 {@code case_key} 로 짓는다 — 같은 Eval Case 라도
 * version 마다 raw id 가 다르다. SQL·결과 표·답변은 싣지 않는다(case 수에 비례하는 payload 를 상수로 묶는다).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalRunCaseComparisonDto {

    /** 결과의 통을 가르는 유일한 곳 — 콘솔·agent·화면이 결과에 실린 이 값을 그대로 쓴다. */
    public enum Bucket {
        PASS(3), GRAIN(2), RANGE(2), UNDECIDABLE(2), FAIL(1), NOT_JUDGED(0);

        private final int rank;

        Bucket(int rank) {
            this.rank = rank;
        }

        public int rank() {
            return rank;
        }

        public static Bucket of(Boolean overallPassed, Verdict resultVerdict, Boolean timePassed,
                                Boolean trajectoryPassed) {
            if (overallPassed == null) return NOT_JUDGED;
            if (overallPassed) return PASS;
            if (Boolean.FALSE.equals(timePassed) || Boolean.FALSE.equals(trajectoryPassed)) return FAIL;
            if (resultVerdict == Verdict.GRAIN_MISMATCH) return GRAIN;
            if (resultVerdict == Verdict.RANGE_WIDER) return RANGE;
            if (resultVerdict == Verdict.UNDECIDABLE) return UNDECIDABLE;
            return FAIL;
        }
    }

    public enum Change {
        WORSE, BETTER, SAME, CHANGED, ONLY_NOW, ONLY_BEFORE, NOT_JUDGED;

        /** 계약: 한쪽이 없으면 null 로 넘긴다. 둘 다 null 이면 호출자 오류다. */
        public static Change of(Bucket now, Bucket before) {
            if (before == null) return ONLY_NOW;
            if (now == null) return ONLY_BEFORE;
            if (now == Bucket.NOT_JUDGED || before == Bucket.NOT_JUDGED) return NOT_JUDGED;
            if (now.rank() < before.rank()) return WORSE;
            if (now.rank() > before.rank()) return BETTER;
            return now == before ? SAME : CHANGED;
        }
    }

    private Long runId;
    private Long runVersionId;
    private Long baseRunId;
    /** 기준이 run 하나가 아니라 그 version 의 case 별 최신 결과일 때만 채워진다. */
    private Long baseVersionId;
    private int flipWindow;
    private List<Row> rows;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Row {
        /** run 의 version 에 있는 그 Eval Case 행. 그 행이 지워졌으면 null. */
        private Integer evalCaseId;
        private Integer displayNo;
        /** {@code viewVersionId} 를 주지 않았거나 그 version 에 이 Eval Case 가 없으면 null. */
        private Integer viewEvalCaseId;
        private Integer viewDisplayNo;
        /** 기준 쪽 결과가 가리키는 Eval Case 행의 번호 — 기준 쪽 version 의 번호라 위 두 번호와 다를 수 있다. 그 행이 지워졌으면 null. */
        private Integer baseDisplayNo;
        /**
         * 이 행이 여는 Eval Case 행 — run 의 version 의 행, 없으면(Branch 가 merge·close 됐거나 지워졌다) 결과가 지금 가리키는 행.
         * 어느 Version 에도 행이 없으면 셋 다 null.
         */
        private Integer openEvalCaseId;
        private Long openVersionId;
        private Integer openDisplayNo;
        private String question;
        /** 결과에 질문이 남지 않아 {@link #question} 을 그 Eval Case 의 지금 질문으로 채웠다 — run 이 물은 문구와 다를 수 있다. */
        private boolean questionFromCase;
        private Side now;
        private Side before;
        private Change change;
        /** 오래된 것부터. 판정 없는 결과는 빠진다. */
        private List<Bucket> recentBuckets;
        private boolean flips;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Side {
        private Long resultId;
        private Long runId;
        private String workflowId;
        /** 이 결과가 쓴 Eval Profile 이름 — 없으면 실행한 사람의 Request Attribute 로 돌았다. */
        private String evalProfile;
        private Bucket bucket;
        private Boolean overallPassed;
        private Boolean resultPassed;
        private Verdict resultVerdict;
        private String verdictDetail;
        /** 대체 gold 로 통과했으면 그 1-based 번호와 이유. 주 gold 로 판정됐거나 이 값이 생기기 전에 저장된 결과는 null. */
        private Integer matchedGoldVariant;
        private String matchedGoldReason;
        private Boolean timePassed;
        private Boolean trajectoryPassed;
        private Long nl2sqlTimeMs;
        private Long sqlExecTimeMs;
        private Long totalTimeMs;
        private Integer totalToolCalls;
        private String errorMessage;
        // 사유와 턴 수는 now 쪽에만 싣는다 — before 쪽은 이 run 에 없는 행(now 가 null)일 때만 싣는다.
        private String resultFailReason;
        private String timeFailReason;
        private String trajectoryFailReason;
        /** 단일 턴이면 null. */
        private Integer turnCount;
    }
}
