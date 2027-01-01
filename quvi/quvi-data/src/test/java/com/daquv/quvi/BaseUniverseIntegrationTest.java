package com.daquv.quvi;

import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Universe 배선을 가진 통합 테스트. 운영은 DbSource 를 만들 때 부트스트랩이 소스 하나짜리 Universe 를
 * 함께 만드는데, 테스트는 DbSource 를 만들지 않고 id 만 써서 그 배선이 없다. 그러면
 * anchor 를 Universe 로 읽는 경로가 전부 빈 결과를 낸다 — 실패가 아니라 <b>조용한 0건</b>이라
 * 더 나쁘다.
 *
 * <p>여기 없는 DbSource id 를 쓰는 테스트는 {@link #bindSource} 를 직접 부르거나
 * {@link #KNOWN_CONNECTIONS} 에 더한다.
 */
public abstract class BaseUniverseIntegrationTest extends BaseIntegrationTest {

    /** 기존 테스트들이 쓰는 DbSource id 전량. */
    private static final List<Integer> KNOWN_CONNECTIONS = List.of(1, 2, 7, 10, 99, 100, 990501);

    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;

    private final Map<Integer, Long> bindings = new HashMap<>();

    /**
     * 이 테스트가 쓰는 DbSource id. 기본 목록 밖의 id 를 쓰는 테스트는 override 한다 — 안 하면 그
     * DbSource 에 Universe 가 없어 anchor 가 null 로 박히고, {@code WHERE universe_id = NULL} 은
     * 아무것도 못 찾아 <b>실패가 아니라 빈 결과</b>로 나온다.
     */
    protected List<Integer> connectionIdsUnderTest() {
        return KNOWN_CONNECTIONS;
    }

    @BeforeEach
    void bindKnownSources() {
        bindings.clear();
        connectionIdsUnderTest().forEach(this::bindSource);
    }

    /**
     * 자기가 깐 배선을 스스로 걷는다. 롤백하는 테스트에선 없어도 되지만, 롤백을 끈
     * 테스트(@Transactional(NOT_SUPPORTED))는 이 행들을 커밋한 채 끝나 <b>다음 테스트에 남는다</b> —
     * 그러면 뒤에 오는 테스트의 생성 id 가 그 커밋된 행과 부딪친다(같은 in-memory DB 를 공유하는데
     * 시퀀스는 그 행들을 모른다).
     */
    @AfterEach
    void unbindSources() {
        bindings.values().forEach(bindingId ->
                universeSourceRepository.findById(bindingId).ifPresent(binding -> {
                    universeSourceRepository.delete(binding);
                    universeRepository.deleteById(binding.getUniverseId());
                }));
        bindings.clear();
    }

    /** DbSource 하나를 소스 하나짜리 Universe 로 감싸고 그 binding id 를 돌려준다. */
    protected Long bindSource(Integer dbConnectionId) {
        return bindings.computeIfAbsent(dbConnectionId, connectionId ->
                // DB 를 먼저 본다 — 롤백하지 않는 테스트(@Transactional 를 끈 것)에서 @BeforeEach 가
                // 매번 새 binding 을 쌓으면 DbSource 하나가 Universe 여럿을 갖게 되고, 그 순간
                // 되짚기(universeIdForDbConnection)가 지목 불가로 던진다.
                universeSourceRepository
                        .findAllBySourceKindAndSourceId(UniverseSourceKind.DB, connectionId.longValue())
                        .stream().findFirst()
                        .map(UniverseSource::getUniverseSourceId)
                        .orElseGet(() -> {
                            // Universe 를 이름으로 먼저 찾는다 — binding 이 없다고 Universe 도 없는 건
                            // 아니다. 롤백을 끈 테스트(@Transactional(NOT_SUPPORTED))가 Universe 를
                            // 커밋해 두고 binding 만 정리되면 고아 Universe 가 남는데, 그때 새로
                            // 만들면 같은 이름이 둘이 되거나 생성 id 가 커밋된 행과 부딪친다.
                            String name = "test-universe-" + connectionId;
                            Universe universe = universeRepository.findAll().stream()
                                    .filter(u -> name.equals(u.getName()))
                                    .findFirst()
                                    .orElseGet(() -> universeRepository.save(
                                            Universe.builder().name(name).build()));
                            return universeSourceRepository.save(UniverseSource.builder()
                                    .universeId(universe.getUniverseId())
                                    .sourceKind(UniverseSourceKind.DB)
                                    .sourceId(connectionId.longValue())
                                    .build()).getUniverseSourceId();
                        }));
    }

    /** semantic model 의 소스 좌표(binding id). */
    protected Long universeSourceIdFor(Integer dbConnectionId) {
        return bindSource(dbConnectionId);
    }

    /** {@link #universeIdFor(Integer)} 의 Long 판 — 테스트가 DbSource id 를 Long 으로 들고 있는 자리용. */
    protected Long universeIdFor(Long dbConnectionId) {
        return universeIdFor(dbConnectionId.intValue());
    }

    /** 그 DbSource 를 감싼 Universe 의 id — version anchor 축이 쓰는 값. */
    protected Long universeIdFor(Integer dbConnectionId) {
        bindSource(dbConnectionId);
        return universeSourceRepository.findById(bindSource(dbConnectionId))
                .orElseThrow().getUniverseId();
    }
}
