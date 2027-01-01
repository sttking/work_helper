package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchActivity;
import com.daquv.quvi.service.sl.branch.SlBranchWriters;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.MainVersionNotWritableException;
import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — Semantic Layer 정의를 고치는 모든 표면이 지나는 쓰기 게이트의 판정표.
 *
 *          잠그는 주장: <b>쓸 수 있는 version 은 살아 있는 Branch(main 이 아니고 ACTIVE) 하나뿐이다.</b>
 *          내려간 옛 main 과 병합·닫힌 Branch 는 그 versionId 의 data 가 이력·revert·fork 의 기준이라
 *          고정된 사본이어야 하고, run 시점 설정 복사본(SNAPSHOT)도 고정이며, PR 이 열린 Branch 는 검토 중이라 고정이다. 판정을 금지 목록으로 두면
 *          상태가 하나 늘 때마다 그 상태가 조용히 쓰기 가능해진다 — 그래서 상태 전수 × main 여부를 다 든다.
 *
 * Rule: MSF-A1, MSF-I1, SL-I50, SV-C2, SV-I5, SV-I10, SV-I25
 */
class VersionWriteGuardStatusTableTest {

    private static final Long VERSION_ID = 7L;

    static Stream<Arguments> everyStatusOnMainAndBranch() {
        return Arrays.stream(LayerVersionStatus.values())
                .flatMap(status -> Stream.of(
                        Arguments.of(LayerVersion.MAIN_BRANCH_NAME, status),
                        Arguments.of("feature", status)));
    }

