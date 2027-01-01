package com.daquv.quvi.service.sql.mask;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 관리 화면 묶음에서의 판정. 예외가 없으면 역할의 기본 판정이고, 그 묶음을 여는 역할 중 하나라도
 * 원본이면 원본, 예외가 가림뿐이면 일반 사용자 판정이다. 표를 못 읽으면 여는 사람 모두를 일반 사용자 판정으로 가린다.
 * 영속 기록이 되는 자리에서는 원본 예외가 기본 판정으로 내려가고, 묶음 밖에서는 예외가 없다.
 *
 * Rule: DM-O13
 */
@Isolated("Masking Exception 의 정적 연결을 바꾼다")
class MaskingExceptionResolveTest {

    private static final Set<QuviRole> EDITOR = QuviRole.expand(Set.of(QuviRole.SL_EDITOR));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        MaskingViewer.set(null);
    }

    @Test
    void noExceptionMeansTheRoleDefault() {
        MaskingExceptionService.Table none = table(Map.of());
        assertThat(MaskingExceptionService.resolve(none, AdminScreenGroup.CONSOLE, UserFixtures.OPERATOR_ROLES))
                .isEqualTo(MaskingView.OPERATOR);
        assertThat(MaskingExceptionService.resolve(none, AdminScreenGroup.CONSOLE, EDITOR))
                .isEqualTo(MaskingView.CUSTOMER);
    }

    @Test
    void anyOpeningRoleWithOriginalShowsTheOriginal_maskOnlyMasksEverything() {
        MaskingExceptionService.Table t = table(Map.of(AdminScreenGroup.CONSOLE,
                Map.of(QuviRole.SYSTEM_ADMIN, MaskingExceptionService.Choice.MASK,
                        QuviRole.SL_EDITOR, MaskingExceptionService.Choice.ORIGINAL)));
        Set<QuviRole> both = EnumSet.copyOf(EDITOR);
        both.add(QuviRole.SYSTEM_ADMIN);

        assertThat(MaskingExceptionService.resolve(t, AdminScreenGroup.CONSOLE, EDITOR)).isEqualTo(MaskingView.ORIGINAL);
        assertThat(MaskingExceptionService.resolve(t, AdminScreenGroup.CONSOLE, both)).isEqualTo(MaskingView.ORIGINAL);
        assertThat(MaskingExceptionService.resolve(t, AdminScreenGroup.CONSOLE, Set.of(QuviRole.SYSTEM_ADMIN)))
                .isEqualTo(MaskingView.CUSTOMER);
        // 다른 묶음의 예외는 이 묶음에 닿지 않는다.
        assertThat(MaskingExceptionService.resolve(t, AdminScreenGroup.CODE_MAPPING_COLLECTION, EDITOR))
                .isEqualTo(MaskingView.CUSTOMER);
    }

    @Test
    void anUnreadableTableMasksEveryOpenerAsACustomer() {
        assertThat(MaskingExceptionService.resolve(MaskingExceptionService.Table.UNREADABLE,
                AdminScreenGroup.CONSOLE, UserFixtures.OPERATOR_ROLES)).isEqualTo(MaskingView.CUSTOMER);
    }

    @Test
    void aPersistedPlaceDropsOriginalToTheDefault_andNoGroupMeansNoException() throws Exception {
        UserFixtures.setAuthentication(UserFixtures.createUser("op"), UserFixtures.OPERATOR_ROLES);
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) -> MaskingView.ORIGINAL)) {
            assertThat(MaskingViewer.currentView()).as("묶음 밖").isEqualTo(MaskingView.OPERATOR);
            assertThat(MaskingViewer.within(new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, false),
                    MaskingViewer::currentView)).isEqualTo(MaskingView.ORIGINAL);
            assertThat(MaskingViewer.within(new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, true),
                    MaskingViewer::currentView)).as("영속되는 자리").isEqualTo(MaskingView.OPERATOR);
        }
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) -> MaskingView.CUSTOMER)) {
            assertThat(MaskingViewer.within(new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, true),
                    MaskingViewer::currentIsOperator)).as("가림은 영속되는 자리에도 걸린다").isFalse();
        }
    }

    @Test
    void saveRefusesARoleThatDoesNotOpenTheGroup() {
        Map<Long, UniverseConfig> rows = new HashMap<>();
        UniverseConfigRepository configs = UniverseConfigRows.inMemory(rows);
        MaskingExceptionService service = new MaskingExceptionService(configs, mock(SettingService.class));

        assertThatThrownBy(() -> service.save(1L, Map.of("CODE_MAPPING_COLLECTION", Map.of("AUDITOR", "ORIGINAL"))))
                .isInstanceOf(BusinessException.class);
        assertThat(rows).isEmpty();

        rows.put(1L, UniverseConfig.builder().universeId(1L)
                .maskingException("{\"CONSOLE\":{\"SL_EDITOR\":\"ORIGINAL\"}}").build());
        assertThat(MaskingExceptionService.resolve(service.read(1L), AdminScreenGroup.CONSOLE, EDITOR))
                .isEqualTo(MaskingView.ORIGINAL);
    }

    private static MaskingExceptionService.Table table(
            Map<AdminScreenGroup, Map<QuviRole, MaskingExceptionService.Choice>> cells) {
        return new MaskingExceptionService.Table(cells, false);
    }
}
