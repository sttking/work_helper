package com.daquv.quvi.service.report;

import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.ReportVisibility;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 이 보고서를 이 사람이 볼 수 있나, 고칠 수 있나 — 보고서 권한의 단일 판정.
 *
 * <p>축이 둘이다. <b>범위</b>는 누구에게나 걸리고(자기가 선 Universe 밖은 없는 것이다),
 * <b>소유</b>만 역할에 따라 넓어진다: 소유자는 자기 것을, 운영자는 그 범위의 전 소유자 것을 본다.
 * 보기와 고치기가 같은 폭인 것도 의도다 — 운영자가 여는 이유가 고쳐 주기 위해서이므로, 열리는데
 * 안 고쳐지면 그 목록은 누를 수 없는 줄이 된다.
 *
 * <p><b>운영자가 열어도 소유자는 바뀌지 않는다.</b> 게이트를 지난 뒤 쓰는 쪽은 전부 소유자 축으로
 * 푼다 — bookmark 도, text_store 도, 저장되는 행도 소유자의 것이다. 대리 편집이 남기는 것은
 * 소유자의 보고서이지 운영자의 사본이 아니며, 운영자의 신원은 workflow trace 에만 남는다.
 * 이 규칙이 깨지면 저장 한 번에 bookmark 가 운영자 것으로 갈아타고, 다음에 소유자가 저장할 때
 * 다시 자기 것으로 갈아타는 핑퐁이 된다.
 *
 * <p>소유자가 아닌 사람에게 보이는 길은 둘이다 — 범위 전체에 열렸거나, 소유자가 그 사람을 받는
 * 사람으로 지정했거나. 지정 공유의 받는 사람은 보고서 행과 다른 표에 있으므로, "보인다" 의 정의는 보고서
 * repository 가 아니라 여기 있다.
 *
 * <p>못 보는 것은 <b>없는 것</b>으로 떨어진다 — 남의 개인 보고서가 있다는 사실 자체를 알려주지
 * 않는다.
 */
@Service
@RequiredArgsConstructor
public class ReportAccessPolicy {

    private final ReportRepository reportRepository;
    private final SettingService settingService;
    private final ReportShareTargets shareTargets;

    /** 자기 것, 범위에 열린 것, 나를 지정해 연 것. 운영자는 범위 전체. */
    @Transactional(readOnly = true)
    public Optional<Report> readable(Long reportId, String userId, boolean operator) {
        return readable(reportId, userId, operator, null);
    }

    /** {@code seatUniverseId} 가 null 이 아니면 그 Universe 로 선다 — 게이트를 이미 지난 소유자 자리용이다. */
    @Transactional(readOnly = true)
    public Optional<Report> readable(Long reportId, String userId, boolean operator, Long seatUniverseId) {
        final Long universeId = seatUniverseId != null ? seatUniverseId : settingService.universeIdOf(userId);
        if (universeId == null || reportId == null) {
            return Optional.empty();
        }
        if (operator) {
            return reportRepository.findByReportIdAndUniverseId(reportId, universeId);
        }
        return reportRepository.findVisibleToUser(
                        reportId, universeId, userId, ReportVisibility.UNIVERSE.name())
                .or(() -> reportRepository.findByReportIdAndUniverseId(reportId, universeId)
                        .filter(r -> r.resolveVisibility() == ReportVisibility.USERS)
                        .filter(r -> shareTargets.read(r.getReportId()).contains(userId)));
    }

    @Transactional(readOnly = true)
    public Report requireReadable(Long reportId, String userId, boolean operator, Long seatUniverseId) {
        return readable(reportId, userId, operator, seatUniverseId).orElseThrow(notFound());
    }

    @Transactional(readOnly = true)
    public Report requireReadable(Long reportId, String userId, boolean operator) {
        return requireReadable(reportId, userId, operator, null);
    }

    /**
     * 고칠 수 있는 하나. <b>공유된 남의 보고서는 여기 없다</b> — 공유는 읽는 폭만 넓히므로, 운영자가
     * 아닌 사람에게는 자기 것뿐이다.
     */
    @Transactional(readOnly = true)
    public Optional<Report> writable(Long reportId, String userId, boolean operator) {
        return writable(reportId, userId, operator, null);
    }

