package com.daquv.quvi.service.universe;

import com.daquv.quvi.service.SettingService;

import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.UsersVersionItems;
import com.daquv.quvi.service.checkpoint.VersionItem;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.service.sl.SlVersionService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * Universe 를 세우고(조립) 누가 어느 Universe 에 설지 배정한다 — <b>범위 자체를 다루는 연산</b>이다.
 * 조립은 System Admin 전용이고, 배정은 사람을 세울 수 있는 사람이 한다({@link #assign}).
 *
 * <p><b>게이트가 컨트롤러가 아니라 여기 있다.</b> 이 연산에 닿는 채널이 이미 셋이고(HTTP·TUI·계정
 * 생성) 늘어난다 — 채널마다 게이트를 다시 세우면 다음 채널 하나가 조용히 빠진다. 반대로 범위
 * <i>안의 내용물</i>에는 System Admin 특권이 없다({@link UniverseScopeGuard}): System Admin 이 남의 범위를 편집하는
 * 방법은 게이트를 뛰어넘는 것이 아니라 자기 자신을 그 범위에 {@link #assign 배정}한 뒤 편집하는 것이다.
 *
 * <p>{@link UniverseService} 와 나뉜 이유는 의존 방향이다 — 생성이 active main 을 함께 만들어야 하는데
 * SL 쪽이 {@code UniverseService} 를 먹으므로 여기서 거꾸로 물면 순환이 된다.
 */
@Service
@RequiredArgsConstructor
public class UniverseCrudService {

    private final UniverseRepository universeRepository;
    private final UniverseService universeService;
    private final SlVersionService slVersionService;
    private final SettingService settingService;
    private final DbSourceRepository dbConnectionRepository;
    private final UniverseSourceRepository universeSourceRepository;
    private final ObjectProvider<SeedLoader> seedLoader;
    private final UniverseScopeGuard scopeGuard;
    private final CheckpointVersionService versions;
    private final UserRepository userRepository;
    private final EntityManager entityManager;

    /**
     * 소스를 골라 Universe 를 세운다 — <b>조립이 곧 생성이다.</b> Universe → binding → active main 순서가
     * 계약이다: main 이 자기 anchor 를 binding 에서 읽으므로 뒤집으면 NOT NULL 위반으로 커밋이 터진다.
     *
     * <p>DB 소스는 <b>하나 이상</b>이어야 한다. 0 개면 질의가 갈 곳이 없고, 여럿이면 그 Universe 의
     * 문장들은 참조 semantic table 이 지목한 소스로 각각 나간다 — "이 Universe 의 DB 소스" 라는 단수형 질문은
     * 그때 답이 없고, 그래서 저작이 semantic table 마다 소스를 지목한다.
     */
    @Transactional
    public Universe create(String name, List<Long> dbConnectionIds) {
        scopeGuard.requireSystemAdmin();
        return assemble(name, dbConnectionIds);
    }

    /**
     * 아직 <b>아무 범위도 배정받지 못한</b> 사람이 자기 첫 범위를 세우고 그 자리에 선다 — 조립과
     * 배정이 한 번에 일어난다.
     *
     * <p>게이트가 역할이 아니라 "이 사람이 설 자리가 아직 없는가" 하나인 것이 이 메서드의 전부다.
     * 그래서 {@link #create}·{@link #assign} 의 역할 규칙이 느슨해진 것이 아니다: 범위를
     * <b>바꾸는</b> 일은 여전히 운영자의 것이고, 여기서 할 수 있는 것은 <b>없던 것을 처음 만드는</b>
     * 일뿐이다. 이미 선 사람이 다시 부르면 거절된다.
     *
     * <p>함정: 판정은 기본 범위까지 메우는 {@code universeIdOf} 여야 한다 — 배포가 기본 범위를
     * 정했다는 것은 "배정 공백은 정상 상태다" 라는 선언이므로 그 배포에서는 아무도 첫 조립을
     * 하지 않는 것이 맞다. {@code assignedUniverseIdOf} 로 재면 그 배포의 전 사용자가 운영자가
     * 세워 둔 범위를 두고 각자 자기 범위를 만들어 나간다.
     *
     * <p>배정을 {@link #assign} 대신 직접 부르는 이유는 그쪽이 사람을 세울 수 있는 역할을 요구하기 때문이고, 그쪽이
     * 재는 것(범위 실재·해체 여부·소스 활성)은 여기서 자동으로 참이다 — 방금 만든 범위이고 방금
     * 만든 ACTIVE 소스 하나만 들었다.
     */
    @Transactional
    public Universe createForFirstUser(String userId, String name, List<Long> dbConnectionIds) {
        // 판정 전에 사용자 행을 잠근다 — 판정은 읽기이고 배정은 그 행 쓰기라, 잠금 없이는 같은 사람의 두 첫 조립(설치
        // 단계 이중 제출)이 서로를 못 본 채 둘 다 통과한다. 뒤의 배정이 앞의 것을 덮어 아무도 서지 않는 Universe 와
        // 아무도 안 쓰는 소스가 남는다. 잠그면 뒤의 것은 앞의 배정을 보고 거절된다.
        // 함정: 잠금 조회로 바꾸지 말 것 — 설치 흐름은 같은 트랜잭션에서 이 사용자를 이미 읽어 두었다(assignInternal 과 같은 이유).
        userRepository.findLive(userId)
                .ifPresent(user -> entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE));
        if (settingService.universeIdOf(userId) != null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이미 Universe 에 속해 있습니다 — Universe 를 옮기는 것은 운영자의 일입니다.");
        }
        Universe universe = assemble(name, dbConnectionIds);
        settingService.assignUniverse(userId, universe.getUniverseId());
        return universe;
    }

    /** 조립 본체. 게이트는 호출부가 각자 건다 — 두 진입의 Access Rule 이 다르기 때문이다. */
    private Universe assemble(String name, List<Long> dbConnectionIds) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Universe 이름을 비울 수 없습니다.");
        }
        List<Long> dbIds = dbConnectionIds == null ? List.of() : dbConnectionIds.stream().distinct().toList();
        if (dbIds.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "DB Source 를 하나 이상 골라야 합니다.");
        }

        Universe universe = universeRepository.save(Universe.builder().name(trimmed).build());
        Long universeId = universe.getUniverseId();

        // binding 은 소스 id 만 든다. 소스 실재는 여기서 확인한다 — 삽입 시 부모 실재 검증은 app 책임.
        for (Long dbConnectionId : dbIds) {
            if (dbConnectionRepository.findById(dbConnectionId).isEmpty()) {
                throw new BusinessException(ExceptionMessage.NOT_FOUND,
                        "DbSource 를 찾을 수 없습니다: " + dbConnectionId);
            }
            universeService.bindDbSource(universeId, dbConnectionId);
        }
        LayerVersion initial = slVersionService.createVersionForUniverse(universeId, "Initial version");
        // 갓 만든 Universe 의 첫 커밋에 표준 context 를 채운다 — 안 채우면 그 Universe 는 prompt 0 건으로
        // 태어나 첫 질의가 "프롬프트가 설정되지 않았습니다: sql_agent" 로 죽는다(2026-08-27).
        seedLoader.ifAvailable(loader -> loader.seedInto(initial.getVersionId()));
        versions.record(universeItem(universeId, trimmed), null, VersionState.of("name", trimmed, "dbSourceIds", dbIds));
        return universe;
    }

    /** Resources Version 의 Universe 항목 — 조립·이름·해체만 남는다. 묶은 source 는 조립 뒤 바뀌지 않는다. */
    public static VersionItem universeItem(Long universeId, String name) {
        return VersionItem.of(VersionItemKind.UNIVERSE, "universe:" + universeId, name, universeId);
    }

    /**
     * 사람이 읽는 라벨을 고친다. 소스 집합도 anchor 도 안 건드린다 — 이름은 범위의 정체가 아니다.
     *
     * <p><b>System Admin 전용이 아니다.</b> System Admin 은 어느 Universe 의 이름이든 고치고(이름은 그 Universe 자체의
     * 것이다), Universe Admin 은 자기가 선 Universe 만 고친다. 그 밖의 사람은 자기 Universe 라도 못 고친다. 해체 중인
     * Universe 는 두 길 모두에서 거절된다 — 앞의 사람은 아래에서 직접 재고, 뒤의 사람은 {@code requireUniverse} 가 함께 잰다.
     *
     * <p>게이트가 여기 있는 이유는 {@link #create}·{@link #assign} 과 같다: 채널마다 게이트를 다시 세우게 두면 언젠가
     * 하나가 빠진다. 역할 판정도 HTTP 매처에 맡기지 않는다 — 설치 흐름의 좌표 수정은 매처가 없는 문으로 들어와 이것을
     * 부른다. {@code UniverseService} 가 아니라 여기 있는 이유는 의존 방향이다 — 게이트가 {@code UniverseService} 를
     * 먹으므로 거기 두면 순환이 된다.
     */
    @Transactional
    public Universe rename(Long universeId, String name) {
        // 이름은 범위 자체의 것이라 범위 자체를 다루는 System Admin 은 어느 범위의 이름이든 고친다. 그 밖에는 Universe Admin 이
        // 자기 범위만.
        boolean anyUniverse = AuthContext.hasRole(QuviRole.SYSTEM_ADMIN);
        if (!anyUniverse) {
            if (!AuthContext.hasRole(QuviRole.UNIVERSE_ADMIN)) {
                throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                        "Universe 이름은 그 Universe 의 Universe Admin 이나 System Admin 이 고칩니다.");
            }
            scopeGuard.requireUniverse(universeId);
        }
        Universe universe = universeRepository.findById(universeId)
                .orElseThrow(() -> UniverseService.notFound(universeId));
        if (anyUniverse && universe.isDeleting()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "해체 중인 Universe 입니다: " + universeId);
        }
        String before = universe.getName();
        universe.rename(name);
        Universe saved = universeRepository.save(universe);
        List<Long> sources = universeSourceRepository.findByUniverseId(universeId).stream()
                .map(UniverseSource::getSourceId).toList();
        versions.record(universeItem(universeId, saved.getName()), VersionState.of("name", before, "dbSourceIds", sources),
                VersionState.of("name", saved.getName(), "dbSourceIds", sources));
        return saved;
    }

    /**
     * 이 사용자가 설 Universe 를 정한다 — <b>배정하는 쪽(운영자)과 받는 쪽(targetUserId)이 갈린다.</b>
     * 예전 이름 {@code select} 는 그 둘이 늘 같은 사람이라는 전제를 담고 있었는데, 범위를 정하는 일과
     * 그 범위에서 일하는 일은 서로 다른 사람의 일이다.
     *
     * <p><b>배정하는 쪽의 게이트는 두 단계다</b> — System Admin·Access Admin 은 어느 범위로든, Universe Admin 은
     * 자기가 선 범위로만 세운다. 조립·해체와 달리 System Admin 전용이 아닌 이유는 규모다: 배포 하나에 범위가
     * 여럿 생기면 사람을 자리에 세우는 일이 한 사람에게 전부 몰린다. 반대로 범위를 <i>만들고
     * 없애는</i> 일은 그 배포의 데이터 경계를 바꾸는 것이라 여전히 System Admin 의 것이다.
     *
     * <p>System Admin 은 자기 자신을 대상으로 불러 <b>갈아탄다</b> — 남의 범위 내용물을 편집하는 유일한 길이다.
     * Access Admin 은 자기 자신을 남의 범위로 옮기지 못한다.
     *
     * <p>비활성 DbSource 를 든 Universe 는 거절한다 — 배정되는 순간부터 질의가 그 DbSource 로
     * 가는데 그 DbSource 는 질의를 처리하지 않는다. 해체 중인 Universe 도 거절한다: 배정은 그
     * 사용자를 지워지는 중인 자리에 세우고, 그 자리는 곧 사라진다.
     *
     * @param targetUserId 범위를 받을 사용자
     */
    @Transactional
    public void assign(String targetUserId, Long universeId) {
        scopeGuard.requireAssigner(universeId, targetUserId);
        Map<String, Object> before = userRepository.findLive(targetUserId)
                .map(UsersVersionItems::accountState).orElse(null);
        assignInternal(targetUserId, universeId);
        // 사람이 고른 배정만 여기 온다 — 조건 배정은 게이트 없는 경로라 남지 않는다.
        userRepository.findLive(targetUserId).ifPresent(after -> versions.record(
                UsersVersionItems.account(targetUserId), before, UsersVersionItems.accountState(after)));
    }

    /**
     * 배정 본체 — <b>게이트가 없다.</b> 게이트를 물을 행위자가 없는 경로만 쓴다. 지금은 하나다:
     * <ul>
     *   <li>Assignment Condition 재판정({@code UniverseAssignmentService#reassign}) — 자리를 정한 것은 조건을
     *       쓴 운영자이고 그 결정은 저장 시점에 이미 게이트를 통과했다.
     * </ul>
     *
     * <p>⛔ 새 호출자를 여기 붙이지 말 것 — 행위자가 있는 경로는 {@link #assign} 으로 간다. 게이트
     * 없는 진입이 늘면 어느 것이 게이트를 지났는지 세어 볼 곳이 없어진다. 늘릴 때는 위 목록에 함께 적는다.
     */
    @Transactional
    public void assignInternal(String targetUserId, Long universeId) {
        Universe universe = universeRepository.findById(universeId)
                .orElseThrow(() -> UniverseService.notFound(universeId));
        // 해체 표시와 같은 행을 잠근다 — 배정은 사용자 행만, 표시는 Universe 행만 쓰므로 잠금 없이는 둘이 서로를
        // 못 본 채 함께 커밋해, 곧 사라질 Universe 에 사람이 선다. 잠그면 이 배정은 표시를 보거나 해체의 거절
        // 판정에 세어진다.
        // 함정: 잠금 조회로 바꾸지 말 것 — 같은 트랜잭션이 이미 읽어 둔 Universe 는
        // 영속성 컨텍스트에서 그대로 돌아와 표시가 옛 값으로 보인다. refresh 는 잠그면서 다시 읽는다.
        entityManager.refresh(universe, LockModeType.PESSIMISTIC_WRITE);
        requireAssignable(universe);
        settingService.assignUniverse(targetUserId, universeId);
    }

    private void requireAssignable(Universe universe) {
        if (universe.isDeleting()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "해체 중인 Universe 입니다: " + universe.getUniverseId());
        }
        requireActiveDbSources(universe.getUniverseId());
    }

    /**
     * 이 Universe 의 DbSource 가 전부 활성인가 — 아니면 아무도 배정받지 못한다. Signup Code 발행도 이것을 묻는다:
     * 묻지 않으면 그 코드로 하는 가입이 양식을 다 채운 뒤 배정에서 전부 거절된다.
     */
    public void requireActiveDbSources(Long universeId) {
        // 소스가 여럿이면 <b>전부</b> 살아 있어야 한다 — 하나라도 죽어 있으면 그 소스를 짚는 문장만
        // 실패하는데, 그 실패는 질의 도중에야 보인다.
        for (Long connectionId : universeService.dbSourceIdsOf(universeId)) {
            // 행이 없는 binding 도 거절한다 — 통과시키면 배정은 성공하고 첫 질의에서야 NOT_FOUND 로 죽는다.
            DbSource conn = dbConnectionRepository.findById(connectionId)
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                            "DbSource 를 찾을 수 없습니다: " + connectionId));
            if (!conn.isActive()) {
                throw new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE);
            }
        }
    }
}
