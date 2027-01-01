package com.daquv.quvi.service.report;

import com.daquv.quvi.entity.DashboardConfig;
import com.daquv.quvi.repository.DashboardConfigRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class DashboardService implements UserDeletionParticipant {

    private final DashboardConfigRepository dashboardConfigRepository;
    private final SettingService settingService;
    private final ReportAccessPolicy accessPolicy;

    @Transactional
    public void setDashboard(String userId, Long reportId) {
        Long universeId = settingService.requireUniverseIdOf(userId);
        // insert-validation — DB FK 가 강제하던 "참조 report 실재"를 app 이 검증한다.
        // FK 끄는 배포에서 dangling dashboard_config→report 를 방지한다.
        //
        // 소유자가 아니라 "보이는가" 로 묻는다 — 공유된 남의 보고서도 자기 홈으로 걸 수 있다.
        // 그 보고서가 내려가거나(unshare) 지워지면 다음 진입이 "찾을 수 없다" 로 떨어진다: 걸어 둔
        // 사람의 참조를 대신 끊지 않는다(내려간 것은 다시 열리면 그대로 돌아온다).
        if (reportId != null) {
            accessPolicy.requireReadable(reportId, userId, false);
        }

        Optional<DashboardConfig> existing = find(userId, universeId);

        if (existing.isPresent()) {
            dashboardConfigRepository.delete(existing.get());
            dashboardConfigRepository.flush();
        }

        DashboardConfig config = DashboardConfig.builder()
                .userId(userId)
                .universeId(universeId)
                .reportId(reportId)
                .build();
        dashboardConfigRepository.save(config);
    }

    public Optional<DashboardConfig> getDashboard(String userId) {
        return find(userId, settingService.universeIdOf(userId));
    }

    @Transactional
    public void removeDashboard(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId != null) {
            dashboardConfigRepository.deleteByUserIdAndUniverseId(userId, universeId);
        }
    }

    // 지금 선 범위만이 아니라 서 있었던 모든 Universe 의 지정을 지운다.
    @Override
    @Transactional
    public void purgeForUserDeletion(String userId) {
        dashboardConfigRepository.deleteByUserId(userId);
    }

    private Optional<DashboardConfig> find(String userId, Long universeId) {
        return universeId == null ? Optional.empty()
                : dashboardConfigRepository.findByUserIdAndUniverseId(userId, universeId);
    }
}
