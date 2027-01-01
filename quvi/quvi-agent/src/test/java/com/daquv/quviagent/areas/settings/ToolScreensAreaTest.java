package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.daquv.quviagent.areas.AreaFiles;
import com.daquv.quviagent.areas.CardPreview;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.toolscreen.ToolScreens;
import com.daquv.quviagent.words.InEnglish;

/**
 * boundary — attaching a Tool Screen by conversation says on its card which tool of which server, whether one is replaced, why
 * and from when everybody sees it, and draws it with the result file of that tool the edit names; it warns when it covers a screen
 * the server names itself and when the page holds text of that result; a tool name may hold a slash. The area is open to the holder of the MCP Server permission only.
 *
 * Rule: AGH-I35, TSC-I6
 */
@ExtendWith(InEnglish.class)
class ToolScreensAreaTest {

    private static final byte[] PAGE = "<p>orders</p>".getBytes();

    private final ToolScreens screens = mock(ToolScreens.class);
    private final PcRoute route = mock(PcRoute.class);
    private static final String SAMPLE = """
            {"server":"erp","tool":"orders/list","input":{},"content":[{"type":"text","text":"2 orders"}],
             "structuredContent":{"status":"open","orders":[{"title":"Rivet M4","owner":"한솔","status":"late"}]}}""";

    private String sample = SAMPLE;
    private final AreaFiles files = (name, max) -> name.endsWith(".json") ? sample.getBytes(StandardCharsets.UTF_8) : PAGE;
    private ToolScreensArea area;

    @BeforeEach
    void setUp() {
        PcRoute.Source routes = mock(PcRoute.Source.class);
        when(routes.of("conv-1", "ann")).thenReturn(route);
        when(screens.mayEdit("ann")).thenReturn(true);
        area = new ToolScreensArea(screens, routes);
    }

    private SettingEdit edit(String op, String id, Map<String, Object> values) {
        return new SettingEdit(op, id, values, files, "conv-1");
    }

    private static String line(SettingPlan plan, String target) {
        return plan.changes().stream().filter(c -> c.target().equals(target)).map(ConfirmCard.Change::to).findFirst().orElse(null);
    }

    private void checked(boolean replaces, boolean declared) {
        when(screens.check("ann", "erp", "orders/list", PAGE, route)).thenReturn(
                new ToolScreens.Checked("erp", "orders/list", "<p>orders</p>", replaces, declared, null));
    }

    @Test
    void theCardOfANewOneSaysWhatWhyAndFromWhen() {
        checked(false, false);
        SettingEdit edit = edit("set", "erp/orders/list", Map.of("html", "orders.html", "preview", "r.json", "reason", "easier to read"));

        SettingPlan plan = area.plan("ann", edit);

        assertThat(plan.target()).isEqualTo("erp/orders/list");
        assertThat(plan.changes().get(0).shown().from()).isEqualTo("(none)");
        assertThat(line(plan, "html")).isEqualTo("orders.html");
        assertThat(line(plan, "reason")).isEqualTo("easier to read");
        assertThat(plan.effect()).contains("Everybody").contains("next turn");
        assertThat(plan.warning()).isNull();

        when(screens.attach("ann", new ToolScreens.Checked("erp", "orders/list", "<p>orders</p>", false, false, null),
                "easier to read")).thenReturn(1L);
        assertThat(area.apply("ann", edit, CardSecrets.NONE)).isEqualTo(Map.of("version", 1L));
    }

    @Test
    void replacingOneAndCoveringTheServersOwnScreenAreSaid() {
        checked(true, true);

        SettingPlan plan = area.plan("ann", edit("set", "erp/orders/list", Map.of("html", "o.html", "preview", "r.json", "reason", "new colors")));

        assertThat(plan.changes().get(0).from()).isEqualTo("the one attached now");
        assertThat(plan.warning()).contains("The server names a screen of its own");
    }

