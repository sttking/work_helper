package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * invariant — 저장은 창 속도 제한을 창의 길이와 창 안의 부름 수 한 쌍으로만 받고, 속도 제한과 부름 상한은 모두 1 이상의 유한한 수여야
 * 한다.
 * Rule: DP-I21
 */
class PipelineCallLimitSaveChecksTest {

    private static final long TARGET = 5L;

    private final DbSourceRepository dbSources = mock(DbSourceRepository.class);
    private final PipelineService service = new PipelineService(mock(PipelineRepository.class), null, null, null, null,
            dbSources, null, mock(PipelineDefinitionStore.class), null, null, null, null, null, null, null, null, null,
            null, null);

    PipelineCallLimitSaveChecksTest() {
        when(dbSources.findById(TARGET)).thenReturn(Optional.of(DbSource.builder().id(TARGET).dbType(DbType.POSTGRESQL)
                .connectionType(ConnectionType.JDBC).writesEnabled(true).build()));
    }

    @Test
    void aWindowNeedsBothItsLengthAndItsCalls() {
        assertThatThrownBy(() -> service.validate(request(10, null, null))).isInstanceOf(BusinessException.class)
                .hasMessageContaining("함께");
        assertThatThrownBy(() -> service.validate(request(null, 5, null))).isInstanceOf(BusinessException.class)
                .hasMessageContaining("함께");
    }

    @Test
    void theLimitsAreAtLeastOneAndBounded() {
        assertThatThrownBy(() -> service.validate(request(0, 5, null))).isInstanceOf(BusinessException.class)
                .hasMessageContaining("창의 길이");
        assertThatThrownBy(() -> service.validate(request(10, 0, null))).isInstanceOf(BusinessException.class)
                .hasMessageContaining("창 안의 부름 수");
        assertThatThrownBy(() -> service.validate(request(null, null, 0))).isInstanceOf(BusinessException.class)
                .hasMessageContaining("부름 상한");
        assertThatThrownBy(() -> service.validate(request(null, null, PipelineService.MAX_CALL_LIMIT + 1)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("부름 상한");
    }

    @Test
    void aWindowAndABudgetTogetherAreSaved() {
        assertThat(service.validate(request(180, 240, 8000))).isNotNull();
    }

    private static PipelineSaveRequest request(Integer windowSeconds, Integer windowCalls, Integer budget) {
        HttpSource http = new HttpSource("GET", "https://api.example.com/sales", null, null, null, KeyPlacement.NONE,
                null, null, "items", null, null, windowSeconds, windowCalls, budget);
        Stream s = new Stream("sales", SyncMode.FULL_REFRESH_OVERWRITE, null, null,
                List.of(Column.of("code", NeutralType.TEXT, 20, null, null, null, null)), null, null, null, null, null,
                null, null, null, null, null);
        return new PipelineSaveRequest("sales", PipelineSourceKind.HTTP, TARGET, null, null, false,
                new PipelineDefinition(http, null, List.of(s)), null, null, null, null, null);
    }
}
