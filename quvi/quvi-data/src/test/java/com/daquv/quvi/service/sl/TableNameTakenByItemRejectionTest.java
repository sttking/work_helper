package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.universe.UniverseService;
import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — <b>Semantic Table 의 이름(논리 name·물리 tableName)은 같은 version 의 Expression·Join 이름과 같을 수
 * 없다.</b> 같으면 {@code [[이름]]} 이 테이블 인용으로도 이름 인용으로도 읽힌다. Expression·Join 저장은 테이블 이름을
 * 이미 막으므로, 여기서는 반대편인 테이블 생성·rename 을 잠근다(DB 에서 가져오기는 {@code SlImportServiceTest}).
 *
 * Rule: SL-I21
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Semantic Table 이름은 Expression·Join 이름과 같을 수 없다")
class TableNameTakenByItemRejectionTest {

    private static final Long VERSION_ID = 1L;
    private static final Long UNIVERSE_ID = 7L;
    private static final Long BINDING = 51L;
    private static final Long CONNECTION_ID = 900L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private UniverseService universeService;
    @Mock private VersionWriteGuard versionWriteGuard;

    @Mock private SemanticContexts semanticContexts;

    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks private SemanticLayerService service;

    @Test
    @DisplayName("생성이 Expression 이름을 논리 이름으로 쓰면 저장 전에 거부한다")
    void createTable_nameOfExpression_rejected() {
        givenVersion();
        given(expressionRepository.existsByVersionIdAndNameIgnoreCase(VERSION_ID, "월매출")).willReturn(true);

        assertThatThrownBy(() -> service.createTable(VERSION_ID, dto("월매출", "TB_SALES")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("[[월매출]]");
    }

    @Test
    @DisplayName("이름을 비운 생성은 물리 테이블 이름이 논리 이름이 된다 — 그것이 Join 이름이면 거부한다")
    void createTable_blankNameFallsBackToJoinName_rejected() {
        givenVersion();
        given(joinRepository.existsByVersionIdAndNameIgnoreCase(VERSION_ID, "orders_customers")).willReturn(true);

        assertThatThrownBy(() -> service.createTable(VERSION_ID, dto("", "orders_customers")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("orders_customers");
    }

    @Test
    @DisplayName("Expression·Join 이름과 겹치지 않는 생성은 그대로 저장한다")
    void createTable_unrelatedName_saved() {
        givenVersion();
        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of());
        given(universeService.universeSourceIdFor(UNIVERSE_ID, CONNECTION_ID)).willReturn(BINDING);
        given(tableRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        assertThatCode(() -> service.createTable(VERSION_ID, dto("매출", "TB_SALES")))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Expression 이름으로 rename 하면 cascade 를 돌리기 전에 거부한다")
    void updateTable_renameToExpressionName_rejected() {
        SemanticTable target = table(20L, "매출", "TB_SALES");
        given(tableRepository.findById(new SemanticTable.PK(20L, VERSION_ID))).willReturn(Optional.of(target));
        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(target));
        given(expressionRepository.existsByVersionIdAndNameIgnoreCase(VERSION_ID, "월매출")).willReturn(true);

        assertThatThrownBy(() -> service.updateTable(VERSION_ID, 20L, dto("월매출", null), true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("[[월매출]]");
    }

    @Test
    @DisplayName("이름을 바꾸지 않는 수정은 이 규칙 전에 저장된 겹침이 있어도 막지 않는다")
    void updateTable_nameUnchanged_notBlockedByPreexistingCollision() {
        SemanticTable target = table(20L, "월매출", "TB_SALES");
        given(tableRepository.findById(new SemanticTable.PK(20L, VERSION_ID))).willReturn(Optional.of(target));
        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(target));
        given(expressionRepository.existsByVersionIdAndNameIgnoreCase(any(), any())).willReturn(true);
        given(tableRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
        SlTableDto descriptionOnly = new SlTableDto();
        descriptionOnly.setDescription("월별 매출 집계");

        assertThatCode(() -> service.updateTable(VERSION_ID, 20L, descriptionOnly, true))
                .doesNotThrowAnyException();
    }

    private void givenVersion() {
        given(layerVersionRepository.findById(VERSION_ID)).willReturn(Optional.of(
                LayerVersion.builder().universeId(UNIVERSE_ID).build()));
    }

    private static SemanticTable table(Long id, String name, String tableName) {
        SemanticTable m = SemanticTable.builder()
                .versionId(VERSION_ID)
                .universeSourceId(BINDING)
                .name(name)
                .tableName(tableName)
                .build();
        ReflectionTestUtils.setField(m, "tableId", id);
        return m;
    }

    private static SlTableDto dto(String name, String tableName) {
        SlTableDto dto = new SlTableDto();
        dto.setName(name);
        dto.setTableName(tableName);
        dto.setConnectionId(CONNECTION_ID);
        return dto;
    }
}
