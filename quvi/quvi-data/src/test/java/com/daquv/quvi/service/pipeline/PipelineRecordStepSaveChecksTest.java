package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.JoinKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NamedExpression;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordStep;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepAggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepFunction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.asc;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.group;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.join;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.keepKeysWhere;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.latest;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.number;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.union;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save refuses a record step outside the form a step has, one that names a Stream the Pipeline does not
 * have or its own, Streams that read each other's records in a cycle, an expression that reads the field of a column
 * kept out or loaded encrypted (of the Stream's own record or of the Stream a join reads), a field a group left out
 * (of the Stream's own record or of the Stream a join reads), and a field added twice, naming the Stream and the step; well-formed steps save.
 * Rule: DP-C3
 * Rule: DP-I31
 */
class PipelineRecordStepSaveChecksTest extends PipelineServiceTestBase {

    private static final Column CODE = Column.of("code", NeutralType.TEXT, 20, null, null, null, null);
    private static final Column NAME = Column.of("name", NeutralType.TEXT, 20, null, null, null, null);

    @Test
    void wellFormedStepsSave() {
        String admin = systemAdmin();
        actAs(admin);
        Stream rows = stream("rows",
                join("names", JoinKind.LEFT, "this.code = other.code", List.of(new NamedExpression("label", "other.name"))),
                latest(List.of("code"), List.of(asc("label"))),
                number(List.of("code"), List.of(asc("label")), "pos"),
                keepKeysWhere(List.of("code"), List.of(asc("pos")), "label IS NOT NULL"),
                union("names"));

        assertThatCode(() -> service.save(admin, null, request(rows, stream("names")))).doesNotThrowAnyException();
    }

    @Test
    void aStepTheSaveCannotStandBehindIsRefusedNamingTheStreamAndTheStep() {
        String admin = systemAdmin();
        actAs(admin);
        Column hidden = new Column("secret", NeutralType.TEXT, 20, null, null, null, null, ColumnHandling.NOT_LOADED, null, null);
        Stream names = stream("names");
        Stream hiddenNames = new Stream("names", SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(CODE, hidden), null,
                null, null, null, null, null, null, null, null, null);
        Column hiddenByExpression = new Column("ssn_kept_out", NeutralType.TEXT, 20, null, null, null, null,
                ColumnHandling.NOT_LOADED, null, null, "TRIM(ssn)");
        Stream expressionHiddenNames = new Stream("names", SyncMode.FULL_REFRESH_OVERWRITE, null, null,
                List.of(CODE, hiddenByExpression), null, null, null, null, null, null, null, null, null, null);
        Map<String, PipelineSaveRequest> refused = new LinkedHashMap<>();
        refused.put("종류를 정하세요", request(stream("rows", new RecordStep(null, null, null, null, null, null, null, null,
                null, null)), names));
        refused.put("순서(order)", request(stream("rows", new RecordStep(StepKind.LATEST_PER_KEY, List.of("code"), null,
                null, null, null, null, null, null, null)), names));
        refused.put("식이 비었습니다", request(stream("rows", keepKeysWhere(List.of("code"), List.of(asc("code")), null)), names));
        refused.put("쓰지 않습니다", request(stream("rows", new RecordStep(StepKind.UNION, List.of("code"), null, null, null,
                null, null, "names", null, null)), names));
        refused.put("이 Pipeline 에 없습니다", request(stream("rows", union("nowhere")), names));
        refused.put("자기 Stream", request(stream("rows", union("rows")), names));
        refused.put("고리", request(stream("rows", union("names")), stream("names", union("rows"))));
        refused.put("this. 나 other.", request(stream("rows", join("names", JoinKind.INNER, "code = other.code", null)), names));
        refused.put("field 'secret'", request(
                new Stream("rows", SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(CODE, hidden), null, null, null,
                        null, null, null, null, null, null, null, null, null, null, null, null, null,
                        List.of(latest(List.of("secret"), List.of(asc("code"))))), names));
        refused.put("field 'ssn'", request(
                new Stream("rows", SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(CODE, hiddenByExpression), null,
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                        List.of(latest(List.of("ssn"), List.of(asc("code"))))), names));
        refused.put("칸 'ssn_kept_out'", request(
                stream("rows", join("names", JoinKind.INNER, "this.code = other.ssn", null)), expressionHiddenNames));
        refused.put("Stream names", request(stream("rows", join("names", JoinKind.INNER, "this.code = other.secret", null)),
                hiddenNames));
        refused.put("GROUP 이 남기지 않아", request(stream("rows",
                group(List.of(new NamedExpression("code", "code")), List.of(new StepAggregate(StepFunction.COUNT, null, "n"))),
                latest(List.of("code"), List.of(asc("name")))), names));
        refused.put("두 번 더합니다", request(stream("rows",
                number(List.of("code"), List.of(asc("code")), "pos"), number(List.of("code"), List.of(asc("code")), "pos")),
                names));
        refused.put("식 없이는 COUNT", request(stream("rows", group(null,
                List.of(new StepAggregate(StepFunction.SUM, null, "n")))), names));
        refused.forEach((reason, r) -> assertThatThrownBy(() -> service.save(admin, null, r)).as(reason)
                .isInstanceOf(BusinessException.class).hasMessageContaining("Stream ").hasMessageContaining(reason));
    }

    @Test
    void aJoinThatReadsAFieldTheOtherStreamsGroupLeftOutIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        Stream grouped = grouped();
        String reason = "'name' 은(는) Stream names 의 GROUP 이 남기지 않아";

        List.of(join("names", JoinKind.INNER, "this.code = other.name", null),
                join("names", JoinKind.LEFT, "this.code = other.code", List.of(new NamedExpression("label", "other.name"))))
                .forEach(step -> assertThatThrownBy(() -> service.save(admin, null, request(stream("rows", step), grouped)))
                        .isInstanceOf(BusinessException.class)
                        .hasMessageContaining("Stream rows 의 레코드 간 변환 단계 1(JOIN)").hasMessageContaining(reason));
    }

    @Test
    void aJoinReadsWhatTheOtherStreamsRecordsHaveAfterItsGroup() {
        String admin = systemAdmin();
        actAs(admin);
        Stream numbered = grouped(number(List.of("code"), List.of(asc("n")), "pos"));
        assertThatCode(() -> service.save(admin, null, request(
                stream("rows", join("names", JoinKind.INNER, "this.code = other.code AND other.n > 0",
                        List.of(new NamedExpression("p", "other.pos")))), numbered)))
                .as("group 의 field 와 그 뒤 단계가 더한 field").doesNotThrowAnyException();
    }

    @Test
    void aJoinReadsWhatAUnionAfterTheGroupBringsAndTheColumnsOfAnIncrementalStream() {
        RecordStep readsName = join("names", JoinKind.INNER, "this.code = other.name", null);
        Column renamed = Column.of("name", NeutralType.TEXT, 20, null, null, "code", null);
        Stream incremental = new Stream("names", SyncMode.INCREMENTAL_APPEND, null, null, List.of(CODE, renamed), null,
                "code", null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                List.of(byCode()));

        assertThatCode(() -> RecordStepChecks.check(new PipelineDefinition(null, null, List.of(stream("rows", readsName),
                grouped(union("more")), stream("more"))), false))
                .as("합친 Stream 의 field").doesNotThrowAnyException();
        assertThatCode(() -> RecordStepChecks.check(
                new PipelineDefinition(null, null, List.of(stream("rows", readsName), incremental)), false))
                .as("증분 Stream 은 테이블의 칸 이름으로 읽는다").doesNotThrowAnyException();
    }

    private static Stream grouped(RecordStep... later) {
        List<RecordStep> steps = new ArrayList<>(List.of(byCode()));
        steps.addAll(List.of(later));
        return new Stream("names", SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(CODE), null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, steps);
    }

    private static RecordStep byCode() {
        return group(List.of(new NamedExpression("code", "code")), List.of(new StepAggregate(StepFunction.COUNT, null, "n")));
    }

    private static Stream stream(String table, RecordStep... steps) {
        return new Stream(table, SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(CODE, NAME), null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, steps.length == 0 ? null : List.of(steps));
    }

    private PipelineSaveRequest request(Stream... streams) {
        PipelineSaveRequest base = definition("wdi", "https://api.example.com", null);
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(),
                new PipelineDefinition(base.definition().http(), null, List.of(streams)), base.sourceKey(),
                base.upstreamPipelineId(), base.operatorUserId(), base.notification(), base.freshnessMinutes());
    }
}
