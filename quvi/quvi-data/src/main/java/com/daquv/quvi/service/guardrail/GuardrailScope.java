package com.daquv.quvi.service.guardrail;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 지금 요청한 사람이 Guardrail 의 어느 층을 보고 쓸 수 있는가. 배포 규칙은 System Admin 만 쓰고 모두가 읽는다. Universe 규칙은 그 Universe 의
 * Universe Admin 이상이 쓴다. 이벤트는 System Admin 은 전부, 그 밖에는 자기 Universe 사람의 호출만 본다 — Universe 는 조직이고, 다른
 * 조직의 호출 내용(가려진 미리보기라도)은 그 조직의 것이다.
 */
@Component
@RequiredArgsConstructor
public class GuardrailScope {

    public static final String DEPLOYMENT = "deployment";
    public static final String UNIVERSE = "universe";

    private final SettingService settingService;
    private final UniverseRepository universeRepository;

    /** @param universeId 이 사람이 선 Universe. 없으면 null */
    public record Viewer(boolean deploymentWide, Long universeId) {
        public boolean sees(Long eventUniverseId) {
            return deploymentWide || (universeId != null && universeId.equals(eventUniverseId));
        }
    }

    public Viewer viewer() {
        AuthContext.requireUniverseAdminAccess();
        return new Viewer(AuthContext.hasRole(QuviRole.SYSTEM_ADMIN),
                settingService.universeIdOf(AuthContext.getCurrentUserIdOrNull()));
    }

    /** 화면이 고른 층({@link #DEPLOYMENT}·{@link #UNIVERSE})을 쓸 수 있는지 재고, 그 층의 scope(배포는 null)를 돌려준다. */
    public Long writable(String layer) {
        Viewer viewer = viewer();
        if (DEPLOYMENT.equals(layer)) {
            if (!viewer.deploymentWide()) {
                throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "배포 규칙은 System Admin 만 고칠 수 있습니다.");
            }
            return null;
        }
        if (UNIVERSE.equals(layer)) {
            if (viewer.universeId() == null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "선 Universe 가 없어 Universe 규칙을 둘 수 없습니다.");
            }
            return viewer.universeId();
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT, "층은 deployment 또는 universe 여야 합니다.");
    }

    /** Resources Version 되돌리기 — 항목 키가 가리키는 층을 이 사람이 {@link #writable} 로 쓸 수 있어야 한다. */
    public void requireWriter(Long scope) {
        Viewer viewer = viewer();
        if (scope == null ? !viewer.deploymentWide() : !scope.equals(viewer.universeId())) {
            // 평소 고치기처럼 System Admin 도 선 Universe 의 층만 쓴다 — 되돌리기로 다른 Universe 에 닿지 않게.
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        if (scope == null) return;
        // 해체는 Guardrail 규칙을 먼저 지우고 그 삭제 기록은 뒤에 남긴다 — 그 사이의 되돌리기가 규칙을 되살리지 않게,
        // System Admin 이라도 해체 중이거나 이미 없는 Universe 의 층에는 쓰지 않는다.
        Universe universe = universeRepository.findById(scope)
                .orElseThrow(() -> UniverseService.notFound(scope));
        if (universe.isDeleting()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "해체 중인 Universe 입니다: " + scope);
        }
    }

    /** 이미 해체되어 없는 Universe 는 빠진다 — 그 Universe 의 이벤트는 남는다. */
    public Map<Long, String> universeNames(Collection<Long> universeIds) {
        List<Long> ids = universeIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        return universeRepository.findByUniverseIdIn(ids).stream()
                .collect(Collectors.toMap(Universe::getUniverseId, Universe::getName));
    }

    /** 호출한 사람의 Universe — 그 Universe 의 규칙이 더해지고, 이벤트가 그 Universe 에 붙는다. */
    public Long universeOfActor(String actor) {
        return actor == null || actor.isBlank() ? null : settingService.universeIdOf(actor);
    }
}
