package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaFiles;
import com.daquv.quviagent.areas.EditAreasTool;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingAreas;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.CardEdits;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the product's name, logo, favicon and main colour are a System Admin's settings that anyone reads, signed in
 * or not; a value that is not a name, a colour or a picture changes nothing; clearing goes back to the product's own; and a
 * conversation sets the same things with a file attached to it, or with the picture the person puts on the card, which is
 * checked the same way.
 *
 * Rule: QRG-I7, AGH-I35, PID-I40
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@AutoConfigureMockMvc
class BrandingTest {

    // An app that has not met the person speaks the deployment's language.
    private static final String NOTHING_CHOSEN = "{\"language\":\"ko\"}";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 1, 2, 3};
    private static final byte[] SVG = "<svg xmlns='http://www.w3.org/2000/svg'><script>1</script></svg>"
            .getBytes(StandardCharsets.UTF_8);

    @TempDir
    static Path home;

    @DynamicPropertySource
    static void workspace(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.workspace.dir", () -> home.toString());
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DeploymentSettingsOperations operations;
    @Autowired
    private SessionWorkspaceService workspaces;
    @Autowired
    private List<SettingArea> areas;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM quring_deployment_setting");
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        TestPermissions.role(jdbc, "root", "SYSTEM_ADMIN");
        TestPermissions.account(jdbc, "nobody");
    }

    private MockHttpServletResponse get(String path) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(path)).andReturn().getResponse();
    }

    private static DeploymentSettingsApi.Branding ask(String name, String color) {
        return new DeploymentSettingsApi.Branding(name, color, null, null, null, null, null);
    }

    @Test
    void aSystemAdminSetsTheNameAndColourAndAnyoneReadsThemWithoutSigningIn() throws Exception {
        assertThat(get("/api/branding").getContentAsString()).as("nothing chosen").isEqualTo(NOTHING_CHOSEN);

        operations.changeBranding("root", ask(" Acme AI ", "#FFCC00"));

        Map<?, ?> seen = JsonMappers.DEFAULT.readValue(get("/api/branding").getContentAsByteArray(), Map.class);
        assertThat(seen).isEqualTo(Map.of("productName", "Acme AI", "primaryColor", "#ffcc00", "onPrimaryColor", "#1f2937",
                "language", "ko"));
        String metadata = "/.well-known/oauth-protected-resource/mcp/quring";
        assertThat(get(metadata).getContentAsString()).as("a program that asks to connect shows it")
                .contains("\"resource_name\":\"Acme AI\"");
        assertThat(operations.changeBranding("root", ask(null, "#1785ff")).onPrimaryColor()).isEqualTo("#ffffff");
        assertThat(operations.changeBranding("root", ask("", null)).productName()).as("blank goes back").isNull();
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'", String.class))
                .containsExactlyInAnyOrder("setting:branding.productName", "setting:branding.primaryColor",
                        "setting:branding.primaryColor", "setting:branding.productName");
    }

    @Test
    void aValueThatIsNoNameColourOrPictureOrAPersonWhoMayNotChangesNothing() throws Exception {
        for (DeploymentSettingsApi.Branding bad : List.of(ask("x".repeat(41), null), ask("<b>", null), ask("a\nb", null),
                ask("Acme", "red"), ask("Acme", "#fff;}body{"))) {
            assertThatThrownBy(() -> operations.changeBranding("root", bad)).isInstanceOf(SettingRejectedException.class);
        }
        assertThatThrownBy(() -> operations.changeBrandingImage("root", "logoLight", "<html>".getBytes()))
                .isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> operations.changeBrandingImage("root", "banner", PNG))
                .isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> operations.changeBranding("nobody", ask("Acme", null)))
                .isInstanceOf(SystemAdmins.Refused.class);
        assertThatThrownBy(() -> operations.changeBrandingImage("nobody", "mark", PNG))
                .isInstanceOf(SystemAdmins.Refused.class);
        assertThat(get("/api/branding").getContentAsString()).isEqualTo(NOTHING_CHOSEN);
    }

    @Test
    void aPictureIsServedUnderANameOfItsOwnCannotRunAsAPageAndSurvivesTheWorkspaceSweep() throws Exception {
        String first = operations.changeBrandingImage("root", "logoLight", PNG).logoLight();
        MockHttpServletResponse image = get("/api/branding/images/" + first);
        assertThat(image.getContentAsByteArray()).isEqualTo(PNG);
        assertThat(image.getContentType()).isEqualTo("image/png");

        String second = operations.changeBrandingImage("root", "logoLight", SVG).logoLight();
        assertThat(second).isNotEqualTo(first);
        assertThat(get("/api/branding/images/" + first).getStatus()).as("the replaced picture is gone").isEqualTo(404);
        Files.setLastModifiedTime(home.resolve("+branding").resolve(second), java.nio.file.attribute.FileTime.fromMillis(0));
        workspaces.sweepExpired();
        assertThat(get("/api/branding/images/" + second).getHeader("Content-Security-Policy")).contains("default-src 'none'")
                .contains("sandbox");
        assertThat(get("/api/branding/images/..%2F" + second).getStatus()).isGreaterThanOrEqualTo(400);

        assertThat(operations.changeBrandingImage("root", "logoLight", null).logoLight()).isNull();
        try (Stream<Path> left = Files.list(home.resolve("+branding"))) {
            assertThat(left.map(f -> f.getFileName().toString())).noneMatch(n -> n.startsWith("logoLight"));
        }
    }

    @Test
    void aConversationSetsThemWithAFileAttachedToItAndAFileThatIsNoPictureIsRefusedBeforeTheCard() {
        SettingArea area = areas.stream().filter(a -> a.name().equals("branding")).findFirst().orElseThrow();
        SettingEdit edit = new SettingEdit("set", null, Map.of("productName", "Acme", "logoDark", "logo.svg"),
                (name, max) -> SVG);
        SettingPlan plan = area.plan("root", edit);
        assertThat(plan.changes()).extracting(c -> c.target()).containsExactly("productName", "logoDark");
        area.apply("root", edit, null);
        assertThat(operations.branding("root")).satisfies(b -> {
            assertThat(b.productName()).isEqualTo("Acme");
            assertThat(b.logoDark()).endsWith(".svg");
        });
        assertThat(plan.changes().get(1).picture()).as("the card draws both").isEqualTo(
                new Entry.Confirmation.Picture("logoDark", null, null, Entry.Confirmation.Picture.GIVEN));
        assertThatThrownBy(() -> area.plan("root", new SettingEdit("set", null, Map.of("mark", "notes.txt"),
                (name, max) -> "notes".getBytes()))).isInstanceOf(SettingRefusal.class);
    }

    @Test
    void thePersonPicksThePictureOnTheCardAndWhatTheyPickedIsWhatIsKept() throws Exception {
        CompletableFuture<String> running = ask(Map.of("mark", Map.of("upload", true)), null);
        Entry.Confirmation card = awaitCard();
        assertThat(card.changes().get(0).picture().pick()).isEqualTo(Entry.Confirmation.Picture.WANTED);
        assertThat(relay.decide(card.id(), Decision.APPROVE, "root").code()).isEqualTo("confirmation.pictureMissing");
        assertThat(relay.edits(card.id(), "nobody")).as("somebody else's card").isEmpty();

        CardEdits edits = relay.edits(card.id(), "root").orElseThrow();
        assertThatThrownBy(() -> edits.put("mark", "a.html", "<html>".getBytes())).extracting("code")
                .isEqualTo("confirmation.pictureType");
        assertThatThrownBy(() -> edits.put("mark", "a.png", Arrays.copyOf(PNG, 1024 * 1024 + 1))).extracting("code")
                .isEqualTo("confirmation.pictureSize");
        assertThatThrownBy(() -> edits.put("favicon", "a.png", PNG)).as("not on this card").isInstanceOf(CardEdits.Refused.class);
        String replaced = edits.put("mark", "first.svg", SVG);
        String chosen = edits.put("mark", "second.png", PNG);
        assertThat(decide(card, Map.of("mark", replaced)).accepted()).as("no longer what the card shows").isFalse();
        assertThat(get("/api/branding").getContentAsString()).as("nothing before the press").isEqualTo(NOTHING_CHOSEN);
        assertThat(decide(card, Map.of("mark", chosen)).accepted()).isTrue();

        JsonNode result = JsonMappers.DEFAULT.readTree(running.get(10, TimeUnit.SECONDS));
        assertThat(result.path("data").path("changedByPerson").path("mark").asText()).startsWith("second.png");
        String kept = operations.branding("root").mark();
        assertThat(get("/api/branding/images/" + kept).getContentAsByteArray()).isEqualTo(PNG);
        assertThat(((Entry.Confirmation) events.stream().filter(OrchestratorEvent.EntryCompleted.class::isInstance)
                .map(e -> ((OrchestratorEvent.EntryCompleted) e).entry()).reduce((a, b) -> b).orElseThrow())
                .changes().get(0).to()).startsWith("second.png");
        assertThat(audit).extracting(AuditEntry::code).contains("EDITED");
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE target = 'setting:branding.mark'",
                String.class)).containsExactly(kept);
        assertThat(relay.edits(card.id(), "root")).isEmpty();
    }

    @Test
    void thePersonReplacesThePictureTheConversationGaveOrTakesItAsItIs() throws Exception {
        CompletableFuture<String> running = ask(Map.of("mark", "icon.svg", "favicon", "icon.svg"), (name, max) -> SVG);
        Entry.Confirmation card = awaitCard();
        CardEdits edits = relay.edits(card.id(), "root").orElseThrow();
        assertThat(edits.proposed("mark").orElseThrow().mediaType()).isEqualTo("image/svg+xml");
        assertThat(edits.proposed("productName")).isEmpty();

        decide(card, Map.of("favicon", edits.put("favicon", "mine.png", PNG)));
        running.get(10, TimeUnit.SECONDS);

        assertThat(operations.branding("root").mark()).endsWith(".svg");
        assertThat(operations.branding("root").favicon()).endsWith(".png");
    }

    @Test
    void aClearedLogoShowsItsPairOnlyWhenThePairStays() {
        SettingArea area = areas.stream().filter(a -> a.name().equals("branding")).findFirst().orElseThrow();
        area.apply("root", new SettingEdit("set", null, Map.of("logoLight", "a.png", "logoDark", "b.svg"),
                (name, max) -> name.endsWith("png") ? PNG : SVG), CardSecrets.NONE);
        String dark = operations.branding("root").logoDark();

        assertThat(area.plan("root", new SettingEdit("set", null, Map.of("logoLight", ""))).changes())
                .extracting(c -> c.picture().then()).containsExactly(dark);
        assertThat(area.plan("root", new SettingEdit("set", null, Map.of("logoLight", "", "logoDark", ""))).changes())
                .as("both go back to the product's own").extracting(c -> c.picture().then()).containsExactly(null, null);
        assertThat(area.plan("root", new SettingEdit("set", null, Map.of("logoLight", "", "logoDark", "new.svg"),
                (name, max) -> SVG)).changes()).as("the old dark logo is gone too")
                .extracting(c -> c.picture().then()).containsExactly(null, null);
    }

    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), audit::add);

    private CompletableFuture<String> ask(Map<String, Object> values, AreaFiles files) {
        EditAreasTool tool = new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(areas), "root",
                relay.gate("root", "conv-1", McpClient.none()), files);
        return CompletableFuture.supplyAsync(() -> tool.execute(new WorkflowControl("workflow-1", events::add), "call-1",
                "EditSettings", Map.of("area", "branding", "op", "set", "values", values)));
    }

    private Entry.Confirmation awaitCard() throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no confirmation card was put up");
    }

    private DecisionResult decide(Entry.Confirmation card, Map<String, Object> content) {
        return relay.decide(card.id(), Decision.APPROVE, "root", CardSecrets.NONE, content);
    }
}
