package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.service.scheduler.NamedLock;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * invariant — a save takes the deployment's Pipeline save fence before it reads anything it checks, so two saves at
 * once cannot both pass the check against other Pipelines' tables and upstreams; a Pipeline's own row lock does not
 * hold back another Pipeline's save.
 *
 * Rule: DP-C3
 */
class PipelineSaveChecksOtherPipelinesInsideTheFenceTest {

    private static final class Fenced extends RuntimeException {
    }

    @Test
    void theFenceComesBeforeAnyRead() {
        // 저장소는 모두 비어 있다 — 울타리 앞에서 무엇이든 읽으면 NullPointerException 이 먼저 난다.
        PipelineService service = new PipelineService(null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null);
        NamedLock lock = mock(NamedLock.class);
        doThrow(new Fenced()).when(lock).fence(SchedulerLock.LOCK_PIPELINE_SAVE);
        service.setNamedLock(lock);
        Stream s = new Stream("rates", SyncMode.FULL_REFRESH_OVERWRITE, null, null,
                List.of(Column.of("code", NeutralType.TEXT, 20, null, null, null, null)), null, null, null, null, null,
                null, null, null, null, null);
        PipelineSaveRequest r = new PipelineSaveRequest("rates", PipelineSourceKind.HTTP, 5L, null, null, false,
                new PipelineDefinition(new HttpSource("GET", "https://api.example.com/a", null, null, null, null, null,
                        null, "items", null, null), null, List.of(s)), null, null, null, null, null);

        assertThatThrownBy(() -> service.save("user1", 9L, r)).isInstanceOf(Fenced.class);
        assertThatThrownBy(() -> service.save("user1", null, r)).isInstanceOf(Fenced.class);
    }
}
