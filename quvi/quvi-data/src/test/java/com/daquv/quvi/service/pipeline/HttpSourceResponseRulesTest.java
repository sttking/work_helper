package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.ArchiveKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.FormatKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Paging;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.PagingKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordFormat;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseAction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ResponseRule;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RulePage;
import com.daquv.quvi.service.pipeline.HttpSourceRetryTest.ScriptedEgress;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 2xx 응답 본문의 결과 코드는 정의의 응답 규칙이 위에서 아래로 처음 맞는 줄로 가른다: 재시도는 일시 오류처럼 세 번째
 * 시도까지, 실패는 읽은 코드와 이유를 실패 사유에 남기고, 빈 조각은 첫 쪽에서만 레코드 없이 받기를 끝내며 쪽 넘김의 끝은 어느 쪽에서든
 * 멈춘다. 규칙이 없거나 맞는 줄이 없으면 200 은 쪽이다. 규칙이 읽는 본문은 JSON 이거나 XML 이다 —
 * 정의가 CSV·XML·압축을 말한 원천이 오류만 JSON·XML 로 답해도 같다.
 * Rule: DP-I8
 */
class HttpSourceResponseRulesTest {

    private static final RunVariables VARS = new RunVariables(LocalDate.of(2026, 12, 12), null);

    private static HttpSourceFetcher fetcher(ScriptedEgress egress) {
        return new HttpSourceFetcher(egress, new ObjectMapper(), ms -> { }, 10, 1000, 1);
    }

    private static ResponseRule rule(String path, ResponseAction action, RulePage page, String reason, String... values) {
        return new ResponseRule(path, List.of(values), page, action, reason);
    }

    private static HttpSource source(Paging paging, ResponseRule... rules) {
        return new HttpSource("GET", "https://api.example.com/items", null, null, null, KeyPlacement.QUERY, "serviceKey",
                null, "items", paging, null, List.of(rules));
    }

    private static HttpSource source(FormatKind kind, ArchiveKind archive, ResponseRule... rules) {
        return new HttpSource("GET", "https://api.example.com/items", null, null, null, KeyPlacement.QUERY, "serviceKey",
                null, null, null, null, null, null, null, List.of(rules),
                new RecordFormat(kind, null, null, null, null, archive, null));
    }

    private static Paging pages(int size) {
        return new Paging(PagingKind.PAGE, "page", 1, "size", size, null, null);
    }

    private static String items(int n) {
        StringBuilder sb = new StringBuilder("{\"items\":[");
        for (int i = 0; i < n; i++) sb.append(i == 0 ? "" : ",").append("{\"a\":").append(i).append('}');
        return sb.append("]}").toString();
    }

    private static String code(String c) {
        return "{\"RESULT\":{\"CODE\":\"" + c + "\",\"MESSAGE\":\"x\"}}";
    }

    /** 받은 쪽과 빈 조각으로 알린 코드를 모은다. */
    private static final class Seen implements HttpSourceFetcher.PageSink {
        final List<String> pages = new ArrayList<>();
        final List<String> empty = new ArrayList<>();

        @Override
        public void page(int page, String body) {
            pages.add(body);
        }

        @Override
        public void emptySlice(String code) {
            empty.add(code);
        }
    }