    /** {@code seatUniverseId} 가 null 이 아니면 그 Universe 로 선다 — 게이트를 이미 지난 소유자 자리용이다. */
    @Transactional(readOnly = true)
    public Optional<Report> writable(Long reportId, String userId, boolean operator, Long seatUniverseId) {
        final Long universeId = seatUniverseId != null ? seatUniverseId : settingService.universeIdOf(userId);
        if (universeId == null || reportId == null) {
            return Optional.empty();
        }
        if (operator) {
            return reportRepository.findByReportIdAndUniverseId(reportId, universeId);
        }
        return reportRepository.findByReportIdAndUserIdAndUniverseId(reportId, userId, universeId);
    }

    @Transactional(readOnly = true)
    public Report requireWritable(Long reportId, String userId, boolean operator, Long seatUniverseId) {
        return writable(reportId, userId, operator, seatUniverseId).orElseThrow(notFound());
    }

    @Transactional(readOnly = true)
    public Report requireWritable(Long reportId, String userId, boolean operator) {
        return requireWritable(reportId, userId, operator, null);
    }

    /**
     * {@link #readable} 의 목록 형제. 운영자에게는 범위 전체가 오므로 <b>남의 개인 보고서가
     * 함께 온다</b> — 호출자가 소유자를 화면에 적어야 공용과 구별된다.
     */
    @Transactional(readOnly = true)
    public List<Report> listReadable(String userId, boolean operator) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) {
            return List.of();
        }
        if (operator) {
            // 소유자 조회와 같은 최신순으로 맞춘다 — 범위 조회에는 정렬이 없어서, 안 맞추면 목록의
            // 자리가 역할에 따라 달라진다(같은 화면이 사람마다 다른 순서로 선다).
            return reportRepository.findByUniverseId(universeId).stream()
                    .sorted(Comparator.comparing(Report::getCreatedAt,
                            Comparator.nullsLast(Comparator.reverseOrder())))
                    .toList();
        }
        List<Report> visible = new ArrayList<>(reportRepository.findVisibleToUser(
                universeId, userId, ReportVisibility.UNIVERSE.name()));
        List<Report> targeted = reportRepository.findByUniverseIdAndVisibilityAndUserIdNot(
                universeId, ReportVisibility.USERS.name(), userId);
        if (targeted.isEmpty()) {
            return visible;
        }
        Map<Long, List<String>> targets = shareTargets.readAll(
                targeted.stream().map(Report::getReportId).toList());
        targeted.stream()
                .filter(r -> targets.getOrDefault(r.getReportId(), List.of()).contains(userId))
                .forEach(visible::add);
        // 두 갈래를 이어 붙였으니 쿼리가 준 최신순을 다시 세운다.
        visible.sort(Comparator.comparing(Report::getCreatedAt,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return visible;
    }

    /**
     * {@link #writable} 의 목록 형제 — 고칠 수 있는 것만. 운영자에게는 소유자별로 묶여서 온다.
     *
     * <p>고르는 자리가 <b>쓰기로 이어질 때</b> 쓴다(자동 갱신 설정 목록). 읽기만 하는 목록은
     * {@link #listReadable} 이다 — 둘을 바꿔 쓰면 고를 수는 있는데 저장에서 거절되는 줄이 선다.
     */
    @Transactional(readOnly = true)
    public List<Report> listWritable(String userId, boolean operator) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) {
            return List.of();
        }
        if (!operator) {
            return reportRepository.findByUserIdAndUniverseIdOrderByCreatedAtDesc(userId, universeId);
        }
        return reportRepository.findByUniverseId(universeId).stream()
                .sorted(Comparator.comparing(Report::getUserId)
                        .thenComparing(Comparator.comparing(Report::getReportId).reversed()))
                .toList();
    }

    /**
     * 이 사람이 고칠 수 있나. 목록 행마다 묻는 자리라 조회 없이 답한다 — 목록은 이미 게이트를
     * 지나왔으므로 남은 질문은 소유와 역할뿐이다.
     */
    public boolean canWrite(Report report, String userId, boolean operator) {
        return report != null && (operator || report.getUserId().equals(userId));
    }

    private static Supplier<BusinessException> notFound() {
        return () -> new BusinessException(ExceptionMessage.NOT_FOUND);
    }
}
