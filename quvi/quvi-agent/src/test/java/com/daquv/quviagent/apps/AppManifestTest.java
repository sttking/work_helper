package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.AppsApi.AppVoice;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — 매니페스트의 id 는 디렉터리 이름이고, needs 는 이 서버가 모르는 꼴이어도 거절하지 않고 둔 채 아무에게도 보이지 않으며,
 * 서버가 만드는 매니페스트는 같은 입력이면 같은 바이트다. starters 는 한도(10개·200자·같은 문장 한 번)를 넘으면 매니페스트째 거절하고, 없으면 빈 목록이다.
 * tools 는 서버 이름마다 도구 이름의 목록이고 한 도구 이름은 모든 서버를 통틀어 한 번만 선다 — 꼴이 다르면 매니페스트째 거절한다.
 * dataEndpoints 는 앱이 CallDataEndpoint 로 부를 수 있는 Data Endpoint 의 id 목록이고 없거나 비면 선언하지 않은 것이다 — 한 id 는 한 번만
 * 서고, 꼴이 다르면 매니페스트째 거절한다.
 *
 * Rule: QAP-C1, QAP-C19
 */
class AppManifestTest {

    private final ObjectMapper json = new ObjectMapper();

    private AppManifest parse(String text, String dir) {
        return AppManifest.parse(json, text.getBytes(StandardCharsets.UTF_8), dir);
    }

    @Test
    void aManifestWithoutNeedsOrWithNullNeedsHasNoCondition() {
        assertThat(parse("{\"id\":\"hello\",\"name\":\"Hello\",\"needs\":null}", "hello").needs()).isNull();
        assertThat(parse("{\"id\":\"hello\",\"name\":\"Hello\"}", "hello").needs()).isNull();
    }

    @Test
    void aNeedsValueThisServerDoesNotUnderstandIsKeptAndSeenByNobody() {
        for (String needs : new String[] {"{}", "{\"role\":\"admin\"}", "[]", "\"x\"", "true", "0"}) {
            AppManifest manifest = parse("{\"id\":\"a\",\"name\":\"A\",\"needs\":" + needs + "}", "a");
            assertThat(manifest.needs()).as(needs).isEqualTo(needs);
            assertThat(AppNeeds.parse(json, manifest.needs()).admits(EnumSet.allOf(Role.class))).as(needs).isFalse();
        }
    }

    @Test
    void brokenManifestsAreRefusedWithAReason() {
        for (String broken : new String[] {"not json", "[]", "{\"id\":\"other\",\"name\":\"A\"}", "{\"name\":\"A\"}",
                "{\"id\":\"a\"}", "{\"id\":\"a\",\"name\":\"\"}", "{\"id\":\"a\",\"name\":1}",
                "{\"id\":\"a\",\"name\":\"A\",\"icon\":\"" + "x".repeat(65) + "\"}"}) {
            assertThatThrownBy(() -> parse(broken, "a")).as(broken).isInstanceOf(AppRejectedException.class);
        }
    }

    @Test
    void theSharedKitDirectoryIsNotAnAppId() {
        assertThatThrownBy(() -> parse("{\"id\":\"_kit\",\"name\":\"K\"}", "_kit"))
                .isInstanceOf(AppRejectedException.class);
        assertThat(parse("{\"id\":\"_probe\",\"name\":\"P\"}", "_probe").id()).isEqualTo("_probe");
    }

    private static String quoted(int count) {
        return IntStream.range(0, count).mapToObj(i -> "\"q" + i + "\"").collect(Collectors.joining(","));
    }

    @Test
    void startersAreOptionalTrimmedAndKeptInTheOrderWritten() {
        assertThat(parse("{\"id\":\"a\",\"name\":\"A\"}", "a").starters()).isEmpty();
        assertThat(parse("{\"id\":\"a\",\"name\":\"A\",\"starters\":null}", "a").starters()).isEmpty();

        AppManifest manifest = parse("{\"id\":\"a\",\"name\":\"A\",\"starters\":[\"  지난달 매출은?  \",\"Second\"]}", "a");

        assertThat(manifest.starters()).containsExactly("지난달 매출은?", "Second");
        assertThat(new String(manifest.toBytes(json), StandardCharsets.UTF_8))
                .isEqualTo("{\"id\":\"a\",\"name\":\"A\",\"starters\":[\"지난달 매출은?\",\"Second\"]}");
    }

    @Test
    void startersOverTheLimitsOrNotAListOfNonBlankDistinctStringsRefuseTheManifest() {
        for (String starters : new String[] {"[" + quoted(11) + "]", "[\"" + "x".repeat(201) + "\"]",
                "[\"same\",\" same \"]", "[\" \"]", "[1]", "[null]", "\"one\"", "{}"}) {
            assertThatThrownBy(() -> parse("{\"id\":\"a\",\"name\":\"A\",\"starters\":" + starters + "}", "a"))
                    .as(starters).isInstanceOf(AppRejectedException.class);
        }
        assertThat(parse("{\"id\":\"a\",\"name\":\"A\",\"starters\":[" + quoted(10) + "]}", "a").starters()).hasSize(10);
        assertThat(parse("{\"id\":\"a\",\"name\":\"A\",\"starters\":[\"" + "x".repeat(200) + "\"]}", "a").starters())
                .hasSize(1);
    }

    @Test
    void theManifestTheServerWritesIsStable() {
        AppManifest a = AppManifest.of("a", "A", "wave", null, null, null);

        assertThat(new String(a.toBytes(json), StandardCharsets.UTF_8)).isEqualTo("{\"id\":\"a\",\"name\":\"A\",\"icon\":\"wave\"}");
        assertThat(a.toBytes(json)).isEqualTo(AppManifest.of("a", "A", "wave", null, null, null).toBytes(json));
    }

