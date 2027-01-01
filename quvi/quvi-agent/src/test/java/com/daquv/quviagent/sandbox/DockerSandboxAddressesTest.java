package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * invariant — a container is found by an address it holds only while it runs, each address answers one conversation or none (two
 * containers on one address answer none), the address is compared as an address (an IPv6 in either spelling), no name is resolved,
 * and a runtime that does not answer or lists too much to read is told, not read as "none".
 *
 * Rule: SBX-C5
 */
class DockerSandboxAddressesTest {

    private static final String PS = "ps";

    private final List<List<String>> calls = new ArrayList<>();
    private DockerResult listed = new DockerResult(0, "", 0, false);
    private DockerResult inspected = new DockerResult(0, "", 0, false);

    private final Docker docker = new Docker() {
        @Override
        public DockerResult run(List<String> args, Duration timeout) {
            calls.add(args);
            return PS.equals(args.get(0)) ? listed : inspected;
        }

        @Override
        public DockerResult exec(List<String> args, String stdin, Duration timeout, int maxOutputChars) {
            throw new UnsupportedOperationException();
        }

        @Override
        public DockerResult stream(List<String> args, InputStream stdin, OutputStream stdout, Duration timeout)
                throws IOException {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, String> clientEnv() {
            return Map.of();
        }
    };

    private void containers(String ids, String lines) {
        listed = new DockerResult(0, ids, ids.length(), false);
        inspected = new DockerResult(0, lines, lines.length(), false);
    }

    private DockerSandboxAddresses finder() {
        return new DockerSandboxAddresses(new ChangeTrackingDocker(docker), false);
    }

    @Test
    void aRunningContainersAddressAnswersItsConversationFromTheLabel() throws Exception {
        containers("aaa\nbbb\n", "true|10.9.0.4,,|s1\ntrue|10.9.0.5,,|s2\n");

        assertThat(finder().conversationAt("10.9.0.5")).contains("s2");
        assertThat(finder().conversationAt("10.9.0.9")).isEmpty();
        assertThat(calls.get(0)).contains("label=" + ContainerArgs.LABEL_SESSION, "status=running");
    }

    @Test
    void aContainerThatStoppedAfterTheListIsNotAnswered() throws Exception {
        containers("aaa\n", "false|10.9.0.4,,|s1\n");

        assertThat(finder().conversationAt("10.9.0.4")).isEmpty();
    }

    @Test
    void anAddressOnAnyOfTheContainersNetworksMatches() throws Exception {
        containers("aaa\n", "true|10.9.0.4,,172.20.0.7,,|s1\n");

        assertThat(finder().conversationAt("172.20.0.7")).contains("s1");
    }

    @Test
    void anIpv6IsComparedAsAnAddressNotAsText() throws Exception {
        containers("aaa\n", "true|,fd00:0:0:0:0:0:0:5,|s1\n");

        assertThat(finder().conversationAt("FD00::5")).contains("s1");
        assertThat(finder().conversationAt("fd00::6")).isEmpty();
    }

    @Test
    void anAddressHeldByTwoConversationsAnswersNone() throws Exception {
        containers("aaa\nbbb\n", "true|10.9.0.4,,|s1\ntrue|10.9.0.4,,|s2\n");

        assertThat(finder().conversationAt("10.9.0.4")).isEmpty();
    }

    @Test
    void noRunningContainerAsksNoInspect() throws Exception {
        containers("", "");

        assertThat(finder().conversationAt("10.9.0.4")).isEmpty();
        assertThat(calls).hasSize(1);
    }

    @Test
    void aNameIsNotAnAddressAndNothingIsAsked() throws Exception {
        containers("aaa\n", "true|10.9.0.4,,|s1\n");

        assertThat(finder().conversationAt("host.example")).isEmpty();
        assertThat(finder().conversationAt("be.ef")).isEmpty();
        assertThat(calls).isEmpty();
    }

    @Test
    void aRuntimeThatFailsOrIsCutShortIsUnavailableNotNone() {
        listed = new DockerResult(1, "Cannot connect to the Docker daemon", 40, false);
        assertThatThrownBy(() -> finder().conversationAt("10.9.0.4")).isInstanceOf(SandboxUnavailableException.class);

        listed = new DockerResult(0, "aaa\n", 4, false);
        inspected = new DockerResult(0, "true|10.9.0.4,,|s1\n", 1_000_000, false);
        assertThatThrownBy(() -> finder().conversationAt("10.9.0.4")).isInstanceOf(SandboxUnavailableException.class);
    }
}
