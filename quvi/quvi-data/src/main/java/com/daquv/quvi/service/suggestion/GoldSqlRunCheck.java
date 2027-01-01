package com.daquv.quvi.service.suggestion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.eval.EvalComparisonJudge;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 새 Eval Case Suggestion 의 Gold SQL 이 돌아가는지 본다. agent 가 쓴 Gold 도 받되, 등록 전에 돌아가는지는 확인한다 — 돌지 않는
 * 정답은 채점 때마다 실패를 내고, 그 실패는 Semantic Layer 가 아니라 정답이 틀린 것이라 고칠 곳을 가리키지 못한다.
 *
 * <p>agent 의 ExecuteSql 과 같은 길로 돈다 — 같은 관문·Masking 이고, 그 Branch 의 Semantic Layer 로 이름이 풀린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GoldSqlRunCheck {

    static final int PREVIEW_ROWS = 20;

    // ExecuteSql 처럼 Console 묶음 안에서 돈다 — 그래야 같은 Gold SQL 이 agent 와 Suggestions 화면에서 같은 Masking Exception
    // 으로 가려진다. 결과는 화면에만 보이고 기록되지 않으므로 persists 는 false 다.
    private static final MaskingViewer.Scope MASKING_SCOPE = new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, false);

    private final AgentSqlService agentSqlService;
    private final DbSourceService dbConnectionService;
    private final SlVersionQueryService versionQueryService;
    private final StatementSourcePlanner sourcePlanner;

    /** @param error 돌지 않았을 때의 사유. 돌았으면 null */
    public record Outcome(boolean ran, List<String> columns, List<List<Object>> rows, boolean truncated,
                          String error) {

        static Outcome failed(String error) {
            return new Outcome(false, List.of(), List.of(), false, error);
        }
    }

    /**
     * 거절(DB 가 문장을 거부함·관문의 거부)은 던지지 않고 결과로 돌려준다 — 화면이 사유를 보인다. 그 밖의 실패는 서버 사건이라
     * 5xx 로 던진다.
     *
     * @param versionId null 이면 그 Universe 의 main
     */
    public Outcome run(Long universeId, String userId, Long versionId, String sql) {
        return run(universeId, userId, versionId, sql, null);
    }

    /** @param goldSourceId 채점이 이 Gold 를 출발시킬 실행 좌표. null 이면 좌표 없는 Gold 다 */
    private Outcome run(Long universeId, String userId, Long versionId, String sql, Long goldSourceId) {
        if (versionId != null && !versionQueryService.findVersionById(versionId)
                .map(v -> Objects.equals(v.getUniverseId(), universeId)).orElse(false)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이 Universe 의 Branch 가 아닙니다.");
        }
        if (sql == null || sql.isBlank()) {
            return Outcome.failed("Gold SQL 이 없습니다.");
        }
        DbSource conn = (goldSourceId == null ? dbConnectionService.defaultDbSourceForTurn(userId, universeId)
                : dbConnectionService.dbSourceOfBinding(universeId, goldSourceId)).orElse(null);
        if (conn == null) {
            return Outcome.failed(goldSourceId == null ? "이 Universe 에 DB Source 가 없습니다."
                    : "Gold 가 가리키는 DB Source 를 찾을 수 없습니다: " + goldSourceId);
        }
        // 새 문장의 길은 semantic table 을 안 읽는 문장을 기본 좌표에서 돌린다. 등록되는 Gold 는 DB Source 가 여럿이면 좌표가
        // 유도되지 않은 채 저장되고 채점은 그런 Gold 를 매번 거절하므로, 여기서 "돈다" 로 통과시키면 매번 실패할 케이스가 남는다.
        if (goldSourceId == null && sourcePlanner.needsDesignation(sql, userId, universeId, versionId)) {
            return Outcome.failed(EvalComparisonJudge.NO_SOURCE_FOR_MODELLESS_GOLD);
        }
        try {
            SqlQueryResultDto result = MaskingViewer.within(MASKING_SCOPE, () -> agentSqlService.read(
                    AgentSqlService.Statement.of(conn, userId, versionId, sql), 0, PREVIEW_ROWS, false).rows());
            List<String> columns = result.columns().stream().map(TablePreviewDto.PreviewColumn::name).toList();
            List<List<Object>> rows = new ArrayList<>(result.rows().size());
            for (Object[] row : result.rows()) {
                rows.add(new ArrayList<>(Arrays.asList(row)));
            }
            return new Outcome(true, columns, rows, result.truncated(), null);
        } catch (RuntimeException e) {
            String refusal = refusalText(e);
            if (refusal == null) {
                // 연결·DB Proxy 전송·내부 오류의 원문(내부 주소·class 이름·driver 문구)은 고칠 단서가 아니다 — 거절로 바꿔 화면에
                // 싣지 않고, 정해진 문구와 오류 ID 로 답하며 원문과 스택은 그 ID 를 단 오류 로그에 남긴다.
                throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                        "Gold SQL 실행 확인 실패 - universeId=" + universeId, e);
            }
            // 거절 문구는 DB 가 거부한 리터럴 값을 되풀이할 수 있다 — Masking 이 걸린 컬럼 값이 로그에 남지 않도록 INFO 에는 종류만 싣는다.
            log.info("Gold SQL 실행 확인 거절 - universeId: {}, type: {}", universeId, e.getClass().getSimpleName());
            log.debug("Gold SQL 실행 확인 거절 상세 - universeId: {}", universeId, e);
            return Outcome.failed(refusal);
        }
    }

    // 원문을 그대로 보이는 것은 DB 가 문장을 거부했거나 관문이 거절한 사유뿐이다 — Gold SQL 을 고칠 단서는 그것이다.
    private static String refusalText(RuntimeException e) {
        if (e instanceof AgentSqlService.Refusal) {
            return e.getMessage();
        }
        String argument = GlobalExceptionHandler.argumentRefusalMessage(e);
        if (argument != null) {
            return argument;
        }
        return AgentExceptions.isWrittenForUser(e) ? AgentExceptions.userMessage(e, null) : null;
    }

    /**
     * 등록할 Gold 전부 — 정답·다른 정답·이어지는 turn 의 정답 — 가 돌아야 통과한다. 하나라도 돌지 않으면 그 사유로 거절한다.
     */
    public void requireRunnable(Long universeId, String userId, Long versionId, SuggestAddEvalCaseArgs args) {
        requireRunnable(universeId, userId, versionId, args.goldSql(), args.altGoldSqls(), args.followUpTurns(), true,
                null, List.of());
    }

    /**
     * 고치는 Suggestion 은 바꾸자는 Gold 만 돌려 본다 — 바꾸지 않는 칸은 이미 등록된 것이다.
     *
     * @param goldSql           null 이면 정답은 바꾸지 않는다
     * @param goldSourceId      케이스가 지목한 실행 좌표. null 이면 지목이 없다
     * @param turnGoldSourceIds {@code followUpTurns} 와 같은 자리의 turn 이 지목한 실행 좌표. 비운 자리는 케이스의 좌표를 잇는다
     */
    public void requireRunnableChange(Long universeId, String userId, Long versionId, String goldSql,
                                      List<SuggestAddEvalCaseArgs.AltGoldSqlArg> altGoldSqls,
                                      List<SuggestAddEvalCaseArgs.FollowUpTurnArg> followUpTurns,
                                      Long goldSourceId, List<Long> turnGoldSourceIds) {
        requireRunnable(universeId, userId, versionId, goldSql, altGoldSqls, followUpTurns, false, goldSourceId,
                turnGoldSourceIds);
    }

    private record Gold(String label, String sql, Long sourceId) {}

    private void requireRunnable(Long universeId, String userId, Long versionId, String goldSql,
                                 List<SuggestAddEvalCaseArgs.AltGoldSqlArg> altGoldSqls,
                                 List<SuggestAddEvalCaseArgs.FollowUpTurnArg> followUpTurns, boolean goldRequired,
                                 Long goldSourceId, List<Long> turnGoldSourceIds) {
        List<Gold> golds = new ArrayList<>();
        if (goldRequired || goldSql != null) {
            golds.add(new Gold("Gold SQL", goldSql, goldSourceId));
        }
        if (altGoldSqls != null) {
            for (int i = 0; i < altGoldSqls.size(); i++) {
                golds.add(new Gold("Alternative Gold SQL " + (i + 1), altGoldSqls.get(i).sql(), goldSourceId));
            }
        }
        if (followUpTurns != null) {
            for (int i = 0; i < followUpTurns.size(); i++) {
                String sql = followUpTurns.get(i).goldSql();
                // 되묻기로 끝나는 turn 은 Gold SQL 이 없다
                if (sql != null && !sql.isBlank()) {
                    Long own = i < turnGoldSourceIds.size() ? turnGoldSourceIds.get(i) : null;
                    golds.add(new Gold("Follow-up turn " + (i + 1) + " Gold SQL", sql, own != null ? own : goldSourceId));
                }
            }
        }
        for (Gold gold : golds) {
            Outcome outcome = run(universeId, userId, versionId, gold.sql(), gold.sourceId());
            if (!outcome.ran()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        gold.label() + " 이 실행되지 않아 등록하지 않았습니다: " + outcome.error());
            }
        }
    }
}
