package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ReadEvalRunsArgs;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.eval.EvalRunService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ReadEval view runs — 지난 run 을 새것부터 보여 주는 read-only 도구. run 좌표를 얻는 창구다.
 *
 * <p><b>싣는 것은 좌표·건수·조건뿐이다.</b> 어느 케이스가 어떤 판정인지는 view status(runId) 의 몫이다 — 목록의 크기가
 * 케이스 수에 비례하면 안 되고, 번호를 여기 실으면 상한·생략 규칙이 다시 생긴다.
 *
 * <p>version 스코프를 따르지 않는다 — 다른 Branch 에서 실행된 run 도 목록에 나온다.
 */
@Slf4j
public class ReadEvalRunsHandler extends AbstractToolHandler<ToolState, ReadEvalRunsArgs> {

    private static final int DEFAULT_LIMIT = 10;
    private static final int MAX_LIMIT = 50;
    /** offset+limit 상한 — run 이력 조회 controller 의 page size 캡과 같은 값. */
    private static final int MAX_FETCH = 200;

    private final EvalRunService evalRunService;
    private final SettingService quviSettingService;
    // Eval 도구가 서는 배포(MCP 서버를 연 배포)에만 있다 — 줄마다 train·held-out 의 건수가 더 선다.
    private EvalReadings evalReadings;

    public ReadEvalRunsHandler(EvalRunService evalRunService, SettingService quviSettingService) {
        super(ReadEvalRunsArgs.class);
        this.evalRunService = evalRunService;
        this.quviSettingService = quviSettingService;
    }

    public ReadEvalRunsHandler withEvalSplits(EvalReadings evalReadings) {
        this.evalReadings = evalReadings;
        return this;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_EVAL.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadEvalRunsArgs args) {
        Long universeId = UniverseScope.universeIdOf(state, quviSettingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }

        int offset = args.offset() != null && args.offset() > 0 ? args.offset() : 0;
        int limit = args.limit() != null && args.limit() > 0 ? Math.min(args.limit(), MAX_LIMIT) : DEFAULT_LIMIT;
        int fetch = Math.min(offset + limit, MAX_FETCH);
        if (offset >= fetch) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "offset 은 " + MAX_FETCH + " 미만이어야 합니다.");
        }

        List<EvalRunSummaryDto> fetched =
                evalRunService.listRunSummaries(universeId, PageRequest.of(0, fetch));
        List<EvalRunSummaryDto> shown = fetched.subList(Math.min(offset, fetched.size()), fetched.size());
        Map<Long, EvalRunConditionDto> conditions = evalRunService.readRunConditions(
                shown.stream().map(EvalRunSummaryDto::getId).toList());

        List<Map<String, Object>> runs = new ArrayList<>();
        for (EvalRunSummaryDto dto : shown) {
            Map<String, Object> row = buildRow(dto, conditions.get(dto.getId()));
            if (evalReadings != null) {
                row.put("splits", splitsOf(dto.getId()));
            }
            runs.add(row);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runs", runs);
        // 요청한 만큼 다 찼으면 더 있을 수 있다 — 정확한 총 건수는 세지 않는다(보관 정책이 상한).
        boolean more = fetched.size() >= fetch && offset + runs.size() < MAX_FETCH;
        data.put("nextOffset", more ? offset + runs.size() : null);
        return ToolResponse.success(data);
    }

    private Map<String, Object> splitsOf(Long runId) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<EvalSplit, EvalReadings.Tally> tally = evalReadings.tallyOf(runId);
        for (EvalSplit split : EvalSplit.values()) {
            EvalReadings.Tally t = tally.get(split);
            Map<String, Object> side = new LinkedHashMap<>();
            side.put("total", t == null ? 0 : t.total());
            side.put(EvalResultShape.PASSED, t == null ? 0 : t.passed());
            side.put("successRate", t == null ? 0.0 : t.rate());
            out.put(split.wire(), side);
        }
        return out;
    }

    private static Map<String, Object> buildRow(EvalRunSummaryDto dto, EvalRunConditionDto condition) {
        int total = dto.getTotalCount() != null ? dto.getTotalCount() : 0;
        int passed = dto.getPassCount() != null ? dto.getPassCount() : 0;
        // failCount 는 이미 Grain·Range·Undecidable를 뺀 값이다 — 여기서 다시 빼지 않는다.
        int failed = dto.getFailCount() != null ? dto.getFailCount() : 0;
        int grain = dto.getGrainMismatchCount() != null ? dto.getGrainMismatchCount() : 0;
        int range = dto.getRangeWiderCount() != null ? dto.getRangeWiderCount() : 0;
        int undecidable = dto.getUndecidableCount() != null ? dto.getUndecidableCount() : 0;

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put(EvalResultShape.PASSED, passed);
        counts.put(EvalResultShape.FAILED, failed);
        counts.put(EvalResultShape.GRAIN, grain);
        counts.put(EvalResultShape.RANGE, range);
        counts.put(EvalResultShape.UNDECIDABLE, undecidable);
        counts.put(EvalResultShape.NOT_JUDGED, Math.max(0, total - (passed + failed + grain + range + undecidable)));

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("runId", dto.getId());
        row.put("startedAt", dto.getStartedAt());
        row.put("label", dto.getLabel());
        row.put("branch", dto.getBranchName());
        row.put("versionNumber", dto.getVersionNumber());
        row.put("status", dto.getStatus());
        row.put("total", total);
        row.put("counts", counts);
        row.put("successRate", EvalResultShape.successRate(passed, total));
        row.put("conditions", EvalResultShape.conditionsOf(condition));
        return row;
    }
}