    @Test
    void theVoiceIsKeptAsWrittenAnUnknownNameIncludedAndAnEmptyOneIsNone() {
        AppManifest both = parse("{\"id\":\"a\",\"name\":\"A\",\"voice\":{\"name\":\"Charon\",\"tone\":\"calm\"}}", "a");
        assertThat(both.voice()).isEqualTo(new AppVoice("Charon", "calm"));
        assertThat(parse(new String(both.toBytes(json), StandardCharsets.UTF_8), "a")).isEqualTo(both);
        assertThat(both.withIcon("star").voice()).isEqualTo(both.voice());

        AppManifest later = parse("{\"id\":\"a\",\"name\":\"A\",\"voice\":{\"name\":\"Later\",\"pitch\":1}}", "a");
        assertThat(later.voice()).isEqualTo(new AppVoice("Later", null));
        for (String none : List.of("null", "{}")) {
            assertThat(parse("{\"id\":\"a\",\"name\":\"A\",\"voice\":" + none + "}", "a").voice()).as(none).isNull();
        }
    }

    @Test
    void aVoiceOfAnotherShapeRefusesTheManifest() {
        for (String voice : List.of("\"Charon\"", "[]", "{\"name\":1}", "{\"tone\":\"" + "x".repeat(65) + "\"}")) {
            assertThatThrownBy(() -> parse("{\"id\":\"a\",\"name\":\"A\",\"voice\":" + voice + "}", "a"))
                    .as(voice).isInstanceOf(AppRejectedException.class);
        }
    }

    @Test
    void toolsNameEachToolOnceUnderTheServerItBelongsTo() {
        AppManifest manifest = parse("{\"id\":\"a\",\"name\":\"A\",\"tools\":{\"quvi-data\":[\"ListTables\"],"
                + "\"tickets\":[\"EditContext\",\"ListContexts\"]}}", "a");

        assertThat(manifest.tools()).containsExactly(Map.entry("quvi-data", List.of("ListTables")),
                Map.entry("tickets", List.of("EditContext", "ListContexts")));
        assertThat(new String(manifest.toBytes(json), StandardCharsets.UTF_8)).isEqualTo("{\"id\":\"a\",\"name\":\"A\","
                + "\"tools\":{\"quvi-data\":[\"ListTables\"],\"tickets\":[\"EditContext\",\"ListContexts\"]}}");
        assertThat(parse("{\"id\":\"a\",\"name\":\"A\"}", "a").tools()).isEmpty();
    }

    @Test
    void toolsOfAnotherShapeRefuseTheManifest() {
        String many = IntStream.range(0, 201).mapToObj(i -> "\"t" + i + "\"").collect(Collectors.joining(","));
        for (String tools : new String[] {"[]", "\"quvi-data\"", "{\"quvi-data\":\"ListTables\"}", "{\"quvi-data\":[1]}",
                "{\"quvi-data\":[\"a b\"]}", "{\"bad server\":[\"X\"]}", "{\"quvi-data\":[\"X\"],\"tickets\":[\"X\"]}",
                "{\"quvi-data\":[" + many + "]}"}) {
            assertThatThrownBy(() -> parse("{\"id\":\"a\",\"name\":\"A\",\"tools\":" + tools + "}", "a"))
                    .as(tools).isInstanceOf(AppRejectedException.class);
        }
    }

    @Test
    void dataEndpointsNameEachIdOnceAndNoneDeclaredIsNotWrittenBack() {
        AppManifest manifest = parse("{\"id\":\"a\",\"name\":\"A\",\"tools\":{\"quvi-data\":[\"CallDataEndpoint\"]},"
                + "\"dataEndpoints\":[\"endpoint-0a1\",\"ep2\"]}", "a");

        assertThat(manifest.dataEndpoints()).containsExactly("endpoint-0a1", "ep2");
        assertThat(new String(manifest.toBytes(json), StandardCharsets.UTF_8)).isEqualTo("{\"id\":\"a\",\"name\":\"A\","
                + "\"tools\":{\"quvi-data\":[\"CallDataEndpoint\"]},\"dataEndpoints\":[\"endpoint-0a1\",\"ep2\"]}");
        for (String none : new String[] {"", ",\"dataEndpoints\":null", ",\"dataEndpoints\":[]"}) {
            AppManifest undeclared = parse("{\"id\":\"a\",\"name\":\"A\"" + none + "}", "a");
            assertThat(undeclared.dataEndpoints()).as(none).isEmpty();
            assertThat(new String(undeclared.toBytes(json), StandardCharsets.UTF_8)).as(none)
                    .isEqualTo("{\"id\":\"a\",\"name\":\"A\"}");
        }
    }

    @Test
    void dataEndpointsOfAnotherShapeRefuseTheManifest() {
        String many = IntStream.range(0, 201).mapToObj(i -> "\"endpoint-" + i + "\"").collect(Collectors.joining(","));
        for (String ids : new String[] {"{}", "\"endpoint-1\"", "[1]", "[\"\"]", "[\"a b\"]", "[\"x\",\"x\"]", "[" + many + "]"}) {
            assertThatThrownBy(() -> parse("{\"id\":\"a\",\"name\":\"A\",\"dataEndpoints\":" + ids + "}", "a"))
                    .as(ids).isInstanceOf(AppRejectedException.class);
        }
    }
}
