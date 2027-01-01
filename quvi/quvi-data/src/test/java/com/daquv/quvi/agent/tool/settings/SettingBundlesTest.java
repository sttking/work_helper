package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — every setting area stands on exactly one tool pair, its sidebar bundle's: the QuFeed screens on
 * ReadQuFeed/EditQuFeed, the Pipelines on ReadPipelines/EditPipelines, Prospector and Starter Questions on their own
 * pairs, the Context bundle's screens on the screen's own tool (Agent and Context on ListContexts/EditContext, Version
 * on ReadVersions/EditVersions, Eval on ReadEval/EditEval, the Semantic Layer on ListTables/EditTable), the
 * rest on ReadResources/EditResources. An area called on another pair is refused before anything is read or carded,
 * naming the pair that holds it, and a card left under a former pair (EditSettings, or EditResources for an area that
 * moved) is applied by the pair that holds its area now; a former Settings-screen card carrying Version values goes to
 * EditVersions.
 *
 * Rule: UX-C3
 */
class SettingBundlesTest {

    private static final String USER = "user1";
    private static final Set<String> QU_FEED_SCREENS = Set.of("ConversationTrigger", "TriggerLimits", "McpEvent",
            "Notification");
    private static final Map<String, SettingBundle> CONTEXT_SCREENS = Map.ofEntries(
            Map.entry("AgentNodes", SettingBundle.CONTEXT),
            Map.entry("AgentTags", SettingBundle.CONTEXT),
            Map.entry("ToolTuning", SettingBundle.CONTEXT),
            Map.entry("CustomContext", SettingBundle.CONTEXT),
            Map.entry("SemanticContext", SettingBundle.CONTEXT),
            Map.entry("PersonalContext", SettingBundle.CONTEXT),
            Map.entry("MyContext", SettingBundle.CONTEXT),
            Map.entry("EvalProfiles", SettingBundle.EVAL),
            Map.entry("BranchAutoClose", SettingBundle.VERSIONS),
            Map.entry("RejectOutsideSemanticSchema", SettingBundle.VERSIONS),
            Map.entry("DriftWatch", SettingBundle.SEMANTIC_LAYER),
            Map.entry("SemanticLayer", SettingBundle.SEMANTIC_LAYER),
            Map.entry("AnalysisEvidence", SettingBundle.SEMANTIC_LAYER),
            Map.entry("MaskingExceptions", SettingBundle.SEMANTIC_LAYER),
            Map.entry("MaskPolicyFallback", SettingBundle.SEMANTIC_LAYER),
            Map.entry("Prospector", SettingBundle.PROSPECTOR),
            Map.entry("ProspectorOverlay", SettingBundle.PROSPECTOR),
            Map.entry("AnomalyWatchFloor", SettingBundle.PROSPECTOR),
            Map.entry("AnomalyWatchRules", SettingBundle.PROSPECTOR),
            Map.entry("StarterQuestions", SettingBundle.STARTER_QUESTIONS),
            Map.entry("StarterQuestionCandidates", SettingBundle.STARTER_QUESTIONS),
            Map.entry("StarterQuestionDraw", SettingBundle.STARTER_QUESTIONS));

