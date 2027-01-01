package com.daquv.quvi.dto.nl2sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * nl2sql 응답 — REST 본문·WS 최종 frame·MCP {@code structuredContent} 가 같은 JSON 이다.
 *
 * <p>SQL 은 {@code sqls} 에만 있다 — 그중 하나를 대표로 골라 따로 싣는 자리는 없다.
 * 도구 집계({@code toolCallCounts}·{@code totalToolCalls}·{@code toolCallSteps})는 <b>이번 호출분</b>이고
 * {@code sqls} 는 turn 전체다.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class Nl2sqlResponse {

    /**
     * 사람에게 나가는 자리에서 갈아끼울 값 — 민감 컬럼에 닿은 turn 에만 선다. 본체는 원본으로 남는다:
     * in-process 호출자(eval·Gold 채점)는 agent 와 같은 값을 읽어야 채점이 성립한다.
     *
     * @param carriers    항목 번호 → 가린 행 캐리어
     * @param errorMessages 항목 번호 → 가린 error 문구
     */
    public record Display(String text, List<UserQuestion> questions,
                          Map<Integer, SqlResult> carriers, Map<Integer, String> errorMessages) {
    }

    /** 운영자(Universe Admin·System Admin)에게 나갈 모습. */
    @JsonIgnore
    private Display display;

    /** 일반 사용자에게 나갈 모습 — 일반 사용자에게만 가리는 컬럼까지 가려져 있다. */
    @JsonIgnore
    private Display userDisplay;

    // turn 이 Hide from everyone 컬럼에 닿았는가 — 종단 알림은 Masking 기록을 비운 뒤라 받는 쪽이 registry 에 물을 수 없다.
    // display 가 섰는지로 대신하면 Hide on screens·Hide from users 만 닿은 turn 까지 at-rest 암호화한다.
    @JsonIgnore
    private boolean sealAtRest;

    private String workflowId;
    private String sessionId;
    private Nl2sqlStatus status;
    private String question;
    private String text;
    // text 가 원문 대신 쓴 일반 실패 문구일 때만 선다 — chat 화면은 이 값으로 자기 언어의 문구를 다시 쓴다.
    private String errorId;
    // text 가 정해진 실패 문구(DB 연결 실패 등)일 때 그 code — chat 화면은 이 값으로 자기 언어의 문구를 다시 쓴다.
    private String errorCode;
    // 실패 응답이 된 예외의 분류(실행기가 잡았거나 node 가 답으로 접은 것) — turn 의 실패 사유 기록만 읽는다. 응답에는 싣지 않는다.
    @JsonIgnore
    private String failureCategory;
    // SQL agent 루프가 시간 한도로 끝난 turn — Eval 의 Time 축만 읽는다. 응답에는 싣지 않는다.
    @JsonIgnore
    private boolean loopTimeReached;
    // AskUserQuestion 의 구조(선택지) — text 가 이것을 푼 글이다. 대기 응답과, orchestrator 가 물어 끝난 turn 에만 선다.
    private List<UserQuestion> questions;
    @Builder.Default
    private List<Nl2sqlSqlItem> sqls = new ArrayList<>();
    private Notices notices;
    private Long sqlExecTimeMs;
    private Map<String, Integer> toolCallCounts;
    private Integer totalToolCalls;
    private Integer totalTokens;
    // turn 의 시작~끝(Trace 와 같은 값) — 끝난 turn 에만 선다. 되물음으로 멈춘 응답에는 없고, 재개한 turn 은 사람이 답하던 동안이 들어 있다.
    private Long elapsedMs;

    /**
     * cancel-and-replace 로 끝난 turn — 상태는 사람이 멈춘 것과 같은 {@code TASK_STATE_CANCELED} 이지만, 부르는 쪽은 이것을 보고
     * 그 turn 의 답을 대화에 남기지 않는다(CV-A8). 어느 연결·입구로 새 말이 왔든 같다.
     */
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    private boolean replaced;

    // 수집은 opt-in(Nl2sqlInternalOptions.collectToolCallSteps) — 인자를 실은 열을 모든 응답에 얹으면 payload 가 커진다.
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<ToolCallStep> toolCallSteps;

    // orchestrator 가 이번 turn 에 만든 보고서 초안 — chat 화면이 보고서 자리에 연다. 화면이 받는 turn 에만 선다
    // (Nl2sqlInternalOptions.chatScreen) — MCP outputSchema 에 싣지 않는 이유다. 모양은 보고서 생성 응답의 report part.
    private Map<String, Object> report;

    // orchestrator 가 MakeDataResponse 로 받은 값을 채운 문장 — chat 화면이 답 위에 card 로 연다. 숫자를 모델이 옮겨 적지 않은
    // 문장이라 `text` 와 따로 싣는다. 모양은 데이터 표면 MakeDataResponse 의 structuredContent.
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<Map<String, Object>> dataResponses;

    // orchestrator 가 RegisterVoc 로 올린 VOC 초안 — chat 화면이 답 끝에 카드로 세운다. 저장하지 않는다.
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<Map<String, Object>> vocDrafts;

    // orchestrator 의 쓰기를 묻는 확인 카드 — chat 화면이 답 끝에 세우고, 누른 사람으로 돈다. 저장하지 않는다.
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<Map<String, Object>> writeCards;

    // orchestrator 가 이번 turn 에 작업 공간에 만든 파일 — 답 아래 내려받기 칩. 화면이 받는 turn 에만 선다.
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<MadeFile> files;

    // orchestrator 가 ExecuteSql 로 직접 돌린 문장 수 — 있을 때만 선다. 그 문장은 sqls 에 항목이 서지 않아 chat 화면이 다시 연 대화에
    // 그것이 남지 않는다고 알리는 데만 쓴다.
    private Integer directSqlCount;

    // 도는 사이 사람이 보탠 말의 결말 — 있을 때만 선다(보탠 말이 없는 turn 의 응답은 그대로다).
    private Steer steer;

    /**
     * @param taken   이 turn 에 합류한 말, 보낸 순서대로
     * @param untaken 합류하지 못하고 turn 이 끝난 말 — 서버는 다시 돌리지 않는다. 다시 보내는 것은 호출자의 몫이다
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Steer(List<String> taken, List<String> untaken) {}

    /** @param url 그 작업 공간의 주인이 로그인해 여는 서명 링크 — {@code DownloadLinkSigner#TTL} 뒤 닫힌다 */
    public record MadeFile(String name, long sizeBytes, String url,
                           @JsonIgnore String userId, @JsonIgnore String sessionId) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Notices(
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> access,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> attachments) {

        /** 둘 다 비면 null — 자리 자체를 내보내지 않는다. */
        public static Notices of(List<String> access, List<String> attachments) {
            if (isEmpty(access) && isEmpty(attachments)) {
                return null;
            }
            return new Notices(copyOrNull(access), copyOrNull(attachments));
        }

        private static boolean isEmpty(List<String> list) {
            return list == null || list.isEmpty();
        }

        private static List<String> copyOrNull(List<String> list) {
            return isEmpty(list) ? null : List.copyOf(list);
        }
    }

    /**
     * wire 로 내보낼 모습. <b>계약</b>: 프로세스 밖으로 나가는 자리는 본체가 아니라 이것을 직렬화한다.
     * 가릴 것이 없어도 사본을 돌려준다 — 뒤의 임계 처리가 사본의 항목을 고치므로 본체(in-process 소비자가
     * 쥔 것)가 바뀌면 안 된다.
     *
     * @param operator 받는 사람이 운영자인가. 모르면 false — 더 가려진 쪽이 나간다.
     */
    public Nl2sqlResponse forDisplay(boolean operator) {
        Display chosen = operator ? display : (userDisplay != null ? userDisplay : display);
        List<Nl2sqlSqlItem> items = new ArrayList<>();
        if (sqls != null) {
            for (Nl2sqlSqlItem item : sqls) {
                Nl2sqlSqlItem copy = item.copy();
                withoutAccessRuleBody(copy);
                if (chosen != null) {
                    if (chosen.carriers() != null && chosen.carriers().containsKey(item.getIndex())) {
                        copy.setCarrier(chosen.carriers().get(item.getIndex()));
                    }
                    if (copy.getError() != null && chosen.errorMessages() != null
                            && chosen.errorMessages().containsKey(item.getIndex())) {
                        copy.setError(new Nl2sqlSqlItem.Error(copy.getError().code(),
                                chosen.errorMessages().get(item.getIndex())));
                    }
                }
                items.add(copy);
            }
        }
        Nl2sqlResponseBuilder builder = toBuilder()
                .sqls(items)
                .display(null)
                .userDisplay(null);
        if (chosen != null) {
            builder.text(chosen.text()).questions(chosen.questions());
        }
        return builder.build();
    }

    /**
     * 셰이핑본과 규칙 주입 내역은 규칙 expression·이번 요청자의 권한값·권한 table 이름을 품는다 — 받는 사람이
     * 운영자여도 싣지 않는다. 적용 사실은 {@code accessRules}·{@code notices.access} 가 알린다. 실행 없는 모드의
     * 본문은 남긴다 — 호출자가 그 셰이핑본을 돌리는 주체라, 비우거나 셰이핑 전 본문으로 바꾸면 규칙 없이 실행된다.
     */
    private static void withoutAccessRuleBody(Nl2sqlSqlItem copy) {
        if (!copy.isHandOff()) {
            copy.setExecutableSql(null);
        }
        if (copy.getRewrites() != null) {
            List<ExecutionRewrite> kept = new ArrayList<>(copy.getRewrites());
            kept.removeIf(r -> r == null || r.kind() == ExecutionRewrite.Kind.ACCESS_RULE);
            copy.setRewrites(kept.isEmpty() ? null : kept);
        }
    }

    @JsonIgnore
    public boolean isFailed() {
        return status == Nl2sqlStatus.FAILED;
    }

    @JsonIgnore
    public boolean isWaiting() {
        return status == Nl2sqlStatus.INPUT_REQUIRED;
    }

    /** 채점의 pred — 마지막 성공 데이터 SQL 항목. 없으면 null. */
    @JsonIgnore
    public Nl2sqlSqlItem lastSuccessfulDataItem() {
        if (sqls == null) {
            return null;
        }
        for (int i = sqls.size() - 1; i >= 0; i--) {
            if (sqls.get(i).isSuccessfulDataSql()) {
                return sqls.get(i);
            }
        }
        return null;
    }

    /** 한 항목만 보여야 하는 자리의 규칙 — 행이 나온 마지막 성공 항목, 없으면 마지막 성공 항목. */
    @JsonIgnore
    public Nl2sqlSqlItem lastSuccessfulItem() {
        return lastSuccessfulItem(sqls);
    }

    public static Nl2sqlSqlItem lastSuccessfulItem(List<Nl2sqlSqlItem> items) {
        if (items == null) {
            return null;
        }
        Nl2sqlSqlItem lastSuccess = null;
        for (int i = items.size() - 1; i >= 0; i--) {
            Nl2sqlSqlItem item = items.get(i);
            if (!item.isSuccess()) {
                continue;
            }
            if (item.hasRows()) {
                return item;
            }
            if (lastSuccess == null) {
                lastSuccess = item;
            }
        }
        return lastSuccess;
    }
}
