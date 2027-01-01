package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseAction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseRule;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RulePage;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StreamHttp;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save refuses a response rule with no path, no value, no action, an empty rule that only matches after the
 * first page, an over-long reason or too many lines, whether the rule is the source's or a Stream's own; a well-formed
 * list saves, and a Stream that lists rules uses its list instead of the source's.
 * Rule: DP-C3
 */
class PipelineResponseRuleSaveChecksTest extends PipelineServiceTestBase {

    private static ResponseRule rule(String path, List<String> values, RulePage page, ResponseAction action, String reason) {
        return new ResponseRule(path, values, page, action, reason);
    }

    @Test
    void aWellFormedRuleListSaves() {
        String admin = systemAdmin();
        actAs(admin);

        assertThatCode(() -> service.save(admin, null, request(List.of(
                rule("RESULT.CODE", List.of("INFO-200"), RulePage.FIRST, ResponseAction.FAIL, "no data"),
                rule("RESULT.CODE", List.of("INFO-200"), RulePage.LATER, ResponseAction.END, null),
                rule("status", List.of("013"), null, ResponseAction.EMPTY, null)), null)))
                .doesNotThrowAnyException();
    }

    @Test
    void aRuleTheRunCouldNotReadIsRefusedNamingItsLine() {
        String admin = systemAdmin();
        actAs(admin);
        List<ResponseRule> tooMany = new ArrayList<>();
        for (int i = 0; i < 21; i++) tooMany.add(rule("a", List.of("x"), null, ResponseAction.FAIL, null));
        Map<String, List<ResponseRule>> refused = Map.of(
                "읽을 응답 경로", List.of(rule(" ", List.of("x"), null, ResponseAction.FAIL, null)),
                "맞출 값", List.of(rule("a", List.of(), null, ResponseAction.FAIL, null)),
                "빈 값", List.of(rule("a", List.of("x", " "), null, ResponseAction.FAIL, null)),
                "한다", List.of(rule("a", List.of("x"), null, null, null)),
                "첫 쪽에서만", List.of(rule("a", List.of("x"), RulePage.LATER, ResponseAction.EMPTY, null)),
                "200자", List.of(rule("a", List.of("x"), null, ResponseAction.FAIL, "r".repeat(201))),
                "자리 표시", List.of(rule("a", List.of("x"), null, ResponseAction.FAIL, "${key}")),
                "20줄", tooMany);
        refused.forEach((reason, rules) -> {
            assertThatThrownBy(() -> service.save(admin, null, request(rules, null))).as("source: " + reason)
                    .isInstanceOf(BusinessException.class).hasMessageContaining(reason);
            assertThatThrownBy(() -> service.save(admin, null, request(null, rules))).as("stream: " + reason)
                    .isInstanceOf(BusinessException.class).hasMessageContaining(reason);
        });
    }

    @Test
    void aStreamsOwnListReplacesTheSourcesSoItsBadRuleIsTheOneChecked() {
        String admin = systemAdmin();
        actAs(admin);
        List<ResponseRule> bad = List.of(rule(" ", List.of("x"), null, ResponseAction.FAIL, null));
        List<ResponseRule> good = List.of(rule("a", List.of("x"), null, ResponseAction.FAIL, null));

        assertThatCode(() -> service.save(admin, null, request(bad, List.of()))).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.save(admin, null, request(good, bad))).isInstanceOf(BusinessException.class);
        assertThat(PipelineStreams.http(request(good, List.of()).definition().http(),
                request(good, List.of()).definition().streamsOrEmpty().get(0)).responseRules()).isEmpty();
    }

    private PipelineSaveRequest request(List<ResponseRule> sourceRules, List<ResponseRule> streamRules) {
        PipelineSaveRequest base = definition("wdi", "https://api.example.com", null);
        HttpSource h = base.definition().http();
        HttpSource http = new HttpSource(h.method(), h.url(), h.query(), h.headers(), h.body(), h.keyIn(), h.keyName(),
                h.keyPrefix(), h.recordsPath(), h.paging(), h.minIntervalMs(), sourceRules);
        Stream s = base.definition().streamsOrEmpty().get(0);
        Stream withRules = new Stream(s.table(), s.syncMode(), new StreamHttp(null, null, null, null, null, streamRules),
                s.statement(), s.columns(), s.keyColumns(), s.cursorColumn(), s.cursorInitial(), s.dateColumn(),
                s.schemaChangePolicy(), s.quarantineMaxCount(), s.quarantineMaxPercent(), s.rowDropLimitPercent(),
                s.children(), s.slicing());
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(), new PipelineDefinition(http, null, List.of(withRules)),
                base.sourceKey(), base.upstreamPipelineId(), base.operatorUserId(), base.notification(),
                base.freshnessMinutes());
    }
}
