package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SlOwnerKind;
import com.daquv.quvi.entity.SlTableOwner;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 같은 테이블의 Semantic Table Owner 를 동시에 저장한 두 사람이 같은 옛 행을 읽고 각자 새 행을 넣어 오너가 두 줄이
 * 됐다. 늦은 쪽은 Universe 를 기다린 뒤에 읽으므로, 기다리는 동안 앞선 쪽이 넣은 행을 보고 지운다.
 */
class SlTableOwnerConcurrentSaveTest {

    private static final Long UNIVERSE = 3L;
    private static final Long SOURCE = 5L;
    private static final String TABLE = "t_orders";

    private final UniverseRepository universeRepository = mock(UniverseRepository.class);
    private final SlTableOwnerRepository ownerRepository = mock(SlTableOwnerRepository.class);
    private final SemanticTablePhysicalTables physicalTables =
            new SemanticTablePhysicalTables(null, mock(UniverseSourceRepository.class),
                    mock(DbSourceRepository.class), null);
    private final SlTableOwnerService service = new SlTableOwnerService(universeRepository, ownerRepository,
            mock(SemanticTableRepository.class), mock(UserRepository.class), mock(UserRoleService.class),
            mock(SettingService.class), mock(UniverseScopeGuard.class), mock(UniverseService.class),
            mock(SlVersionQueryService.class), mock(CheckpointVersionService.class), physicalTables);

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aSaveWaitingOnASimultaneousOneReplacesTheRowsItWroteInsteadOfAddingBesideThem() {
        List<SlTableOwner> stored = new ArrayList<>();
        List<SlTableOwner> deleted = new ArrayList<>();
        when(ownerRepository.findByUniverseIdAndUniverseSourceIdAndTableNameIgnoreCase(UNIVERSE, SOURCE, TABLE))
                .thenAnswer(inv -> new ArrayList<>(stored));
        when(universeRepository.lockForTableOwnerWrite(UNIVERSE)).thenAnswer(inv -> {
            stored.add(row("earlier_owner"));
            return Optional.empty();
        });
        doAnswer(inv -> {
            deleted.addAll(inv.<List<SlTableOwner>>getArgument(0));
            stored.removeAll(inv.<List<SlTableOwner>>getArgument(0));
            return null;
        }).when(ownerRepository).deleteAll(anyList());

        when(universeRepository.existsById(UNIVERSE)).thenReturn(true);

        service.replaceOwners(UNIVERSE, SOURCE, null, null, TABLE, List.of());

        assertThat(deleted).extracting(SlTableOwner::getUserId).containsExactly("earlier_owner");
        assertThat(stored).isEmpty();
    }

    private static SlTableOwner row(String userId) {
        return SlTableOwner.builder().universeId(UNIVERSE).universeSourceId(SOURCE).tableName(TABLE)
                .userId(userId).kind(SlOwnerKind.BUSINESS).createdBy("test").build();
    }
}
