package com.daquv.quvi.service.report;

import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.ReportVisibility;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서를 누가 볼 수 있고 누가 고칠 수 있는가.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>소유자는 자기 보고서를 읽고 고친다.</li>
 *   <li>공유는 읽는 폭만 넓힌다 — 남의 공유물은 열리지만 고쳐지지 않는다.</li>
 *   <li>남의 개인 보고서는 아예 없는 것이다(있다는 사실도 알려주지 않는다).</li>
 *   <li>운영자는 같은 범위의 남의 보고서를 읽고 <b>고친다</b> — 고객이 못 하는 편집을 대신 해 주는
 *       자리라, 열리는데 안 고쳐지면 그 목록은 누를 수 없는 줄이 된다.</li>
 *   <li>범위 축은 등급을 타지 않는다 — 운영자라도 자기가 선 Universe 밖은 없는 것이다.</li>
 * </ul>
 *
 * Rule: CR-I25
 */
class ReportAccessPolicyTest {

    private static final Long UNIVERSE = 1L;
    private static final String OWNER = "owner@daquv.com";
    private static final String PEER = "peer@daquv.com";
    private static final String OPERATOR = "admin@daquv.com";

    private ReportRepository reports;
    private ReportAccessPolicy policy;

    @BeforeEach
    void setUp() {
        reports = mock(ReportRepository.class);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE);
        policy = new ReportAccessPolicy(reports, settings, mock(ReportShareTargets.class));
    }

    private static Report report(Long id, String ownerId, ReportVisibility visibility) {
        Report report = Report.builder()
                .userId(ownerId).universeId(UNIVERSE).title("월간 매출").build();
        ReflectionTestUtils.setField(report, "reportId", id);
        if (visibility == ReportVisibility.UNIVERSE) {
            report.shareToUniverse();
        }
        return report;
    }

    /** 소유자 축 — 자기 것으로 묻는 조회만 답이 있다. */
    private void givenOwnedBy(Long reportId, String ownerId) {
        when(reports.findByReportIdAndUserIdAndUniverseId(reportId, ownerId, UNIVERSE))
                .thenReturn(Optional.of(report(reportId, ownerId, null)));
        when(reports.findVisibleToUser(reportId, UNIVERSE, ownerId, ReportVisibility.UNIVERSE.name()))
                .thenReturn(Optional.of(report(reportId, ownerId, null)));
    }

    @Test
    void ownerReadsAndWritesTheirOwnReport() {
        givenOwnedBy(7L, OWNER);

        assertThat(policy.readable(7L, OWNER, false)).isPresent();
        assertThat(policy.writable(7L, OWNER, false)).isPresent();
    }

    @Test
    void sharingWidensReadingOnly() {
        // 공유물은 "보이는가" 조회에만 잡힌다 — 소유자 조회로는 남의 것이 안 나온다.
        when(reports.findVisibleToUser(7L, UNIVERSE, PEER, ReportVisibility.UNIVERSE.name()))
                .thenReturn(Optional.of(report(7L, OWNER, ReportVisibility.UNIVERSE)));

        assertThat(policy.readable(7L, PEER, false))
                .as("범위에 열린 보고서는 남에게도 열린다")
                .isPresent();
        assertThatThrownBy(() -> policy.requireWritable(7L, PEER, false))
                .as("공유는 읽는 폭만 넓힌다 — 고치려는 사람은 자기 것으로 복사해 간다")
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void someoneElsesPersonalReportDoesNotExist() {
        assertThatThrownBy(() -> policy.requireReadable(7L, PEER, false))
                .as("있다는 사실 자체를 알려주지 않는다 — 거절이 아니라 없음이다")
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void operatorReadsAndWritesSomeoneElsesReportInTheSameUniverse() {
        when(reports.findByReportIdAndUniverseId(7L, UNIVERSE))
                .thenReturn(Optional.of(report(7L, OWNER, null)));

        assertThat(policy.readable(7L, OPERATOR, true)).isPresent();
        assertThat(policy.writable(7L, OPERATOR, true))
                .as("고객 등급에 없는 편집(칩·소스)을 대신 해 주는 자리 — 열리는데 안 고쳐지면 뜻이 없다")
                .isPresent();
        assertThat(policy.canWrite(report(7L, OWNER, null), OPERATOR, true)).isTrue();
    }

    @Test
    void operatorIsStillBoundedByTheirUniverse() {
        // 다른 범위의 보고서는 universeId 로 좁힌 조회에 안 잡힌다.
        when(reports.findByReportIdAndUniverseId(7L, UNIVERSE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> policy.requireWritable(7L, OPERATOR, true))
                .as("등급이 넓히는 것은 소유 축뿐이다 — 범위는 누구에게나 걸린다")
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void ownerIsNotAnOperatorJustBecauseTheyOwnIt() {
        assertThat(policy.canWrite(report(7L, OWNER, null), PEER, false)).isFalse();
        assertThat(policy.canWrite(report(7L, OWNER, null), OWNER, false)).isTrue();
    }
}
