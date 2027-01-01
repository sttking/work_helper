package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save that names the definition revision its person saw is refused, under the Pipeline's row lock, once
 * a save or a turn on or off has moved the definition past it; each save and each turn on or off moves it. A card that
 * changes a Pipeline is checked as that Pipeline's own save, so its own tables are not read as another Pipeline's.
 *
 * Rule: DP-C1
 */
class PipelineSaveOverAChangedDefinitionTest extends PipelineServiceTestBase {

    @Test
    void aSaveOverAnOlderRevisionIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        PipelineView first = service.save(admin, null, definition("rates", "https://api.example.com/a", null));
        long shown = first.definitionRevision();
        service.setEnabled(first.id(), true);

        PipelineSaveRequest change = definition("rates", "https://api.example.com/b", null);
        assertThatThrownBy(() -> service.save(admin, first.id(), change, shown))
                .isInstanceOf(BusinessException.class).hasMessage(PipelineService.CHANGED_SINCE_SHOWN);

        long now = service.get(first.id()).definitionRevision();
        assertThat(now).isGreaterThan(shown);
        assertThat(service.save(admin, first.id(), change, now).definitionRevision()).isGreaterThan(now);
    }

    @Test
    void anUpdateCardIsCheckedAsThatPipelinesOwnSave() {
        String admin = systemAdmin();
        actAs(admin);
        Long id = service.save(admin, null, definition("rates", "https://api.example.com/a", null)).id();
        PipelineSaveRequest change = definition("rates", "https://api.example.com/b", null);

        assertThat(service.validate(change, id).name()).isEqualTo("rates");
        assertThatThrownBy(() -> service.validate(change, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("rates_rows");
    }
}