    @Test
    void anIncompleteEditIsRefusedBeforeAnyCard() {
        checked(false, false);

        assertThatThrownBy(() -> area.plan("ann", edit("set", "erp/orders/list", Map.of("html", "o.html", "preview", "r.json"))))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("reason");
        assertThatThrownBy(() -> area.plan("ann", edit("set", "erp/orders/list", Map.of("html", "o.html", "reason", "r"))))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("preview");
        assertThatThrownBy(() -> area.plan("ann", edit("set", "erp", Map.of("html", "o.html", "reason", "r"))))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("<server>/<tool>");
        assertThatThrownBy(() -> area.plan("ann", new SettingEdit("set", "erp/orders/list",
                Map.of("html", "o.html", "reason", "r")))).isInstanceOf(SettingRefusal.class).hasMessageContaining("workspace");
    }

    private SettingPlan drawnWith(String html, String result) {
        sample = result;
        when(screens.check("ann", "erp", "orders/list", PAGE, route)).thenReturn(
                new ToolScreens.Checked("erp", "orders/list", html, false, false, null));
        return area.plan("ann", edit("set", "erp/orders/list", Map.of("html", "o.html", "preview", "r.json", "reason", "r")));
    }

    @Test
    void theCardIsHandedThePageWithTheResultFileAndTakesItBack() {
        checked(false, false);
        when(screens.keepPreview(eq("conv-1"), eq("wf-1"), eq("preview-1"), eq("ann"), any(), any())).thenReturn(true);
        CardPreview.Place place = new CardPreview.Place("conv-1", "wf-1", "preview-1", "ann");

        CardPreview preview = area.plan("ann", edit("set", "erp/orders/list",
                Map.of("html", "o.html", "preview", "r.json", "reason", "r"))).preview();

        assertThat(preview.put(place)).isTrue();
        preview.drop(place);
        verify(screens).dropPreview("wf-1", "preview-1");
    }

    @Test
    void textOfTheResultInThePageIsWarnedAboutAndTheWordsOfThePageItselfAreNot() {
        assertThat(drawnWith("<b>한솔님</b>", SAMPLE).warning()).contains("'한솔'");
        assertThat(drawnWith("<b>Rivet M4</b>", SAMPLE).warning()).contains("'Rivet M4'");
        assertThat(drawnWith("<b>title owner</b><p class=\"openers status\">", SAMPLE).warning()).isNull();
        assertThat(drawnWith("<b>Rivet M4</b>", "{\"content\":[{\"type\":\"text\",\"text\":\"[{\\\"t\\\":\\\"Rivet M4\\\"}]\"}]}")
                .warning()).as("a result given as JSON text").contains("'Rivet M4'");
    }

    @Test
    void aPreviewThatIsNotAResultOfThatToolIsRefused() {
        assertThatThrownBy(() -> drawnWith("<p>", "not json")).isInstanceOf(SettingRefusal.class)
                .hasMessageContaining("SaveToolResult");
        assertThatThrownBy(() -> drawnWith("<p>", "{\"structuredContent\":{}}")).isInstanceOf(SettingRefusal.class);
        assertThatThrownBy(() -> drawnWith("<p>", SAMPLE.replace("orders/list", "lines/list")))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("erp/lines/list");
    }

    @Test
    void onlyAKeptVersionWithHtmlIsRestored() {
        when(screens.detail("ann", "erp", "orders/list")).thenReturn(new ToolScreens.Detail("erp/orders/list", "erp",
                "orders/list", null, List.of(new ToolScreens.Version(2, "delete", "ann", "2026-12-26T00:00:00Z", "r", false),
                        new ToolScreens.Version(1, "set", "bo", "2026-12-25T00:00:00Z", "r", true))));

        SettingPlan plan = area.plan("ann", edit("restore", "erp/orders/list", Map.of("version", 1, "reason", "needed")));

        assertThat(line(plan, "toolScreen")).startsWith("version 1 (bo");
        assertThatThrownBy(() -> area.plan("ann", edit("restore", "erp/orders/list", Map.of("version", 2, "reason", "r"))))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("no version 2");
        assertThatThrownBy(() -> area.plan("ann", edit("delete", "erp/orders/list", Map.of("reason", "r"))))
                .isInstanceOf(SettingRefusal.class).hasMessageContaining("No Tool Screen is attached");
    }

    @Test
    void theAreaIsClosedWithoutThePermission() {
        assertThat(area.mayRead("ann") && area.mayEdit("ann")).isTrue();
        assertThat(area.mayRead("bo") || area.mayEdit("bo")).isFalse();
    }
}
