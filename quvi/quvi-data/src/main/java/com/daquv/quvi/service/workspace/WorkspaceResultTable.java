package com.daquv.quvi.service.workspace;

import java.util.List;

/**
 * AskData 답의 표 하나 — 데이터 표면이 가린 값 그대로. 파일 도구가 이 행을 모델을 거치지 않고 파일에 쓴다.
 *
 * @param rows 값은 {@code null}·{@link Number}·{@link Boolean}·{@link String} 뿐이다
 * @param truncated 상한에 걸려 앞의 행만 읽었다
 * @param sourceCut 상한 안인데 소스가 앞 행만 주고 뒤에 더 있다고 밝혔다 — 받은 행은 표 전체가 아니다
 */
public record WorkspaceResultTable(List<Column> columns, List<List<Object>> rows, boolean truncated,
                                   boolean sourceCut) {

    public record Column(String name, String label) {
        /** 머리는 라벨이 있으면 라벨 — 사람이 열어 읽는 파일이다. */
        public String heading() {
            return label == null || label.isBlank() ? name : label;
        }
    }

    public interface Source {
        /** @throws Unreadable 좌표가 틀렸거나 데이터 표면에 닿지 못했다 — 메시지는 agent 에게 그대로 간다 */
        WorkspaceResultTable read(String workflowId, int index);
    }

    public static class Unreadable extends RuntimeException {
        private final String code;

        public Unreadable(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
