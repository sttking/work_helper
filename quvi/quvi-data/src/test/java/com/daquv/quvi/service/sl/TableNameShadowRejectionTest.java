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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — <b>한 model 의 논리 name 은 다른 model 의 물리 tableName 과 같을 수 없다.</b>
 *
 * <p>model 축의 식별자 해석은 논리 name 이 물리 tableName 을 이긴다. 그래서 겹침을 허용하면 물리
 * 테이블을 가리켜 쓴 SQL 이 조용히 다른 model 로 풀린다 — SQL 편집기는 물리 이름까지 받아 주므로
 * 직격이다. 겹침이 없어야 이름 전개가 멱등해지고, 그래야 저장된 SQL(gold / savedSql)을 실행 시점에
 * 다시 전개해도 같은 것을 가리킨다.
 *
 * <p>같은 축 안의 유일성(논리명끼리 · 소스별 물리명끼리)은 DB unique 제약이 갖지만, 두 컬럼을 가로지르는
 * 이 규칙은 unique 제약으로 표현되지 않아 app 이 소유한다.
 *
 * Rule: SL-I5
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("model 논리 이름은 다른 model 의 물리 테이블 이름을 가릴 수 없다")
class TableNameShadowRejectionTest {

    private static final Long VERSION_ID = 1L;
    private static final Long UNIVERSE_ID = 7L;
    private static final Long BINDING = 51L;
    private static final Long CONNECTION_ID = 900L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private UniverseService universeService;
    @Mock private VersionWriteGuard versionWriteGuard;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;

    @Mock private SemanticContexts semanticContexts;

    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks private SemanticLayerService service;

    // ── 판정 (SemanticIdentityHelper) ──

    @Test
    @DisplayName("논리 이름이 다른 model 의 물리 테이블 이름과 같으면 그 model 을 짚는다")
    void logicalNameOverPhysicalName_isConflict() {
        SemanticTable existing = model(10L, "주문요약", "TB_ORDER", BINDING);

        Optional<SemanticTable> conflict = SemanticIdentityHelper.findTableNameShadowConflict(
                List.of(existing), null, "TB_ORDER", "TB_ORDER_SUMMARY");

        assertThat(conflict).contains(existing);
    }

    @Test
    @DisplayName("대소문자만 다른 것도 겹침이다 — SQL 식별자는 대소문자를 구분하지 않는다")
    void caseInsensitive_isConflict() {
        SemanticTable existing = model(10L, "주문요약", "TB_ORDER", BINDING);

        Optional<SemanticTable> conflict = SemanticIdentityHelper.findTableNameShadowConflict(
                List.of(existing), null, "tb_order", "TB_ORDER_SUMMARY");

        assertThat(conflict).contains(existing);
    }

    @Test
    @DisplayName("반대 방향도 잡는다 — 기존 model 의 논리 이름이 새 model 의 물리 이름을 가리는 경우")
    void existingLogicalNameOverIncomingPhysicalName_isConflict() {
        // 기존 model 은 자기 저장 시점 검사를 이미 지났다. 그때는 상대가 없었다.
        SemanticTable existing = model(10L, "TB_ORDER", "TB_ORDER_RAW", BINDING);

        Optional<SemanticTable> conflict = SemanticIdentityHelper.findTableNameShadowConflict(
                List.of(existing), null, "주문", "TB_ORDER");

        assertThat(conflict).contains(existing);
    }

    @Test
    @DisplayName("이름을 비워 물리명으로 채워진 model 은 겹침이 아니다 — 소스가 다른 동명 테이블은 정상")
    void physicalFallbackName_acrossSources_isNotConflict() {
        // import 기본값(논리명 == 자기 물리명)끼리 만난 것뿐이다. 물리명 유일 제약이
        // (version, source, table_name) 이라 소스가 다르면 애초에 허용된 상태다.
        SemanticTable existing = model(10L, "TB_ORDER", "TB_ORDER", BINDING);

        Optional<SemanticTable> conflict = SemanticIdentityHelper.findTableNameShadowConflict(
                List.of(existing), null, "TB_ORDER", "TB_ORDER");

        assertThat(conflict).isEmpty();
    }

