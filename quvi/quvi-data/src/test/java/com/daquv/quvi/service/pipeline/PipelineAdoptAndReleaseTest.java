package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.PipelineObjectRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 이어받는 표시를 단 저장이 그 Stream 의 테이블을, 지운 Pipeline 이 목록에 남긴 것이어도, 그 Pipeline 의 Pipeline
 * Object 로 올리고, 그 Stream 에는 되돌리기가 없다. 놓아주기는 테이블을 목록에서만 빼고 대상에는 닿지 않는다(이 시험의 대상은 닿을 수 없는 주소다). 어느 Pipeline 의 저장된
 * Stream 이든 그 테이블을 싣는 동안은 놓아주지 않고, 사라진 것·스키마는 놓아주지 않는다.
 * Rule: DP-I4
 * Rule: DP-A4
 * Rule: DP-C3
 */
class PipelineAdoptAndReleaseTest extends PipelineServiceTestBase {

    @Autowired PipelineObjectRepository objects;

    @Test
    void aSaveWithTheMarkListsTheTableAndTheStreamHasNoRevert() {
        String admin = systemAdmin();
        actAs(admin);
        Long id = service.save(admin, null, adopting(definition("legacy", "https://api.example.com/a", null), true)).id();

        assertThat(objects.findByPipelineId(id)).extracting(PipelineObject::getObjectName).containsExactly("legacy_rows");
        assertThat(service.get(id).streams()).singleElement().satisfies(s -> assertThat(s.adoptTable()).isTrue());
        assertThatThrownBy(() -> service.revert(id, "legacy_rows")).isInstanceOf(BusinessException.class)
                .hasMessageContaining("되돌릴");
    }

    @Test
    void aSaveWithTheMarkTakesOverATableADeletedPipelineLeftListed() {
        Long left = objects.save(PipelineObject.builder().pipelineName("old").dbSourceId(targetId)
                .kind(PipelineObjectKind.TABLE).objectName("legacy_rows").streamTable("old_rows")
                .createdAt(LocalDateTime.now()).build()).getPipelineObjectId();
        String admin = systemAdmin();
        actAs(admin);
        Long id = service.save(admin, null, adopting(definition("legacy", "https://api.example.com/a", null), true)).id();

        assertThat(objects.findByPipelineId(id)).singleElement().satisfies(o -> {
            assertThat(o.getPipelineObjectId()).isEqualTo(left);
            assertThat(o.getPipelineName()).isEqualTo("legacy");
            assertThat(o.getStreamTable()).isEqualTo("legacy_rows");
        });
    }

    @Test
    void aTableASavedStreamLoadsIsNotReleasedAndOnceNoneDoesItLeavesOnlyTheList() {
        String admin = systemAdmin();
        actAs(admin);
        PipelineSaveRequest r = adopting(definition("kept", "https://api.example.com/k", null), true);
        Long id = service.save(admin, null, r).id();
        Long object = objects.findByPipelineId(id).get(0).getPipelineObjectId();

        assertThatThrownBy(() -> service.releaseObject(object)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("kept_rows").hasMessageContaining("kept");

        Stream s = r.definition().streams().get(0);
        Stream other = new Stream("kept_other", s.syncMode(), null, null, s.columns(), null, null, null, null, null, null,
                null, null, null, null);
        service.save(admin, id, new PipelineSaveRequest(r.name(), r.sourceKind(), r.targetDbSourceId(), r.targetSchema(),
                r.scheduleCron(), r.enabled(), new PipelineDefinition(r.definition().http(), null, List.of(other)), null,
                null, null, null, null));
        service.releaseObject(object);

        assertThat(objects.findById(object)).isEmpty();
    }

    @Test
    void aMissingTableOrASchemaIsNotReleased() {
        Long missing = objects.save(PipelineObject.builder().dbSourceId(targetId).kind(PipelineObjectKind.TABLE)
                .objectName("gone_rows").present(false).createdAt(LocalDateTime.now()).build()).getPipelineObjectId();
        Long schema = objects.save(PipelineObject.builder().dbSourceId(targetId).kind(PipelineObjectKind.SCHEMA)
                .schemaName("mart").createdAt(LocalDateTime.now()).build()).getPipelineObjectId();

        assertThatThrownBy(() -> service.releaseObject(missing)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.releaseObject(schema)).isInstanceOf(BusinessException.class);
        assertThat(objects.findById(missing)).isPresent();
        assertThat(objects.findById(schema)).isPresent();
    }

    private static PipelineSaveRequest adopting(PipelineSaveRequest r, boolean adopt) {
        Stream s = r.definition().streams().get(0);
        Stream marked = new Stream(s.table(), s.syncMode(), s.http(), s.statement(), s.columns(), s.keyColumns(),
                s.cursorColumn(), s.cursorInitial(), s.dateColumn(), s.schemaChangePolicy(), s.quarantineMaxCount(),
                s.quarantineMaxPercent(), s.rowDropLimitPercent(), s.children(), s.slicing(), adopt ? Boolean.TRUE : null);
        return new PipelineSaveRequest(r.name(), r.sourceKind(), r.targetDbSourceId(), r.targetSchema(), r.scheduleCron(),
                r.enabled(), new PipelineDefinition(r.definition().http(), null, List.of(marked)), null,
                r.upstreamPipelineId(), null, null, null);
    }
}
