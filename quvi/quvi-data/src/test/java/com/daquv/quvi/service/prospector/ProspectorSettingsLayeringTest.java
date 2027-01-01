package com.daquv.quvi.service.prospector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Mode;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Overlay;
import com.daquv.quvi.dto.prospector.ProspectorSettings.ReadScope;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Resolved;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Schedule;
import com.daquv.quvi.dto.prospector.ProspectorSettings.UniverseDefault;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ProspectorWatermarkRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.user.UserRoleService;

/**
 * Purpose: invariant — <b>한 사람의 turn 은 Universe 기본값 위에 그 사람이 채운 항목만 얹은 값으로 읽힌다.</b> 채운 항목만
 * 덮고, 끄기는 그 사람의 turn 만 끄며, 기본값이 꺼졌으면 항목과 무관하게 꺼진다. 모델은 기본값이 연 목록 밖에서 고를 수 없다.
 * Universe Admin 역할이 없는 사람의 항목은 남아 있어도 걸리지 않는다.
 *
 * Rule: UNI-I10, UNI-I17
 */
class ProspectorSettingsLayeringTest {

    private static final UniverseDefault ON = new UniverseDefault(true,
            EnumSet.of(ReadScope.SIGNALLED, ReadScope.VOC), Schedule.NIGHTLY, null, List.of("model-b"),
            EnumSet.allOf(Suggestion.Kind.class), null);

    @Test
    void onlyFilledItemsOverride() {
        Overlay mine = new Overlay(null, EnumSet.of(ReadScope.ALL), null, null, null);

        Resolved r = ProspectorSettingsService.layer(ON, mine);

        assertThat(r.on()).isTrue();
        assertThat(r.scope()).containsExactly(ReadScope.ALL);
        assertThat(r.schedule()).isEqualTo(Schedule.NIGHTLY);
        assertThat(r.kinds()).isEqualTo(ON.kinds());
        assertThat(r.modelName()).isNull();
    }

    @Test
    void offInTheOverlayTurnsOffOnlyThatPerson() {
        assertThat(ProspectorSettingsService.layer(ON, new Overlay(true, null, null, null, null)).on()).isFalse();
        assertThat(ProspectorSettingsService.layer(ON, Overlay.EMPTY).on()).isTrue();
    }

    @Test
    void aDefaultThatIsOffWinsOverEveryOverlay() {
        UniverseDefault off = new UniverseDefault(false, ON.scope(), ON.schedule(), null, List.of(), ON.kinds(), null);

        assertThat(ProspectorSettingsService.layer(off,
                new Overlay(false, EnumSet.of(ReadScope.ALL), null, null, null)).on()).isFalse();
    }

    @Test
    void aModelOutsideTheOpenedListDoesNotApply() {
        assertThat(ProspectorSettingsService.layer(ON, new Overlay(null, null, null, "model-b", null)).modelName())
                .isEqualTo("model-b");
        assertThat(ProspectorSettingsService.layer(ON, new Overlay(null, null, null, "model-x", null)).modelName())
                .isNull();
    }

    @Test
    void savingAModelOutsideTheOpenedListIsRefused() {
        TextStoreService textStore = mock(TextStoreService.class);
        ProspectorSettingsService service = new ProspectorSettingsService(textStore, mock(UserRepository.class),
                mock(UserRoleService.class), mock(UniverseRepository.class),
                defaults("{\"enabled\":true,\"modelChoices\":[\"model-b\"]}"), mock(ProspectorWatermarkRepository.class));

        assertThatThrownBy(() -> service.saveOverlay("admin-1", 7L, new Overlay(null, null, null, "model-x", null)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void anOverlayOfSomeoneWithoutTheUniverseAdminRoleIsIgnored() {
        TextStoreService textStore = mock(TextStoreService.class);
        UserRepository users = mock(UserRepository.class);
        User asker = UserFixtures.createUser("asker");
        User admin = UserFixtures.createUser("admin");
        asker.replaceProspectorOverlay("{\"off\":true}");
        admin.replaceProspectorOverlay("{\"off\":true}");
        when(users.findLive("asker")).thenReturn(Optional.of(asker));
        when(users.findLive("admin")).thenReturn(Optional.of(admin));
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.rolesOf(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            return "admin".equals(u.getUserId()) ? Set.of(QuviRole.UNIVERSE_ADMIN) : Set.of();
        });
        ProspectorSettingsService service = new ProspectorSettingsService(textStore, users, roles,
                mock(UniverseRepository.class), UniverseConfigRows.inMemory(new HashMap<>()),
                mock(ProspectorWatermarkRepository.class));

        assertThat(service.resolve("asker", ON).on()).as("the role-less asker's leftover overlay").isTrue();
        assertThat(service.resolve("admin", ON).on()).as("the Universe Admin's own overlay").isFalse();
    }

    // 빈 칸은 모든 Universe 가 함께 쓰는 기본값의 Set 으로 채워진다 — 한 사람의 값에서 고칠 수 있으면 다른 Universe 의 기본값까지 바뀐다.
    @Test
    void aFilledInDefaultCannotBeChangedThroughOnePersonsValue() {
        TextStoreService textStore = mock(TextStoreService.class);
        ProspectorSettingsService service = new ProspectorSettingsService(textStore, mock(UserRepository.class),
                mock(UserRoleService.class), mock(UniverseRepository.class), defaults("{\"enabled\":true}"),
                mock(ProspectorWatermarkRepository.class));

        Resolved r = ProspectorSettingsService.layer(service.readDefault(7L), Overlay.EMPTY);

        assertThatThrownBy(() -> r.scope().remove(ReadScope.VOC)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> r.kinds().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(UniverseDefault.OFF.scope()).containsExactly(ReadScope.SIGNALLED, ReadScope.VOC);
        assertThat(UniverseDefault.OFF.kinds()).containsExactlyElementsOf(EnumSet.allOf(Suggestion.Kind.class));
    }

    @Test
    void allTurnsStandsAlone() {
        assertThatThrownBy(() -> ProspectorSettingsService.requireScope(EnumSet.of(ReadScope.ALL, ReadScope.VOC)))
                .isInstanceOf(BusinessException.class);
        assertThat(ProspectorSettingsService.requireSchedule(new Schedule(Mode.AT_TIME, "06:30")).at())
                .isEqualTo("06:30");
        assertThatThrownBy(() -> ProspectorSettingsService.requireSchedule(new Schedule(Mode.AT_TIME, "25:00")))
                .isInstanceOf(BusinessException.class);
    }

    private static UniverseConfigRepository defaults(String json) {
        Map<Long, UniverseConfig> rows = new HashMap<>();
        rows.put(7L, UniverseConfig.builder().universeId(7L).prospectorEnabled(true).prospectorSettings(json).build());
        return UniverseConfigRows.inMemory(rows);
    }
}
