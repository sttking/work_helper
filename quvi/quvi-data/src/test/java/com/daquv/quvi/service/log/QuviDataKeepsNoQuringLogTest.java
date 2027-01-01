package com.daquv.quvi.service.log;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.LogSourceProperties;
import com.daquv.quvi.config.LogSourceProperties.LogSourceEntry;
import com.daquv.quvi.config.LogSourceProperties.Transport;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — quvi-data is a data server, and the log of the quring conversation server is not its to keep: its registered log
 * sources are its own and web_quvi's alone, a push that names a quring source is refused, and GetLog's schema offers no such
 * source. quring reads its own log with its own tool.
 *
 * Rule: OBS-I13
 */
class QuviDataKeepsNoQuringLogTest {

    private static final Path YML = Path.of("src/main/resources/application.yml");
    private static final Path TOOLS = Path.of("src/main/resources/seed/tools.yaml");

    @SuppressWarnings("unchecked")
    private static List<LogSourceEntry> registeredSources() throws Exception {
        Map<String, Object> root;
        try (Reader r = Files.newBufferedReader(YML, StandardCharsets.UTF_8)) {
            root = new Yaml().load(r);
        }
        Map<String, Object> logSources = (Map<String, Object>) ((Map<String, Object>) root.get("quvi")).get("log-sources");
        return ((List<Map<String, Object>>) logSources.get("sources")).stream()
                .map(s -> new LogSourceEntry((String) s.get("name"), Transport.valueOf((String) s.get("transport")),
                        (String) s.get("description")))
                .toList();
    }

    @Test
    void theRegisteredLogSourcesAreQuviDatasAndWebQuvisOnly() throws Exception {
        assertThat(registeredSources()).extracting(LogSourceEntry::name).containsExactly("quvi", "web_quvi");
    }

    @Test
    void aPushThatNamesAQuringSourceIsRefusedAndNothingIsHeld() throws Exception {
        LogSourceProperties props = new LogSourceProperties(100, 2_000_000, registeredSources());
        LogRingBuffer ring = new LogRingBuffer();
        LogSourceService service = new LogSourceService(props, new InstanceIdProvider("test"), ring);

        assertThat(service.ingest("quring_agent", List.of("TURN FAILED workflow=w1"))).isEqualTo(-1);
        assertThat(service.ingest("quring_web", List.of("a line"))).isEqualTo(-1);

        assertThat(ring.size("quring_agent")).isZero();
        assertThat(service.read(new LogSourceService.LogReadRequest("quring_agent", null), 1000).error())
                .contains("Log source not found");
    }

    @Test
    void getLogsSourceNameOffersNoQuringSource() throws Exception {
        String tools = Files.readString(TOOLS, StandardCharsets.UTF_8);
        int get = tools.indexOf("  - name: GetLog\n");
        int next = tools.indexOf("\n  - name: ", get + 1);
        String getLog = tools.substring(get, next);

        assertThat(getLog).contains("\"enum\": [\"quvi\", \"web_quvi\"]").doesNotContain("quring");
    }
}