    @Test
    void aRetryRuleRetriesA200LikeATransientErrorAndFailsOnTheThirdAttempt() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, code("04")});
        egress.script.add(new Object[]{200, items(1)});
        Seen seen = new Seen();
        HttpSource src = source(null, rule("RESULT.CODE", ResponseAction.RETRY, null, null, "04"));

        assertThat(fetcher(egress).fetch(src, "k", VARS, seen)).isEqualTo(1);
        assertThat(seen.pages).containsExactly(items(1));
        assertThat(egress.urls).hasSize(2);

        ScriptedEgress always = new ScriptedEgress();
        for (int i = 0; i < 3; i++) always.script.add(new Object[]{200, code("04")});
        assertThatThrownBy(() -> fetcher(always).fetch(src, "k", VARS, new Seen()))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("'RESULT.CODE' = 04");
        assertThat(always.urls).hasSize(3);
    }

    @Test
    void aFailRuleFailsAtOnceNamingTheCodeAndTheReason() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, code("22")});
        HttpSource src = source(null, rule("RESULT.CODE", ResponseAction.FAIL, null, "한도 초과", "22", "23"));

        assertThatThrownBy(() -> fetcher(egress).fetch(src, "k", VARS, new Seen()))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("'RESULT.CODE' = 22").hasMessageContaining("한도 초과");
        assertThat(egress.urls).hasSize(1);
    }

    @Test
    void anEmptyRuleEndsTheCallWithNoPageAndReportsTheCode() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "{\"status\":\"013\",\"message\":\"none\"}"});
        Seen seen = new Seen();
        HttpSource src = source(pages(2), rule("status", ResponseAction.EMPTY, null, null, "013"));

        assertThat(fetcher(egress).fetch(src, "k", VARS, seen)).isZero();
        assertThat(seen.pages).isEmpty();
        assertThat(seen.empty).containsExactly("013");
    }

    @Test
    void anEmptyRuleAfterAPageWasTakenFailsRatherThanStopShort() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, items(2)});
        egress.script.add(new Object[]{200, code("INFO-200")});
        HttpSource src = source(pages(2), rule("RESULT.CODE", ResponseAction.EMPTY, null, null, "INFO-200"));

        assertThatThrownBy(() -> fetcher(egress).fetch(src, "k", VARS, new Seen()))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("INFO-200").hasMessageContaining("END");
    }

    @Test
    void pagePositionRulesFailOnTheFirstPageAndEndPagingAfterIt() {
        HttpSource src = source(pages(2),
                rule("RESULT.CODE", ResponseAction.FAIL, RulePage.FIRST, "no data at all", "INFO-200"),
                rule("RESULT.CODE", ResponseAction.END, RulePage.LATER, null, "INFO-200"));

        ScriptedEgress later = new ScriptedEgress();
        later.script.add(new Object[]{200, items(2)});
        later.script.add(new Object[]{200, code("INFO-200")});
        Seen seen = new Seen();
        assertThat(fetcher(later).fetch(src, "k", VARS, seen)).isEqualTo(1);
        assertThat(seen.pages).containsExactly(items(2));
        assertThat(seen.empty).isEmpty();

        ScriptedEgress first = new ScriptedEgress();
        first.script.add(new Object[]{200, code("INFO-200")});
        assertThatThrownBy(() -> fetcher(first).fetch(src, "k", VARS, new Seen()))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("no data at all");
    }

    @Test
    void anEndRuleOnTheFirstPageIsAnEmptySlice() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, code("INFO-200")});
        Seen seen = new Seen();

        fetcher(egress).fetch(source(pages(2), rule("RESULT.CODE", ResponseAction.END, null, null, "INFO-200")), "k",
                VARS, seen);

        assertThat(seen.pages).isEmpty();
        assertThat(seen.empty).containsExactly("INFO-200");
    }

    @Test
    void theFirstMatchingLineWinsAndANoMatchTakesThePage() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, code("X")});
        HttpSource src = source(null,
                rule("RESULT.CODE", ResponseAction.FAIL, null, "first", "X"),
                rule("RESULT.CODE", ResponseAction.END, null, "second", "X"));
        assertThatThrownBy(() -> fetcher(egress).fetch(src, "k", VARS, new Seen())).hasMessageContaining("first");

        ScriptedEgress none = new ScriptedEgress();
        none.script.add(new Object[]{200, items(1)});
        Seen seen = new Seen();
        fetcher(none).fetch(src, "k", VARS, seen);
        assertThat(seen.pages).containsExactly(items(1));
    }

    @Test
    void aRuleReadsAnXmlBodyThroughItsRootElement() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "<RESULT><CODE>INFO-100</CODE><MESSAGE>bad key</MESSAGE></RESULT>", "text/xml"});
        HttpSource src = source(null, rule("RESULT.CODE", ResponseAction.FAIL, null, "credentials rejected", "INFO-100"));

        assertThatThrownBy(() -> fetcher(egress).fetch(src, "k", VARS, new Seen()))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("INFO-100").hasMessageContaining("credentials rejected");
    }

    @Test
    void aRuleReadsAnErrorAnswerThatIsNotInTheFormatTheDefinitionNames() {
        ResponseRule limit = rule("code", ResponseAction.FAIL, null, "한도 초과", "LIMIT");
        for (HttpSource src : List.of(source(FormatKind.CSV, null, limit), source(FormatKind.XML, null, limit),
                source(FormatKind.CSV, ArchiveKind.ZIP, limit), source(FormatKind.JSON, ArchiveKind.GZIP, limit))) {
            ScriptedEgress egress = new ScriptedEgress();
            egress.script.add(new Object[]{200, "{\"code\":\"LIMIT\",\"msg\":\"x\"}"});
            assertThatThrownBy(() -> fetcher(egress).fetch(src, "k", VARS, new Seen()))
                    .as(src.format().toString()).isInstanceOf(PipelineRunFailure.class)
                    .hasMessageContaining("'code' = LIMIT").hasMessageContaining("한도 초과");
        }

        ScriptedEgress xml = new ScriptedEgress();
        xml.script.add(new Object[]{200, "<RESULT><CODE>INFO-200</CODE></RESULT>", "text/xml"});
        Seen seen = new Seen();
        fetcher(xml).fetch(source(FormatKind.CSV, ArchiveKind.ZIP,
                rule("RESULT.CODE", ResponseAction.EMPTY, null, null, "INFO-200")), "k", VARS, seen);
        assertThat(seen.pages).isEmpty();
        assertThat(seen.empty).containsExactly("INFO-200");
    }

    @Test
    void aRetryRuleRetriesAnErrorAnswerOfACsvSourceAndTheCsvIsThenTaken() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "{\"code\":\"BUSY\"}"});
        egress.script.add(new Object[]{200, "code,name\nBUSY,a\n", "text/csv"});
        Seen seen = new Seen();

        fetcher(egress).fetch(source(FormatKind.CSV, null, rule("code", ResponseAction.RETRY, null, null, "BUSY")), "k",
                VARS, seen);

        assertThat(egress.urls).hasSize(2);
        assertThat(seen.pages).containsExactly("[{\"code\":\"BUSY\",\"name\":\"a\"}]");
    }

    @Test
    void anUnreadableArchiveThatNoRuleMatchesStillFailsAsUnreadable() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "{\"code\":\"OTHER\"}"});
        HttpSource src = source(FormatKind.CSV, ArchiveKind.ZIP, rule("code", ResponseAction.FAIL, null, null, "LIMIT"));

        assertThatThrownBy(() -> fetcher(egress).fetch(src, "k", VARS, new Seen()))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("ZIP");
    }

    @Test
    void anXmlBodyWithADoctypeIsNotReadAndTakesNoRuleMatch() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "<!DOCTYPE r [<!ENTITY e SYSTEM \"file:///etc/hostname\">]><r><c>&e;</c></r>",
                "text/xml"});
        HttpSource src = source(null, rule("r.c", ResponseAction.FAIL, null, null, "x"));
        Seen seen = new Seen();

        fetcher(egress).fetch(src, "k", VARS, seen);

        assertThat(seen.pages).hasSize(1);
    }

    @Test
    void aFailureReasonNeverHoldsTheSourceKeyEvenWhenTheCodeQuotesIt() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "{\"error\":\"secret-key\"}"});
        HttpSource src = new HttpSource("GET", "https://api.example.com/items", Map.of(), null, null, KeyPlacement.QUERY,
                "serviceKey", null, null, null, null, List.of(rule("error", ResponseAction.FAIL, null, null, "secret-key")));

        assertThatThrownBy(() -> fetcher(egress).fetch(src, "secret-key", VARS, new Seen()))
                .isInstanceOf(PipelineRunFailure.class).hasMessageNotContaining("secret-key");
    }
}
