package com.daquv.quvi.service.agent;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.settings.IssuedSecret;
import com.daquv.quvi.agent.tool.settings.SettingApplied;
import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.agent.tool.settings.SettingPlan;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.tool.ConfirmCardApplied;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a secret a confirmation card's save issues reaches the person who pressed, in the press's own
 * response, and nowhere else: not in the tool result the agent reads, not in an Audit Log call, not in any log line. A
 * press with no card to show it on (an MCP person decision, whose result the client's agent reads) issues nothing.
 *
 * Rule: SEC-I9
 */
@Isolated
class IssuedSecretReachesOnlyTheCardTest {

    private static final Long UNIVERSE = 1L;
    private static final Long BRANCH = 7L;
    private static final String PERSON = "user1";
    private static final String ISSUED = "qk_issued-value-the-agent-must-not-see";

    private final SettingService settings = mock(SettingService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final IssuingArea area = new IssuingArea();
    private ConfirmCardApplyService service;
    private Logger root;
    private Level rootLevel;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        EditSettingAreasHandler editSettings = new EditSettingAreasHandler(settings, new SettingAreas(List.of(area)));
        @SuppressWarnings("unchecked")
        ToolDispatcher<AgentState> handler = mock(ToolDispatcher.class);
        when(handler.handles(anyString())).thenReturn(true);
        when(handler.executeOnRequest(any(), any())).thenAnswer(inv -> {
            ToolCall call = inv.getArgument(1);
            return editSettings.execute(inv.getArgument(0), call.getName(), new HashMap<>(call.getArguments()));
        });
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.buildBotToolSurface(any())).thenReturn(new ToolSurface<>(List.of(), handler));
        @SuppressWarnings("unchecked")
        ObjectProvider<ComponentFactory> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(factory);
        when(settings.requireUniverseIdOf(PERSON)).thenReturn(UNIVERSE);
        when(settings.universeIdOf(PERSON)).thenReturn(UNIVERSE);
        SlVersionQueryService versions = mock(SlVersionQueryService.class);
        LayerVersion branch = mock(LayerVersion.class);
        when(branch.getVersionId()).thenReturn(BRANCH);
        when(branch.getUniverseId()).thenReturn(UNIVERSE);
        when(versions.findVersionById(BRANCH)).thenReturn(Optional.of(branch));
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.rolesOfUserId(PERSON)).thenReturn(Set.of(QuviRole.UNIVERSE_ADMIN));
        service = new ConfirmCardApplyService(versions, mock(VersionWriteGuard.class),
                mock(QuviRuntimeConfigurationProvider.class), provider, roles, settings,
                mock(UniverseScopeGuard.class), audit);

        User user = User.builder().userId(PERSON).userPwd("x").userNm(PERSON).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(QuviRole.UNIVERSE_ADMIN));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);

        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        rootLevel = root.getLevel();
        root.setLevel(Level.TRACE);
        logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        root.detachAppender(logs);
        root.setLevel(rootLevel);
        SecurityContextHolder.clearContext();
    }

    @Test
    void theConsolePressCarriesTheValueToThePersonApartFromTheToolResult() throws Exception {
        ConfirmCardApplied applied = service.apply(BRANCH, "EditResources", card(), Map.of(), PERSON);

        assertThat(applied.issued()).extracting(IssuedSecret::value).containsExactly(ISSUED);
        String result = JsonMappers.DEFAULT.writeValueAsString(applied.result());
        assertThat(result).doesNotContain(ISSUED).contains("…-see");
        assertThat(applied.toString()).doesNotContain(ISSUED);
        assertThat(mockingDetails(audit).getInvocations().toString()).doesNotContain(ISSUED);
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).noneMatch(m -> m.contains(ISSUED));
    }

    @Test
    void aPressWhoseResultAClientsAgentReadsIssuesNothing() {
        assertThatThrownBy(() -> service.apply(BRANCH, "EditResources", card(), PERSON))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("shown only to the person on the confirmation card");

        assertThat(area.issued).isZero();
    }

    private static Map<String, Object> card() {
        return Map.of("area", "keys", "op", SettingEdit.ADD, "values", Map.of("name", "Nightly export"));
    }

    // 저장이 비밀 하나를 발급하는 영역 — 발급한 횟수를 센다.
    private static final class IssuingArea implements SettingArea {

        private int issued;

        @Override public String name() { return "keys"; }
        @Override public String summary() { return "Issued keys"; }
        @Override public String screen() { return "Keys screen"; }
        @Override public Set<String> ops() { return Set.of(SettingEdit.ADD); }
        @Override public List<SettingField> fields() { return List.of(SettingField.of("name", "string")); }
        @Override public Object read(SettingScope scope) { return List.of(); }

        @Override
        public SettingPlan plan(SettingScope scope, SettingEdit edit) {
            return SettingPlan.of(edit.text("name"), List.of()).lead(Said.data("Issues a key.")).issues(List.of("key"));
        }

        @Override
        public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
            issued++;
            Map<String, Object> row = new HashMap<>();
            row.put("name", edit.text("name"));
            return new SettingApplied(row, new ArrayList<>(List.of(new IssuedSecret("key", ISSUED, "…-see"))));
        }
    }
}
