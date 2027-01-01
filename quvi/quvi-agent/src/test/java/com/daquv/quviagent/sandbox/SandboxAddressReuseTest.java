package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

/**
 * incident — every call a service made for a sandbox ran docker again, each run left a process behind, and the server reached its process
 * limit (2026-12-25). Calls now share one reading of the containers, and an address that passed to another conversation's container is
 * never answered with the conversation that held it before: not after a start, not during one, not after one whose end is unknown, not
 * from a reading a start overtook, and not where another instance may start containers.
 *
 * Rule: SBX-C5
 */
class SandboxAddressReuseTest {

    private static final String ADDRESS = "10.9.0.4";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final AtomicInteger listings = new AtomicInteger();
    private final AtomicLong nanos = new AtomicLong();
    private volatile String holder = "s1";
    private volatile DockerResult startResult = new DockerResult(0, "", 0, false);
    private volatile Step onStart = () -> { };
    private volatile Step onInspect = () -> { };

    private interface Step {
        void run() throws IOException;
    }

    private final ChangeTrackingDocker docker = new ChangeTrackingDocker(new Docker() {
        @Override
        public DockerResult run(List<String> args, Duration timeout) throws IOException {
            switch (args.get(0)) {
                case "ps":
                    listings.incrementAndGet();
                    return ok("aaa\n");
                case "inspect":
                    String line = "true|" + ADDRESS + ",,|" + holder + "\n";
                    onInspect.run();
                    return ok(line);
                case "run", "start":
                    onStart.run();
                    return startResult;
                default:
                    return ok("");
            }
        }

        @Override
        public DockerResult exec(List<String> args, String stdin, Duration timeout, int maxOutputChars) {
            throw new UnsupportedOperationException();
        }

        @Override
        public DockerResult stream(List<String> args, InputStream stdin, OutputStream stdout, Duration timeout) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, String> clientEnv() {
            return Map.of();
        }
    }, nanos::get);

    private final DockerSandboxAddresses addresses = new DockerSandboxAddresses(docker, false, nanos::get);

    private static DockerResult ok(String output) {
        return new DockerResult(0, output, output.length(), false);
    }

    private void pass(Duration time) {
        nanos.addAndGet(time.toNanos());
    }

    @Test
    void manyCallsShareOneReadingUntilItIsOld() throws Exception {
        for (int i = 0; i < 100; i++) {
            assertThat(addresses.conversationAt(ADDRESS)).contains("s1");
            assertThat(addresses.conversationAt("10.9.0.99")).isEmpty();
        }
        assertThat(listings).hasValue(1);

        // 이 JVM 을 거치지 않고 바뀐 것도 정한 시간 뒤에는 보인다.
        holder = "s2";
        pass(DockerSandboxAddresses.KEEP);
        assertThat(addresses.conversationAt(ADDRESS)).contains("s2");
    }

    @Test
    void anAddressTakenOverByAStartedContainerAnswersOnlyTheNewConversation() throws Exception {
        for (List<String> start : List.of(List.of("run", "-d", "img"), List.of("start", "quring-s2"))) {
            holder = "s1";
            docker.run(List.of("rm", "-f", "x"), TIMEOUT);
            assertThat(addresses.conversationAt(ADDRESS)).contains("s1");
            onStart = () -> holder = "s2";
            docker.run(start, TIMEOUT);
            assertThat(addresses.conversationAt(ADDRESS)).contains("s2");
        }
    }

    @Test
    void aContainerThatAsksBeforeItsStartHasReturnedIsNotAnsweredFromTheEarlierReading() throws Exception {
        assertThat(addresses.conversationAt(ADDRESS)).contains("s1");
        onStart = () -> {
            holder = "s2";
            assertThat(addresses.conversationAt(ADDRESS)).contains("s2");
        };
        docker.run(List.of("start", "quring-s2"), TIMEOUT);
    }

    @Test
    void aStartWhoseEndIsUnknownKeepsNoReadingForAWhile() throws Exception {
        assertThat(addresses.conversationAt(ADDRESS)).contains("s1");
        startResult = new DockerResult(-1, "", 0, true);
        docker.run(List.of("run", "-d", "img"), TIMEOUT);
        assertThat(addresses.conversationAt(ADDRESS)).contains("s1");
        // docker 가 끊긴 뒤에 늦게 띄웠다.
        holder = "s2";
        assertThat(addresses.conversationAt(ADDRESS)).contains("s2");

        pass(ChangeTrackingDocker.UNSURE);
        int before = listings.get();
        addresses.conversationAt(ADDRESS);
        addresses.conversationAt(ADDRESS);
        assertThat(listings).hasValue(before + 1);
    }

    @Test
    void aReadingThatAStartOvertookIsNotTheAnswer() throws Exception {
        onInspect = () -> {
            onInspect = () -> { };
            holder = "s2";
            docker.run(List.of("start", "quring-s2"), TIMEOUT);
        };
        assertThat(addresses.conversationAt(ADDRESS)).contains("s2");
    }

    @Test
    void whereInstancesShareDockerNothingIsKept() throws Exception {
        DockerSandboxAddresses shared = new DockerSandboxAddresses(docker, true, nanos::get);
        assertThat(shared.conversationAt(ADDRESS)).contains("s1");
        holder = "s2";
        assertThat(shared.conversationAt(ADDRESS)).contains("s2");
    }

    @Test
    void callsAtTheSameTimeWaitForOneReadingAndAFailedOneIsNotKept() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        onInspect = () -> {
            reading.countDown();
            try {
                go.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            throw new IOException("the docker client could not be started");
        };
        CompletableFuture<Throwable> first = CompletableFuture.supplyAsync(this::failure);
        assertThat(reading.await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Throwable> second = CompletableFuture.supplyAsync(this::failure);
        go.countDown();
        assertThat(first.get(10, TimeUnit.SECONDS)).isInstanceOf(IOException.class);
        assertThat(second.get(10, TimeUnit.SECONDS)).isInstanceOf(IOException.class);

        onInspect = () -> { };
        assertThat(addresses.conversationAt(ADDRESS)).contains("s1");
    }

    private Throwable failure() {
        try {
            addresses.conversationAt(ADDRESS);
            return null;
        } catch (IOException e) {
            return e;
        }
    }
}
