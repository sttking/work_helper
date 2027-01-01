package com.daquv.quvi.service.universe;


import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionSettingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

/**
 * Purpose: invariant — 설정 묶음은 세 자리에서 조립된다. LLM·agent·채점 기본값은 그 범위의 version(따로 말하지 않으면
 * active main)에서, 범위가 정하는 나머지 값은 그 범위 행에서, 배포 전체가 하나만 갖는 값은 배포 행에서 온다. 사람 축은
 * 여기 없다 — 같은 범위에 선 두 사람은 글자 그대로 같은 묶음을 받는다.
 *
 * Rule: UNI-C7, UNI-I9
 */
@ExtendWith(MockitoExtension.class)
class UniverseConfigAssemblyTest {

    private static final Long RANGE = 42L;
    private static final Long MAIN = 7L;

    @Mock private UniverseConfigRepository universeConfigRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private VersionSettingService versionSettingService;
    @Mock private TextStoreService textStoreService;
    @InjectMocks private UniverseConfigService service;

    /** 그 범위의 active main 이 {@code MAIN} 이고, 그 version 은 tableTopK 를, branch {@code branch} 는 다른 값을 정했다. */
    private void versions(Long branch) {
        LayerVersion main = LayerVersion.builder().universeId(RANGE).build();
        ReflectionTestUtils.setField(main, "versionId", MAIN);
        lenient().when(layerVersionRepository.findByUniverseIdAndBranchNameAndStatus(
                RANGE, LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)).thenReturn(Optional.of(main));
        lenient().doAnswer(inv -> {
            Setting s = inv.getArgument(0);
            Long v = inv.getArgument(1);
            s.setTableTopK(MAIN.equals(v) ? 11 : branch.equals(v) ? 22 : null);
            return null;
        }).when(versionSettingService).overlay(any(Setting.class), any());
    }

    private void rangeRow(UniverseConfig row) {
        lenient().when(universeConfigRepository.findById(RANGE)).thenReturn(Optional.ofNullable(row));
    }

    private void deploymentRow(UniverseConfig row) {
        lenient().when(universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID))
                .thenReturn(Optional.ofNullable(row));
    }

    @Test
    void rangeItems_comeFromTheRangeRow() {
        rangeRow(UniverseConfig.builder().universeId(RANGE)
                .evalRetentionMaxRuns(3).evalRetentionDays(14).build());
        deploymentRow(null);

        Setting assembled = service.assemble("u1", RANGE);

        assertThat(assembled.getEvalRetentionMaxRuns()).isEqualTo(3);
        assertThat(assembled.getEvalRetentionDays()).isEqualTo(14);
    }

    /** version 항목은 따로 말하지 않으면 active main 의 값이고, version 을 말하면 그 version 의 값이다. */
    @Test
    void versionItems_comeFromTheVersion() {
        rangeRow(UniverseConfig.builder().universeId(RANGE).build());
        deploymentRow(null);
        versions(9L);

        assertThat(service.assemble("u1", RANGE).getTableTopK()).isEqualTo(11);
        assertThat(service.assemble("u1", RANGE, 9L).getTableTopK()).isEqualTo(22);
    }

    /** 범위가 안 정한 항목은 비어 있다 — 묶음이 아니라 항목 단위로 산다. */
    @Test
    void itemsTheRangeDidNotSet_stayEmpty() {
        rangeRow(UniverseConfig.builder().universeId(RANGE).evalRetentionMaxRuns(3).build());
        deploymentRow(null);

        assertThat(service.assemble("u1", RANGE).getEvalRetentionDays()).isNull();
    }

    /** 로그인 유휴 시간은 범위가 아니라 배포의 사실이라 배포 행에서 온다. */
    @Test
    void deploymentFacts_comeFromTheDeploymentRow() {
        rangeRow(UniverseConfig.builder().universeId(RANGE).build());
        deploymentRow(UniverseConfig.builder()
                .universeId(UniverseConfig.DEPLOYMENT_ROW_ID)
                .loginIdleMinutes(45)
                .build());

        assertThat(service.assemble("u1", RANGE).getLoginIdleMinutes())
                .isEqualTo(45);
    }

    /** 배정이 없는 사람도 배포 인프라 값은 받는다 — 그 값은 범위와 무관하다. */
    @Test
    void withoutARange_deploymentFactsStillApply() {
        deploymentRow(UniverseConfig.builder()
                .universeId(UniverseConfig.DEPLOYMENT_ROW_ID)
                .loginIdleMinutes(45)
                .build());

        Setting assembled = service.assemble("u1", null);

        assertThat(assembled.getLoginIdleMinutes()).isEqualTo(45);
        assertThat(assembled.getTableTopK()).isNull();
    }

    /** 아무 행도 없는 배포에서도 조립은 성립한다 — 빈 묶음이지 실패가 아니다. */
    @Test
    void withNoRowsAtAll_theBundleIsEmptyButUsable() {
        rangeRow(null);
        deploymentRow(null);

        Setting assembled = service.assemble("u1", RANGE);

        assertThat(assembled.getUserId()).isEqualTo("u1");
        assertThat(assembled.getUniverseId()).isEqualTo(RANGE);
        assertThat(assembled.getTableTopK()).isNull();
    }

    /** 조립본은 영속 상태가 아니다 — 두 호출자가 같은 객체를 나눠 갖지 않는다. */
    @Test
    void eachAssemblyIsItsOwnObject() {
        rangeRow(UniverseConfig.builder().universeId(RANGE).evalRetentionMaxRuns(3).build());
        deploymentRow(null);

        assertThat(service.assemble("u1", RANGE)).isNotSameAs(service.assemble("u1", RANGE));
    }
}
