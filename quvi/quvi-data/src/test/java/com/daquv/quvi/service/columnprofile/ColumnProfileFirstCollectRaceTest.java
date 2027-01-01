package com.daquv.quvi.service.columnprofile;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * Purpose: incident — 2026-11 같은 column 의 첫 Collect 를 둘이 동시에 누르면 늦은 쪽이 profile 의 unique 키에 걸려 500 이 났다.
 * 진 쪽은 이긴 쪽이 만든 profile 을 받아 이어 가야 한다 — 자동 수집 pass 와 사람이 같은 profile 을 처음 만들 때도 같은 자리다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 경합에 진 쪽의 unique 위반은 자기 트랜잭션에서 커밋을 시도해야 재현된다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class ColumnProfileFirstCollectRaceTest extends BaseIntegrationTest {

    private static final String OPERATOR = "operator1";
    private static final Location LOCATION = Location.of(7L, null, "sales", "orders", "status");

    @Autowired private ColumnProfileStore store;
    @Autowired private ColumnProfileRepository profileRepository;
    @Autowired private ColumnProfileValueRepository valueRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseService universeService;
    @Autowired private TransactionTemplate transaction;

    private Long universeId;

    @BeforeEach
    void makeUniverse() {
        universeId = universeRepository.save(Universe.builder().name("first-collect-race").build()).getUniverseId();
    }

    @AfterEach
    void removeProfiles() {
        profileRepository.findByUniverseId(universeId).forEach(p -> store.drop(p.getId()));
        universeRepository.deleteById(universeId);
    }

    @Test
    void theLaterFirstCollect_takesTheProfileTheEarlierOneMade() {
        // 다른 요청이 먼저 만들어 커밋했다.
        ColumnProfile earlier = store.ensure(universeId, LOCATION, OPERATOR);

        // 늦은 요청은 그 커밋 전에 읽어 profile 이 없다고 본 채로 만들러 간다.
        ColumnProfileRepository staleRead = mock(ColumnProfileRepository.class, delegatesTo(profileRepository));
        String key = ColumnProfileTargets.profileKey(LOCATION, OPERATOR);
        doAnswer(invocation -> Optional.empty())
                .doAnswer(delegatesTo(profileRepository))
                .when(staleRead).findByUniverseIdAndProfileKey(universeId, key);
        ColumnProfileStore later = new ColumnProfileStore(staleRead, valueRepository, universeService, transaction);

        ColumnProfile taken = later.ensure(universeId, LOCATION, OPERATOR);

        assertThat(taken.getId()).isEqualTo(earlier.getId());
        assertThat(profileRepository.findByUniverseId(universeId)).hasSize(1);
    }
}