    @Test
    @DisplayName("자기 자신과는 겹치지 않는다 — 이름을 안 바꾼 수정이 자기 때문에 막히면 안 된다")
    void selfIsExcluded() {
        SemanticTable self = model(10L, "주문요약", "TB_ORDER", BINDING);

        Optional<SemanticTable> conflict = SemanticIdentityHelper.findTableNameShadowConflict(
                List.of(self), 10L, "주문요약", "TB_ORDER");

        assertThat(conflict).isEmpty();
    }

    @Test
    @DisplayName("겹치지 않는 이름은 통과한다")
    void unrelatedName_isNotConflict() {
        SemanticTable existing = model(10L, "주문요약", "TB_ORDER", BINDING);

        Optional<SemanticTable> conflict = SemanticIdentityHelper.findTableNameShadowConflict(
                List.of(existing), null, "고객", "TB_CUSTOMER");

        assertThat(conflict).isEmpty();
    }

    // ── 관문 (SemanticLayerService) ──

    @Test
    @DisplayName("생성이 남의 물리 테이블 이름을 논리 이름으로 쓰면 저장 전에 거부한다")
    void createTable_shadowingName_rejected() {
        givenVersion();
        givenExistingTables(model(10L, "주문요약", "TB_ORDER", BINDING));

        assertThatThrownBy(() -> service.createTable(VERSION_ID, dto("TB_ORDER", "TB_ORDER_SUMMARY")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("TB_ORDER");
    }

    @Test
    @DisplayName("수정이 남의 물리 테이블 이름으로 rename 하면 거부한다 — cascade 를 돌리기 전에 막는다")
    void updateTable_renameToShadowingName_rejected() {
        SemanticTable target = model(20L, "주문", "TB_ORDER_SUMMARY", BINDING);
        givenExistingTables(model(10L, "주문요약", "TB_ORDER", BINDING), target);
        given(tableRepository.findById(new SemanticTable.PK(20L, VERSION_ID))).willReturn(Optional.of(target));

        assertThatThrownBy(() -> service.updateTable(VERSION_ID, 20L, dto("TB_ORDER", null), true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("TB_ORDER");
    }

    @Test
    @DisplayName("겹치지 않는 생성은 그대로 저장한다")
    void createTable_unrelatedName_saved() {
        givenVersion();
        givenExistingTables(model(10L, "주문요약", "TB_ORDER", BINDING));
        given(universeService.universeSourceIdFor(UNIVERSE_ID, CONNECTION_ID)).willReturn(BINDING);
        given(tableRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        assertThatCode(() -> service.createTable(VERSION_ID, dto("고객", "TB_CUSTOMER")))
                .doesNotThrowAnyException();
    }

    // ── fixtures ──

    private void givenVersion() {
        given(layerVersionRepository.findById(VERSION_ID)).willReturn(Optional.of(
                LayerVersion.builder().universeId(UNIVERSE_ID).build()));
    }

    private void givenExistingTables(SemanticTable... models) {
        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(models));
    }

    private static SemanticTable model(Long id, String name, String tableName, Long sourceId) {
        SemanticTable m = SemanticTable.builder()
                .versionId(VERSION_ID)
                .universeSourceId(sourceId)
                .name(name)
                .tableName(tableName)
                .build();
        ReflectionTestUtils.setField(m, "tableId", id);
        return m;
    }

    private SlTableDto dto(String name, String tableName) {
        SlTableDto dto = new SlTableDto();
        dto.setName(name);
        dto.setTableName(tableName);
        dto.setConnectionId(CONNECTION_ID);
        return dto;
    }
}
