package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.auth.License;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 표면의 instructions 는 그 연결이 앉은 계정·역할·Universe 를 적는다. 받은 Semantic Layer 단계는
 * 펼친 사다리가 아니라 그 단계 하나로, 역할도 Universe 도 없으면 없다고 적는다. System Admin 에게는 이 배포의 License —
 * 배포처 이름·기한·설명·id — 를 함께 적고 기한이 다가오면 남은 날과 할 일을 더한다. 다른 역할에게는 적지 않는다.
 *
 * Rule: MSF-IC4
 */
class McpInstructionsNameTheAccountTest {

    private final UserRoleService roles = mock(UserRoleService.class);
    private final SettingService settings = mock(SettingService.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final DeploymentLicense license = mock(DeploymentLicense.class);
    private final McpCustomContext context = new McpCustomContext(mock(AgentCustomContextResolver.class), settings,
            mock(ContextVersionResolver.class), roles, universes, license,
            mock(SlVersionService.class));

    @Test
    void bothSurfacesNameTheAccountItsRolesAndItsUniverse() {
        when(roles.rolesOfUserId("user1")).thenReturn(QuviRole.expand(
                Set.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_APPROVER)));
        when(settings.universeIdOf("user1")).thenReturn(7L);
        when(universes.nameOf(7L)).thenReturn("Acme Sales");

        for (McpSurface surface : List.of(McpSurface.DATA, McpSurface.ONE)) {
            String instructions = context.instructionsOf(surface, "user1");

            assertThat(instructions).startsWith(McpServer.instructionsOf(surface))
                    .contains("account `user1`")
                    .contains("roles: Universe Admin, Semantic Layer Approver;")
                    .contains("Universe: Acme Sales (id 7)")
                    .doesNotContain("Semantic Layer Editor");
        }
    }

    @Test
    void noRoleAndNoUniverseAreSaidOutright() {
        when(roles.rolesOfUserId("user2")).thenReturn(Set.of());
        when(settings.universeIdOf("user2")).thenReturn(null);

        assertThat(context.instructionsOf(McpSurface.DATA, "user2"))
                .contains("account `user2` — roles: none; Universe: none assigned.");
    }

    @Test
    void onlyASystemAdminReadsTheLicense() {
        License acme = new License("id-1", "Acme HQ production", LocalDate.of(2027, 12, 31),
                "2026-12-17T03:00:00+00:00", "renewal");
        when(license.license()).thenReturn(Optional.of(acme));
        when(license.daysLeft()).thenReturn(Optional.of(200L));
        when(roles.rolesOfUserId("admin")).thenReturn(Set.of(QuviRole.SYSTEM_ADMIN));
        when(roles.rolesOfUserId("user1")).thenReturn(Set.of(QuviRole.UNIVERSE_ADMIN));

        assertThat(context.instructionsOf(McpSurface.ONE, "admin"))
                .contains("deployment `Acme HQ production`, valid through 2027-12-31; note: renewal; id id-1.")
                .doesNotContain("expires in");
        assertThat(context.instructionsOf(McpSurface.ONE, "user1")).doesNotContain("Server license");
    }

    @Test
    void aSystemAdminIsToldTheDaysLeftOnceTheExpiryIsNear() {
        when(license.license()).thenReturn(Optional.of(new License("id-1", "Acme", LocalDate.of(2027, 12, 31),
                "2026-12-17T03:00:00+00:00", null)));
        when(license.daysLeft()).thenReturn(Optional.of(3L));
        when(roles.rolesOfUserId("admin")).thenReturn(Set.of(QuviRole.SYSTEM_ADMIN));

        assertThat(context.instructionsOf(McpSurface.ONE, "admin"))
                .contains("It expires in 3 days", "ask Daquv for a new license", "QUVI_LICENSE");
    }

    @Test
    void aSystemAdminOnABuildWithoutALicenseIsToldSo() {
        when(roles.rolesOfUserId("admin")).thenReturn(Set.of(QuviRole.SYSTEM_ADMIN));

        assertThat(context.instructionsOf(McpSurface.ONE, "admin")).contains("Server license: none.");
    }
}