    private final SettingService settings = mock(SettingService.class);
    private final SettingArea trigger = area("triggers", SettingBundle.QU_FEED);
    private final SettingArea dbSources = area("dbSources", SettingBundle.RESOURCES);
    private final SettingArea pipelines = area("pipelines", SettingBundle.PIPELINES);
    private final SettingAreas all = new SettingAreas(List.of(trigger, dbSources, pipelines));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails principal = new QuviUserDetails(user, EnumSet.of(QuviRole.SYSTEM_ADMIN));
        SecurityContext ctx = new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void everyAreaClassStandsOnItsBundlesPair() throws Exception {
        ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AssignableTypeFilter(SettingArea.class));
        List<String> seen = new ArrayList<>();
        for (BeanDefinition def : scan.findCandidateComponents(SettingArea.class.getPackageName())) {
            Class<?> type = Class.forName(def.getBeanClassName());
            SettingArea area = (SettingArea) mock(type, CALLS_REAL_METHODS);
            String name = type.getSimpleName();
            String screen = name.replaceFirst("SettingArea$", "");
            SettingBundle expected = name.equals("PipelinesSettingArea") ? SettingBundle.PIPELINES
                    : CONTEXT_SCREENS.containsKey(screen) ? CONTEXT_SCREENS.get(screen)
                    : QU_FEED_SCREENS.stream().anyMatch(name::startsWith) ? SettingBundle.QU_FEED
                    : SettingBundle.RESOURCES;
            assertThat(area.bundle()).as(name).isEqualTo(expected);
            seen.add(name);
        }
        assertThat(seen).hasSizeGreaterThan(50);
    }

    @Test
    void anAreaOnAnotherPairIsRefusedNamingThePairThatHoldsIt() throws Exception {
        JsonNode read = read(SettingBundle.RESOURCES, Map.of("area", "triggers"));
        JsonNode edit = json(new EditSettingAreasHandler(SettingBundle.PIPELINES, settings, all).execute(state,
                "EditPipelines", new HashMap<>(Map.of("area", "dbSources", "op", "update", "id", "1",
                        "values", Map.of("label", "x")))));

        assertThat(read.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(read.path("error").path("message").asText()).contains("ReadQuFeed").contains("EditQuFeed");
        assertThat(edit.path("error").path("message").asText()).contains("ReadResources").contains("EditResources");
    }

    @Test
    void aPairListsOnlyItsOwnAreasAndOnlyResourcesReadsTheSettingsScreen() throws Exception {
        JsonNode quFeed = read(SettingBundle.QU_FEED, Map.of()).path("data");

        assertThat(quFeed.has("version")).isFalse();
        assertThat(quFeed.path("areas")).hasSize(1);
        assertThat(quFeed.path("areas").get(0).path("area").asText()).isEqualTo("triggers");
    }

    @Test
    void thePipelinesPairTakesNoArea() throws Exception {
        JsonNode body = read(SettingBundle.PIPELINES, Map.of()).path("data").path("body");

        assertThat(body.path("value").asText()).isEqualTo("pipelines-value");
    }

    @Test
    void aFormerSettingsCardGoesToThePairThatHoldsItsAreaNow() {
        List<SettingArea> areas = List.of(trigger, dbSources, pipelines);

        assertThat(SettingBundle.currentCardTool("EditSettings", "triggers", areas)).isEqualTo("EditQuFeed");
        assertThat(SettingBundle.currentCardTool("editsettings", "pipelines", areas)).isEqualTo("EditPipelines");
        assertThat(SettingBundle.currentCardTool("EditSettings", "dbSources", areas)).isEqualTo("EditResources");
        assertThat(SettingBundle.currentCardTool("EditSettings", null, areas)).isEqualTo("EditResources");
        assertThat(SettingBundle.currentCardTool("EditUniverses", "triggers", areas)).isEqualTo("EditUniverses");
    }

    @Test
    void aCardOfAnAreaThatMovedGoesToTheScreensToolAndVersionValuesToEditVersions() {
        SettingArea agentNodes = area("agentNodes", SettingBundle.CONTEXT);
        List<SettingArea> areas = List.of(agentNodes, dbSources);
        Map<String, Object> versionCard = SettingBundle.currentCardArguments("EditSettings",
                Map.of("settings", Map.of("tableTopK", 9)));
        Map<String, Object> universeCard = SettingBundle.currentCardArguments("EditSettings",
                Map.of("area", "settings", "settings", Map.of("chatFootnoteKo", "x")));

        assertThat(SettingBundle.currentCardTool("EditResources", "agentNodes", areas)).isEqualTo("EditContext");
        assertThat(SettingBundle.currentCardTool("EditSettings", "agentNodes", areas)).isEqualTo("EditContext");
        assertThat(versionCard).containsEntry("area", "settings");
        assertThat(SettingBundle.currentCardTool("EditSettings", versionCard.get("area"), areas))
                .isEqualTo("EditVersions");
        assertThat(universeCard).doesNotContainKey("area");
        assertThat(SettingBundle.currentCardTool("EditSettings", universeCard.get("area"), areas))
                .isEqualTo("EditResources");
    }

    private JsonNode read(SettingBundle bundle, Map<String, Object> args) throws Exception {
        return json(new ReadSettingAreasHandler(bundle, settings, all).execute(state,
                bundle.read().wire(), args));
    }

    private static JsonNode json(String body) throws Exception {
        return JsonMappers.DEFAULT.readTree(body);
    }

    private static SettingArea area(String name, SettingBundle bundle) {
        return new SettingArea() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public SettingBundle bundle() {
                return bundle;
            }

            @Override
            public String summary() {
                return name + " summary";
            }

            @Override
            public String screen() {
                return name + " screen";
            }

            @Override
            public Set<String> ops() {
                return Set.of(SettingEdit.UPDATE);
            }

            @Override
            public List<SettingField> fields() {
                return List.of();
            }

            @Override
            public Object read(SettingScope scope) {
                return name + "-value";
            }

            @Override
            public SettingPlan plan(SettingScope scope, SettingEdit edit) {
                throw new AssertionError("an area on another pair is never planned");
            }

            @Override
            public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
                throw new AssertionError("an area on another pair is never applied");
            }
        };
    }
}
