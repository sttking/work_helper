package com.daquv.quviagent.adapter.codex;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * boundary — what the adapter writes to {@code codex app-server} and what it makes of the server's words, replayed from example
 * files recorded against a real app-server. Every file under the example directory is replayed.
 * Rule: AGH-C13, AGH-I26
 */
class CodexScenarioTest {

    @TestFactory
    Stream<DynamicTest> everyExampleReplaysToItsNormalizedEvents() {
        List<String> names = AppServerScenarios.names();
        return names.stream().map(name -> DynamicTest.dynamicTest(name, () -> {
            AppServerScenarioRunner run = new AppServerScenarioRunner();
            run.run(AppServerScenarios.read(name));
        }));
    }
}
