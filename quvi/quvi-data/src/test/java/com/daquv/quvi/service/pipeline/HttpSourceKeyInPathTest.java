package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.service.pipeline.HttpSourceRetryTest.ScriptedEgress;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a source key sent in the address path is filled only at the call, and a run's failure reason never holds
 * it: an egress error that quotes the called address and a source answer that echoes the key both show its place
 * masked. A cursor value that carries the key's mark is sent as written, never filled with the key.
 * Rule: DP-I9
 */
class HttpSourceKeyInPathTest {

    private static final String KEY = "s3cret key/42";

    private static HttpSourceFetcher fetcher(ScriptedEgress egress) {
        return new HttpSourceFetcher(egress, new ObjectMapper(), ms -> { }, 10, 1000, 1);
    }

    private static HttpSource source(String url) {
        return new HttpSource("GET", url, null, null, null, KeyPlacement.PATH, null, null, "items", null, null);
    }

    @Test
    void theKeyFillsItsPlaceInThePathAtTheCall() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "{\"items\":[{\"a\":1}]}"});

        fetcher(egress).fetch(source("https://api.example.com/${key}/json/items"), KEY,
                new RunVariables(LocalDate.of(2026, 12, 12), null), (p, b) -> { });

        assertThat(egress.urls).containsExactly("https://api.example.com/s3cret%20key%2F42/json/items");
    }

    @Test
    void aFailureQuotingTheAddressMasksTheKey() {
        ScriptedEgress egress = new ScriptedEgress();
        for (int i = 0; i < HttpSourceFetcher.ATTEMPTS; i++) {
            egress.script.add(new IOException("egress request failed: https://api.example.com/s3cret%20key%2F42/json"));
        }

        assertThatThrownBy(() -> fetcher(egress).fetch(source("https://api.example.com/${key}/json"), KEY,
                new RunVariables(LocalDate.of(2026, 12, 12), null), (p, b) -> { }))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("https://api.example.com/***/json")
                .hasMessageNotContaining("s3cret");
    }

    @Test
    void aSourceAnswerEchoingTheKeyIsMasked() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{401, "{\"error\":\"key s3cret key/42 is not registered\"}"});

        assertThatThrownBy(() -> fetcher(egress).fetch(source("https://api.example.com/${key}/json"), KEY,
                new RunVariables(LocalDate.of(2026, 12, 12), null), (p, b) -> { }))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("HTTP 401")
                .hasMessageNotContaining("s3cret");
    }

    @Test
    void aCursorCarryingTheKeyMarkIsNotFilledWithTheKey() {
        ScriptedEgress egress = new ScriptedEgress();
        egress.script.add(new Object[]{200, "{\"items\":[]}"});

        fetcher(egress).fetch(source("https://api.example.com/${key}/since/${cursor}"), KEY,
                new RunVariables(LocalDate.of(2026, 12, 12), "${key}"), (p, b) -> { });

        assertThat(egress.urls.get(0)).endsWith("/since/${key}").containsOnlyOnce("s3cret");
    }
}
