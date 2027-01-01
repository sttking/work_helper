package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.contract.AppsApi;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;

/**
 * invariant — a draft becomes a person's own app only through a save that is checked before anything is written: the app is
 * PERSONAL and owned by the caller, saving the same address again changes that same app (never a second one), an address another
 * app holds is refused, and a draft that loads from outside, calls an undeclared tool, declares a tool it never calls or breaks
 * the bundle limits is refused with the reason. Widening the range follows the sharing rules.
 *
 * Rule: QAP-I1, QAP-I10, QAP-I11, QAP-I15
 */
@SpringBootTest
class AppSavesTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AppSaves saves;
    @Autowired
    private AppStore store;
    @Autowired
    private AppUploads uploads;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String id : List.of("ada", "bo", "ops")) {
            TestPermissions.account(jdbc, id);
            GroupRows.reach(jdbc, id, 1L);
        }
        TestPermissions.account(jdbc, "dee");
        GroupRows.reach(jdbc, "dee", 2L);
        TestPermissions.role(jdbc, "ops", "UNIVERSE_ADMIN");
    }

    private static Map<String, byte[]> draft(String html) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("index.html", html.getBytes(StandardCharsets.UTF_8));
        return files;
    }

    private static AppSaves.Request request(String id) {
        return new AppSaves.Request(id, "Sales", null, null, null, null);
    }

    private AppSaves.Saved save(String user, AppSaves.Request request, Map<String, byte[]> files) {
        return saves.commit(saves.plan(user, request, files));
    }

    private AppSaves.Rejected refused(String user, AppSaves.Request request, Map<String, byte[]> files) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> saves.plan(user, request, files));
        assertThat(thrown).isInstanceOf(AppSaves.Rejected.class);
        return (AppSaves.Rejected) thrown;
    }

    @Test
    void aNewDraftIsSavedAsAPersonalAppOfTheCallerThatOnlyTheyCanRead() {
        AppSaves.Saved saved = save("ada", request("sales"), draft("<h1>Sales</h1>"));

        assertThat(saved.created()).isTrue();
        assertThat(saved.visibility()).isEqualTo("PERSONAL");
        assertThat(saved.address()).isEqualTo("/app/sales");
        AppStore.View app = store.liveApp("sales").orElseThrow();
        assertThat(app.ownerUserId()).isEqualTo("ada");
        assertThat(store.visibleTo(new PersonKey("ada"))
                .stream().map(AppStore.View::id)).contains("sales");
        assertThat(store.visibleTo(new PersonKey("bo"))
                .stream().map(AppStore.View::id)).doesNotContain("sales");
    }

    private static AppSaves.Request withIcon(String icon) {
        return new AppSaves.Request("sales", "Sales", null, null, null, null, null, icon);
    }

    @Test
    void theIconIsTheOneNamedThenTheOneTheAppHasThenTheDraftsOwn() {
        String page = "<html><head><meta name=\"app-icon\" content=\"wallet\"></head><body>%s</body></html>";
        save("ada", request("sales"), draft(page.formatted("one")));
        assertThat(store.liveApp("sales").orElseThrow().icon()).as("the draft's own").isEqualTo("wallet");

        save("ada", withIcon("receipt"), draft(page.formatted("two")));
        assertThat(store.liveApp("sales").orElseThrow().icon()).isEqualTo("receipt");

        save("ada", request("sales"), draft(page.formatted("three")));
        assertThat(store.liveApp("sales").orElseThrow().icon()).as("a later save does not bring the draft's back")
                .isEqualTo("receipt");

        AppSaves.Rejected unknown = refused("ada", withIcon("no-such-icon"), draft("<p>a</p>"));
        assertThat(unknown.kind()).isEqualTo(AppSaves.Kind.INVALID);
        assertThat(unknown.getMessage()).contains("no-such-icon", "utensils");
        assertThat(saves.plan("bo", request("other"), draft("<meta name=\"app-icon\" content=\"no-such-icon\">")).icon())
                .as("a draft's unknown name is no icon").isNull();
    }

    @Test
    void savingTheSameAddressAgainChangesThatAppAndKeepsItsRange() {
        save("ada", request("sales"), draft("<h1>one</h1>"));
        String first = store.liveApp("sales").orElseThrow().bundleHash();

        AppSaves.Saved again = save("ada", new AppSaves.Request("sales", "Sales v2", null, null, null, null),
                draft("<h1>two</h1>"));

        assertThat(again.created()).isFalse();
        assertThat(store.liveApps().stream().filter(a -> a.id().equals("sales"))).hasSize(1);
        AppStore.View app = store.liveApp("sales").orElseThrow();
        assertThat(app.bundleHash()).isNotEqualTo(first);
        assertThat(app.name()).isEqualTo("Sales v2");
        assertThat(app.visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(app.ownerUserId()).isEqualTo("ada");
    }

    @Test
    void anAddressAnotherPersonOrAnOrganizationAppHoldsIsRefusedWithoutSayingWhoHoldsIt() {
        save("ada", request("sales"), draft("<p>a</p>"));
        AppUploads.Prepared org = uploads.prepare("Wiki", new AppsApi.AppInput("Wiki", "Wiki", null, null, null, null,
                Map.of("index.html", "<p>w</p>"), null, null, null));
        store.putBundle(org.bundle());
        store.create(org.manifest(), org.bundle().hash());

        assertThat(refused("bo", request("sales"), draft("<p>b</p>")).kind()).isEqualTo(AppSaves.Kind.CONFLICT);
        assertThat(refused("bo", request("wiki"), draft("<p>b</p>")).kind()).isEqualTo(AppSaves.Kind.CONFLICT);
        assertThat(refused("bo", request("SALES"), draft("<p>b</p>")).getMessage()).doesNotContain("ada");
        assertThat(store.liveApp("sales").orElseThrow().ownerUserId()).isEqualTo("ada");
    }

    @Test
    void aDraftThatLoadsFromAnOutsideAddressIsRefusedWithTheReferencesNamed() {
        AppSaves.Rejected r = refused("ada", request("sales"), draft("<script src=\"https://cdn.example/lib.js\"></script>"
                + "<style>@import url(//fonts.example/a.css);</style><a href=\"https://example.com\">link</a>"));

        assertThat(r.kind()).isEqualTo(AppSaves.Kind.INVALID);
        assertThat(r.getMessage()).contains("index.html: src=\"https://cdn.example/lib.js")
                .contains("url(//fonts.example/a.css").doesNotContain("href=\"https://example.com");
        assertThat(store.liveApp("sales")).isEmpty();
    }

    @Test
    void aModuleImportAnImportMapAndASchemelessReadFromOutsideAreRefusedWithTheAddressNamed() {
        String names = "aRatherLongImportedName, ".repeat(10);
        Map<String, String> named = new LinkedHashMap<>();
        named.put("<script type=\"module\">import * as d3 from 'https://cdn.example/d3.js';</script>",
                "from 'https://cdn.example/d3.js");
        named.put("<script type=\"module\">import{a}from\"./a.js\";import{b as c}from\"//cdn.example/b.js\"</script>",
                "from\"//cdn.example/b.js");
        named.put("<script type=\"module\">\n  import {\n" + names + "\n} from 'https://cdn.example/long.js'\n</script>",
                "from 'https://cdn.example/long.js");
        named.put("<script type=\"module\">import 'https://cdn.example/effect.js'</script>",
                "import 'https://cdn.example/effect.js");
        named.put("<script type=\"module\">export * from 'https://cdn.example/all.js'</script>",
                "from 'https://cdn.example/all.js");
        named.put("<script>import('//cdn.example/later.js')</script>", "import('//cdn.example/later.js");
        named.put("<script>fetch('//api.example/rows')</script>", "fetch('//api.example/rows");

        named.forEach((page, reference) -> assertThat(refused("ada", request("sales"), draft(page)).getMessage())
                .as(page).contains(reference));
        assertThat(refused("ada", request("sales"), draft("<script type=\"importmap\">{\"imports\":{\"own\":\"./own.js\","
                + "\"vue\":\"https://cdn.example/vue.js\",\"d3\": \"//cdn.example/d3.js\"}}</script>")).getMessage())
                .contains("\"vue\":\"https://cdn.example/vue.js").contains("\"d3\": \"//cdn.example/d3.js")
                .doesNotContain("own.js");
    }

    @Test
    void aModuleOfTheDraftsOwnAndAnAddressThatIsOnlyTextAreNotLoads() {
        Map<String, byte[]> files = draft("<script type=\"importmap\">{\"imports\":{\"own\":\"./own.js\"}}</script>"
                + "<script type=\"application/json\">{\"home\":\"https://example.com\"}</script>"
                + "<p>You can import rows from \"https://example.com\"</p>"
                + "<script type=\"module\">import { a } from 'own';\nexport const home = 'https://example.com';\n"
                + "fetch('/rows');</script>");
        files.put("own.js", "export const a = 1; // from '//example.com'".getBytes(StandardCharsets.UTF_8));

        assertThat(save("ada", request("sales"), files).created()).isTrue();
    }

    @Test
    void aLinkTheUserClicksIsNotALoadAndItsTextAddressIsNotAReference() {
        AppSaves.Saved saved = save("ada", request("sales"),
                draft("<a href=\"https://example.com\">docs</a><p>see https://example.com</p>"));

        assertThat(saved.created()).isTrue();
    }

    @Test
    void theDeclaredToolsMustBeExactlyTheLiteralOnesTheDraftCalls() {
        String calls = "<script>port.postMessage({jsonrpc:'2.0',id:1,method:'tools/call',"
                + "params:{name:'CallDataEndpoint',arguments:{}}})</script>";

        AppSaves.Rejected undeclared = refused("ada", request("sales"), draft(calls));
        assertThat(undeclared.getMessage()).contains("calls CallDataEndpoint").contains("refuse the call");

        AppSaves.Rejected unused = refused("ada", new AppSaves.Request("sales", "Sales", null, null, null,
                Map.of("quvi-data", List.of("CallDataEndpoint", "ExecuteSql"))), draft(calls));
        assertThat(unused.getMessage()).contains("declare ExecuteSql").contains("never calls");

        AppSaves.Saved ok = save("ada", new AppSaves.Request("sales", "Sales", null, null, null,
                Map.of("quvi-data", List.of("CallDataEndpoint"))), draft(calls));
        assertThat(ok.created()).isTrue();
        assertThat(store.bundleFiles(store.liveApp("sales").orElseThrow().bundleHash()).orElseThrow()
                .get(Bundle.MANIFEST)).contains("\"quvi-data\":[\"CallDataEndpoint\"]");
    }

    @Test
    void aNameOutsideTheCallsOwnParametersIsNotACalledTool() {
        for (String script : List.of(
                "function call(tool, args) { return quvi.request('tools/call', { name: tool, arguments: args }); }"
                        + "chart({ series: [{ name: 'Revenue', data: [] }] });",
                "quvi.request('tools/call', { arguments: { name: 'Revenue' }, name: tool });",
                "quvi.request('tools/call', { name: 'List' + kind, arguments: {} });",
                "port.postMessage({ method: 'tools/call', params: { name: tool }, name: 'Revenue' });",
                "if (m.method === 'tools/call') { show({ name: 'Revenue' }); }")) {
            assertThat(saves.plan("ada", request("sales"), draft("<script>" + script + "</script>")).tools())
                    .as(script).isEmpty();
        }
    }

    @Test
    void aLiteralNameIsReadFromTheCallsParametersWhateverTheirOrderOrLength() {
        String sql = "SELECT 1 -- } ' ".repeat(40);
        for (String script : List.of(
                "quvi.request('tools/call', { arguments: { sql: \"" + sql + "\" }, name: 'ExecuteSql' });",
                "quvi.request('tools/call', { arguments: { sql: `" + sql + "${pick({ a: `}` })}` }, name: 'ExecuteSql' });",
                "quvi.request('tools/call', { arguments: { sql: s.replace(/[\"/}]/g, '') }, /* it's } */ name: 'ExecuteSql' });",
                "quvi.request(\"tools/call\", {\"arguments\": {}, \"name\": \"ExecuteSql\"});",
                "port.postMessage({ method: 'tools/call', id: next(1, 2), params: { arguments: {}, name: 'ExecuteSql' } });",
                "port.postMessage({ params: { name: 'ExecuteSql', arguments: {} }, id: 1, method: 'tools/call' });")) {
            assertThat(refused("ada", request("sales"), draft("<p>it's</p><script>" + script + "</script>")).getMessage())
                    .as(script).contains("calls ExecuteSql");
        }
    }

    // Declaring CallDataEndpoint declares the read half too, so a draft that only reads is saved with the one declaration.
    @Test
    void aDraftThatOnlyReadsDeclaresCallDataEndpointAndStillCallsOnlyReadDataEndpoint() {
        String reads = "<script>port.postMessage({jsonrpc:'2.0',id:1,method:'tools/call',"
                + "params:{name:'ReadDataEndpoint',arguments:{}}})</script>";

        assertThat(refused("ada", request("sales"), draft(reads)).getMessage()).contains("calls ReadDataEndpoint");

        AppSaves.Saved declaredCall = save("ada", new AppSaves.Request("sales", "Sales", null, null, null,
                Map.of("quvi-data", List.of("CallDataEndpoint"))), draft(reads));
        assertThat(declaredCall.created()).isTrue();

        AppSaves.Saved declaredRead = save("ada", new AppSaves.Request("sales2", "Sales", null, null, null,
                Map.of("quvi-data", List.of("ReadDataEndpoint"))), draft(reads));
        assertThat(declaredRead.created()).isTrue();
    }

    private static Map<String, byte[]> movedReport(String body) {
        Map<String, byte[]> files = draft("<html><head><script src=\"report-datasets.js\"></script>"
                + "<script src=\"_kit/report-compat.js\"></script></head><body>" + body + "</body></html>");
        files.put("report-datasets.js", "window.__quviReport = {\"datasets\":{\"dataset_0\":\"endpoint-000000000a01\"}};"
                .getBytes(StandardCharsets.UTF_8));
        AppKit.files().forEach((path, bytes) -> files.put(Bundle.KIT_DIR + "/" + path, bytes));
        return files;
    }

    // 2026-12-29 (#13026): the Canvas's save control names no tools, and the app it saved over lost its own.
    @Test
    void anAppMadeFromAReportSavedAgainWithNoToolsNamedKeepsItsOwnAndItsDataEndpoints() {
        List<String> tools = List.of("CallDataEndpoint", "ReadDataEndpoint", "ExportReportHtml");
        saves.commit(saves.planConverted("ada", new AppSaves.Request("sales", "Sales", null, null, null,
                Map.of("quvi-data", tools), List.of("endpoint-000000000a01"), null), movedReport("one")));

        AppSaves.Plan again = saves.plan("ada", request("sales"), movedReport("two"));

        assertThat(again.tools()).isEqualTo(Map.of("quvi-data", tools));
        assertThat(again.dataEndpoints()).containsExactly("endpoint-000000000a01");
        assertThat(again.bundle().files().get("index.html")).contains("two").doesNotContain("draft-host.js");
    }

    @Test
    void aDraftNamingADataEndpointOutsideTheAppsListIsRefusedUntilTheSaveNamesIt() {
        Map<String, List<String>> tools = Map.of("quvi-data", List.of("ReadDataEndpoint"));
        saves.commit(saves.planConverted("ada", new AppSaves.Request("sales", "Sales", null, null, null, tools,
                List.of("endpoint-000000000a01"), null), movedReport("one")));
        Map<String, byte[]> oneMore = movedReport("<p data-rows=\"endpoint-000000000b02\"></p>");

        assertThat(refused("ada", request("sales"), oneMore).getMessage())
                .contains("names the Data Endpoints endpoint-000000000b02,").contains("The list holds endpoint-000000000a01");

        List<String> both = List.of("endpoint-000000000a01", "endpoint-000000000b02");
        AppSaves.Plan named = saves.plan("ada",
                new AppSaves.Request("sales", "Sales", null, null, null, null, both, null), oneMore);
        assertThat(named.currentDataEndpoints()).containsExactly("endpoint-000000000a01");
        assertThat(named.dataEndpoints()).isEqualTo(both);
        saves.commit(named);
        assertThat(saves.plan("ada", request("sales"), oneMore).dataEndpoints()).isEqualTo(both);
    }

    @Test
    void anAppMadeFromAReportIsRefusedWhereItsReadWouldNotBeDeclared() {
        assertThat(refused("ada", request("copy"), movedReport("one")).getMessage()).contains("ReadDataEndpoint")
                .contains("address of the app");
        assertThat(store.liveApp("copy")).isEmpty();
    }

    @Test
    void aToolTheDraftNoLongerNamesIsNotKept() {
        save("ada", new AppSaves.Request("sales", "Sales", null, null, null, Map.of("quvi-data", List.of("ExecuteSql"))),
                draft("<p>ExecuteSql</p>"));

        assertThat(saves.plan("ada", request("sales"), draft("<p>plain</p>")).tools()).isEmpty();
    }

    @Test
    void aToolNamedUnderTwoServersOrAManifestOfTheCallersOwnIsRefused() {
        assertThat(refused("ada", new AppSaves.Request("sales", "Sales", null, null, null,
                Map.of("a", List.of("T"), "b", List.of("T"))), draft("T")).kind()).isEqualTo(AppSaves.Kind.INVALID);
        Map<String, byte[]> withManifest = draft("<p>x</p>");
        withManifest.put("manifest.json", "{}".getBytes(StandardCharsets.UTF_8));
        assertThat(refused("ada", request("sales"), withManifest).getMessage()).contains("made by the server");
    }

    @Test
    void binaryFilesAndTooManyFilesAreRefusedByTheBundleLimits() {
        Map<String, byte[]> binary = draft("<p>x</p>");
        binary.put("logo.png", new byte[] {(byte) 0x89, 'P', 0, (byte) 0xff});
        assertThat(refused("ada", request("sales"), binary).getMessage()).contains("logo.png").contains("not text");

        Map<String, byte[]> many = draft("<p>x</p>");
        for (int i = 0; i < 201; i++) {
            many.put("f" + i + ".txt", "x".getBytes(StandardCharsets.UTF_8));
        }
        assertThat(refused("ada", request("sales"), many).getMessage()).contains("more than 200 files");
        assertThat(store.liveApps()).isEmpty();
    }

    @Test
    void theEntryFileBecomesTheIndexUnlessAnIndexAlreadyCompetesForTheName() {
        Map<String, byte[]> folder = new LinkedHashMap<>();
        folder.put("dash.html", "<p>d</p>".getBytes(StandardCharsets.UTF_8));
        folder.put("app.js", "1".getBytes(StandardCharsets.UTF_8));
        assertThat(AppSaves.asBundle("dash.html", folder)).containsOnlyKeys("index.html", "app.js");

        folder.put("index.html", "<p>i</p>".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> AppSaves.asBundle("dash.html", folder)).isInstanceOf(AppSaves.Rejected.class)
                .hasMessageContaining("index.html");
    }

    @Test
    void widerReadingFollowsTheSharingRules() {
        assertThat(refused("ada", new AppSaves.Request("sales", "Sales", "ALL", null, null, null), draft("<p>a</p>")).kind())
                .isEqualTo(AppSaves.Kind.FORBIDDEN);
        assertThat(refused("ada", new AppSaves.Request("sales", "Sales", "USERS", List.of("ghost"), null, null),
                draft("<p>a</p>")).getMessage()).contains("not accounts that can be used: ghost");
        assertThat(refused("ada", new AppSaves.Request("sales", "Sales", "USERS", List.of(), null, null), draft("<p>a</p>"))
                .kind()).isEqualTo(AppSaves.Kind.INVALID);
        assertThat(refused("ada", new AppSaves.Request("sales", "Sales", "GROUPS", null, List.of(), null),
                draft("<p>a</p>")).kind()).isEqualTo(AppSaves.Kind.INVALID);

        AppSaves.Saved toBo = save("ada", new AppSaves.Request("sales", "Sales", "USERS", List.of("bo"), null, null),
                draft("<p>a</p>"));
        assertThat(toBo.visibility()).isEqualTo("USERS");
        assertThat(store.visibleTo(new PersonKey("bo"))
                .stream().map(AppStore.View::id)).contains("sales");

        // a save that does not name a range leaves the range alone
        assertThat(save("ada", request("sales"), draft("<p>b</p>")).visibility()).isEqualTo("USERS");

        AppSaves.Saved everyone = save("ops", new AppSaves.Request("ops-board", "Board", "ALL", null, null, null),
                draft("<p>o</p>"));
        assertThat(everyone.visibility()).isEqualTo("ALL");
    }

    @Test
    void savingAgainWithOtherGroupsReplacesTheWholeGroupList() {
        long sales = GroupRows.group(jdbc, "Sales");
        long platform = GroupRows.group(jdbc, "Platform");
        GroupRows.member(jdbc, sales, "ada");
        GroupRows.member(jdbc, platform, "ada");
        GroupRows.member(jdbc, sales, "bo");
        GroupRows.member(jdbc, platform, "dee");
        save("ada", toGroup(sales), draft("<p>a</p>"));
        assertThat(reads("bo")).isTrue();
        assertThat(reads("dee")).isFalse();

        AppSaves.Saved again = save("ada", toGroup(platform), draft("<p>b</p>"));

        assertThat(again.visibility()).isEqualTo("GROUPS");
        assertThat(again.shareRefused()).isNull();
        assertThat(reads("bo")).as("a member of the Group taken off the list").isFalse();
        assertThat(reads("dee")).as("a member of the Group now on the list").isTrue();

        save("ada", request("sales"), draft("<p>c</p>"));
        assertThat(reads("dee")).as("a save that names no range keeps the list").isTrue();
    }

    private static AppSaves.Request toGroup(long group) {
        return new AppSaves.Request("sales", "Sales", "GROUPS", null, List.of(String.valueOf(group)), null);
    }

    private boolean reads(String user) {
        return store.visibleTo(new PersonKey(user)).stream().anyMatch(app -> app.id().equals("sales"));
    }

    @Test
    void whatASharedAppReadsIsNamedAndAnAppOnlyItsOwnerReadsNamesNothing() {
        Map<String, List<String>> reads = Map.of("quvi-data", List.of("ReadDataEndpoint"));
        String page = "<script>const id = 'endpoint-0a1b2c3d4e5f'; window.quvi.request('tools/call', "
                + "{ name: 'ReadDataEndpoint', arguments: { endpointId: id } });</script>";
        AppSaves.Request mine = new AppSaves.Request("sales", "Sales", null, null, null, reads);
        assertThat(saves.plan("ada", mine, draft(page)).readsDataEndpoints()).containsExactly("endpoint-0a1b2c3d4e5f");
        assertThat(save("ada", mine, draft(page)).dataEndpoints()).isEmpty();
        assertThat(save("ada", new AppSaves.Request("sales", "Sales", "USERS", List.of("bo"), null, reads), draft(page))
                .dataEndpoints()).containsExactly("endpoint-0a1b2c3d4e5f");
        assertThat(save("ada", request("sales"), draft(page)).dataEndpoints())
                .as("a save that leaves the shared range alone still says it").containsExactly("endpoint-0a1b2c3d4e5f");

        AppSaves.Request calls = new AppSaves.Request("plain", "Plain", "USERS", List.of("bo"), null, null);
        assertThat(save("ada", calls, draft("<p>endpoint-0a1b2c3d4e5f</p>")).dataEndpoints())
                .as("an app that declares no data tool can read none").isEmpty();
    }
}
