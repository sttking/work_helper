package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 속성 이름 매핑은 Universe 설정 배포 행의 한 칸(UTF-8 byte) 안에서만 저장된다. 칸을 넘는 매핑은 저장 전에
 * "너무 깁니다" 로 거절되고 아무것도 쓰이지 않으며, 칸에 드는 매핑은 그대로 저장된다.
 *
 * Rule: DL-I20
 */
class AttributeMappingFitsItsColumnTest {

    @Test
    void aMappingOverTheColumnIsRefusedBeforeTheWrite() throws Exception {
        Map<Long, UniverseConfig> rows = new HashMap<>();
        ObjectMapper mapper = new ObjectMapper();
        AttributeMappingService mapping = new AttributeMappingService(UniverseConfigRows.inMemory(rows), mapper,
                mock(CheckpointVersionService.class), mock(NamedLock.class));
        List<AttributeMappingDto.Entry> entries = new ArrayList<>();
        while (!Utf8Text.exceedsBytes(mapper.writeValueAsString(new AttributeMappingDto(entries)),
                AttributeMappingService.MAX_JSON_BYTES)) {
            int i = entries.size();
            entries.add(new AttributeMappingDto.Entry("http://idp.example/claims/attribute-" + i, "attribute" + i, false));
        }

        assertThatThrownBy(() -> mapping.save(new AttributeMappingDto(entries)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT);
                    assertThat(e.getMessage()).contains("너무 깁니다").doesNotContain("byte");
                });
        assertThat(rows).isEmpty();

        mapping.save(new AttributeMappingDto(entries.subList(0, entries.size() - 1)));
        assertThat(rows.get(UniverseConfig.DEPLOYMENT_ROW_ID).getAttributeMapping())
                .contains("attribute" + (entries.size() - 2));
    }
}
