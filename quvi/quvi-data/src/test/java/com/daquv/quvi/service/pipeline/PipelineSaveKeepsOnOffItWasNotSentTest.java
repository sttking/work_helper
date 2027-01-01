package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — a save that leaves on or off out keeps the Pipeline on or off as it was, and a new Pipeline saved without
 * it is off; only a save that says so, or turning it on or off, changes it.
 */
class PipelineSaveKeepsOnOffItWasNotSentTest extends PipelineServiceTestBase {

    @Test
    void onOrOffLeftOutStaysAsItWas() {
        String admin = systemAdmin();
        actAs(admin);
        Long id = service.save(admin, null, withEnabled(null)).id();
        assertThat(service.get(id).enabled()).isFalse();

        service.setEnabled(id, true);
        service.save(admin, id, withEnabled(null));
        assertThat(service.get(id).enabled()).isTrue();

        service.save(admin, id, withEnabled(false));
        assertThat(service.get(id).enabled()).isFalse();
    }

    private PipelineSaveRequest withEnabled(Boolean enabled) {
        PipelineSaveRequest r = definition("rates", "https://api.example.com/a", null);
        return new PipelineSaveRequest(r.name(), r.sourceKind(), r.targetDbSourceId(), r.targetSchema(), r.scheduleCron(),
                enabled, r.definition(), r.sourceKey(), r.upstreamPipelineId(), r.operatorUserId(), r.notification(),
                r.freshnessMinutes());
    }
}