    @ParameterizedTest(name = "{0} / {1}")
    @MethodSource("everyStatusOnMainAndBranch")
    void onlyAnActiveBranchIsWritable(String branchName, LayerVersionStatus status) {
        VersionWriteGuard guard = guardOver(LayerVersion.builder().branchName(branchName).status(status).build());

        boolean main = LayerVersion.MAIN_BRANCH_NAME.equals(branchName);
        if (!main && status == LayerVersionStatus.ACTIVE) {
            assertThatCode(() -> guard.rejectIfNotWritable(VERSION_ID)).doesNotThrowAnyException();
            return;
        }
        assertThatThrownBy(() -> guard.rejectIfNotWritable(VERSION_ID))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getMessage()).isEqualTo(expectedRefusal(main, status).getMessage()));
    }

    /**
     * Proposal 반영 게이트는 ACTIVE main 만 허용한다 — 살아 있는 Branch 도 거절한다. weight override 는 diff·merge 가 옮기지
     * 않으므로 Branch 에 반영하면 검토에 안 보이고 merge 에서 사라진다.
     */
    @ParameterizedTest(name = "{0} / {1}")
    @MethodSource("everyStatusOnMainAndBranch")
    void proposalGateAdmitsOnlyActiveMain(String branchName, LayerVersionStatus status) {
        VersionWriteGuard guard = guardOver(LayerVersion.builder().branchName(branchName).status(status).build());

        if (LayerVersion.MAIN_BRANCH_NAME.equals(branchName) && status == LayerVersionStatus.ACTIVE) {
            assertThatCode(() -> guard.rejectUnlessActiveMain(VERSION_ID)).doesNotThrowAnyException();
            return;
        }
        assertThatThrownBy(() -> guard.rejectUnlessActiveMain(VERSION_ID))
                .isInstanceOf(BusinessException.class);
    }

    /**
     * active main 의 거절만 그 main 의 좌표를 싣는다 — 화면은 이 거절을 받아 그 Universe 에 Branch 를 파고 같은 쓰기를 다시
     * 보낸다. 다른 거절(PR·닫힌 version)은 Branch 를 파도 풀리지 않으므로 좌표가 없다.
     */
    @Test
    void activeMainRefusalCarriesTheMainItRefused() {
        LayerVersion main = LayerVersion.builder().universeId(3L).branchName(LayerVersion.MAIN_BRANCH_NAME)
                .status(LayerVersionStatus.ACTIVE).build();
        ReflectionTestUtils.setField(main, "versionId", VERSION_ID);
        VersionWriteGuard guard = guardOver(main);

        assertThatThrownBy(() -> guard.rejectIfNotWritable(VERSION_ID))
                .isInstanceOfSatisfying(MainVersionNotWritableException.class, e -> {
                    assertThat(e.getUniverseId()).isEqualTo(3L);
                    assertThat(e.getVersionId()).isEqualTo(VERSION_ID);
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE);
                });

        VersionWriteGuard frozen = guardOver(LayerVersion.builder().branchName("feature")
                .status(LayerVersionStatus.PR_OPEN).build());
        assertThatThrownBy(() -> frozen.rejectIfNotWritable(VERSION_ID))
                .isNotInstanceOf(MainVersionNotWritableException.class);
    }

    /** 쓰기 전 판정(checkWritable)은 같은 표를 따르되 쓴 사람도 쓴 시각도 남기지 않는다 — 쓰기가 커밋되기 전이라서다. */
    @ParameterizedTest(name = "{0} / {1}")
    @MethodSource("everyStatusOnMainAndBranch")
    void checkWritableFollowsTheSameTableAndRecordsNothing(String branchName, LayerVersionStatus status) {
        LayerVersion version = LayerVersion.builder().branchName(branchName).status(status).build();
        SlBranchWriters writers = mock(SlBranchWriters.class);
        SlBranchActivity activity = mock(SlBranchActivity.class);
        VersionWriteGuard guard = guardOver(version, writers, activity);

        boolean writable = !LayerVersion.MAIN_BRANCH_NAME.equals(branchName) && status == LayerVersionStatus.ACTIVE;
        if (writable) {
            assertThatCode(() -> guard.checkWritable(VERSION_ID)).doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> guard.checkWritable(VERSION_ID)).isInstanceOf(BusinessException.class);
        }

        verifyNoInteractions(writers, activity);
    }

    @Test
    void rejectIfNotWritableRecordsTheWriterAndTheTimeOnlyOnAWritableBranch() {
        LayerVersion branch = LayerVersion.builder().branchName("feature").status(LayerVersionStatus.ACTIVE).build();
        SlBranchWriters writers = mock(SlBranchWriters.class);
        SlBranchActivity activity = mock(SlBranchActivity.class);

        guardOver(branch, writers, activity).rejectIfNotWritable(VERSION_ID);

        verify(writers).recordCurrentWriter(branch);
        verify(activity).touch(branch);

        SlBranchActivity refusedActivity = mock(SlBranchActivity.class);
        LayerVersion frozen = LayerVersion.builder().branchName("feature").status(LayerVersionStatus.PR_OPEN).build();
        assertThatThrownBy(() -> guardOver(frozen, mock(SlBranchWriters.class), refusedActivity)
                .rejectIfNotWritable(VERSION_ID)).isInstanceOf(BusinessException.class);
        verify(refusedActivity, never()).touch(any());
    }

    /** 거절 문구는 다음 행동을 지시한다 — PR 은 취소, active main 은 Branch, 닫힌 version 은 새 Branch. */
    private static ExceptionMessage expectedRefusal(boolean main, LayerVersionStatus status) {
        return switch (status) {
            case PR_OPEN -> ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE;
            case ACTIVE -> main ? ExceptionMessage.MAIN_VERSION_NOT_WRITABLE : null;
            case MERGED, CLOSED, SNAPSHOT -> ExceptionMessage.CLOSED_VERSION_NOT_WRITABLE;
        };
    }

    private static VersionWriteGuard guardOver(LayerVersion version) {
        return guardOver(version, mock(SlBranchWriters.class), mock(SlBranchActivity.class));
    }

    private static VersionWriteGuard guardOver(LayerVersion version, SlBranchWriters writers,
            SlBranchActivity activity) {
        LayerVersionRepository repository = mock(LayerVersionRepository.class);
        when(repository.findById(VERSION_ID)).thenReturn(Optional.of(version));
        return new VersionWriteGuard(repository, writers, activity);
    }
}
