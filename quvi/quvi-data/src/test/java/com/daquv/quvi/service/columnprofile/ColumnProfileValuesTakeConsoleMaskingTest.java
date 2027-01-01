package com.daquv.quvi.service.columnprofile;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.columnprofile.ColumnProfileValueDto;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.ColumnProfileValue;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingExceptionsForTest;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Column Profile 값은 Code Mapping 의 수집 값과 같은 자리라 Console 묶음의 Masking Exception 을 거친다. 운영자
 * 화면에서는 원본 예외면 원본을 보지만, 같은 값을 operator tool 로 읽으면 그 결과가 대화에 남으므로 원본 예외가 역할의 기본 판정으로
 * 내려가 가려진다.
 *
 * Rule: CP-I5
 */
@Isolated("Masking Exception 의 정적 연결을 바꾼다")
@ExtendWith(MockitoExtension.class)
class ColumnProfileValuesTakeConsoleMaskingTest {

    private static final String MAINTAINER = "maintainer";
    private static final long PROFILE_ID = 3L;
    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();

    @Mock private ColumnProfileTargets targets;
    @Mock private MappedSemanticColumns mappedColumns;
    @Mock private ColumnProfileRepository profileRepository;
    @Mock private ColumnProfileValueRepository valueRepository;
    @Mock private DecodingRuleRepository ruleRepository;
    @Mock private LayerVersionRepository versionRepository;
    @Mock private AccessShapingService accessShapingService;
    @Mock private UniverseService universeService;
    @Mock private InformationSchemaService informationSchemaService;
    @Mock private AccessShaper shaper;

    @InjectMocks
    private ColumnProfileQueryService service;

    @BeforeEach
    void aCollectedProfileOfAMaskedColumn() {
        UserFixtures.setAuthentication(UserFixtures.createUser(MAINTAINER),
                QuviRole.expand(Set.of(QuviRole.SL_MAINTAINER)));
        when(profileRepository.findById(PROFILE_ID)).thenReturn(Optional.of(ColumnProfile.builder()
                .id(PROFILE_ID).universeId(5L).universeSourceId(7L).schemaName("sales").tableName("customer")
                .columnName("cust_nm").operatorUserId("operator").build()));
        when(valueRepository.findByProfileId(eq(PROFILE_ID), any(Pageable.class))).thenReturn(new PageImpl<>(
                List.of(ColumnProfileValue.builder().profileId(PROFILE_ID).itemValue("홍길동").frequency(4L).build())));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        MaskingViewer.set(null);
    }

    private void custNmMaskedForUsers() {
        when(universeService.dbConnectionForBinding(7L)).thenReturn(Optional.of(CONNECTION));
        when(accessShapingService.shaperForConnection(CONNECTION, MAINTAINER)).thenReturn(Optional.of(shaper));
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(
                Map.of("cust_nm", MaskFormat.FULL), Set.of("cust_nm")));
    }

    private List<String> shown() {
        return service.values(PROFILE_ID, null, 0, 100, MAINTAINER).getItems().stream()
                .map(ColumnProfileValueDto::getItemValue).toList();
    }

    @Test
    void onTheOperatorScreenPassOriginalShowsTheOriginal() throws Exception {
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CONSOLE ? MaskingView.ORIGINAL : MaskingView.CUSTOMER)) {
            assertThat(shown()).containsExactly("홍길동");
        }
    }

    @Test
    void inAnAgentTurnPassOriginalFallsToTheRoleDefault() throws Exception {
        custNmMaskedForUsers();
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CONSOLE ? MaskingView.ORIGINAL : MaskingView.CUSTOMER)) {
            List<String> shown = MaskingViewer.within(new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, true),
                    this::shown);
            assertThat(shown).containsExactly("***");
        }
    }
}
