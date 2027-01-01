package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * invariant — the shell's first response carries the language and theme the agent applies to the person who sent the
 * request, and the deployment's values for a request with no identity.
 *
 * Rule: UX-I16
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FirstPaintFromAgentTest {

    private static final FakeAgent AGENT = start();

    private static FakeAgent start() {
        try {
            FakeAgent agent = new FakeAgent();
            agent.settingsBody = "{\"settings\":{},\"applied\":{\"language\":\"en\",\"theme\":\"dark\"}}";
            return agent;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void agent(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", AGENT::url);
    }

    @AfterAll
    static void stop() {
        AGENT.close();
    }

    @Autowired
    TestRestTemplate http;

    private String htmlTag(String path, String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null) {
            headers.add("Authorization", authorization);
        }
        String body = http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody();
        int start = body.indexOf("<html");
        return body.substring(start, body.indexOf('>', start) + 1);
    }

    @Test
    void aSignedInPersonGetsTheirAppliedValuesOnEveryShellPath() {
        for (String path : new String[] {"/", "/session/conv-1", "/app/hello"}) {
            assertThat(htmlTag(path, "Bearer t1")).as(path).contains("lang=\"en\"").contains("data-theme=\"dark\"");
        }
    }

    @Test
    void aRequestWithoutIdentityGetsTheDeploymentValuesWithoutAskingTheAgent() {
        int before = AGENT.settingsCalls.get();

        assertThat(htmlTag("/", null)).contains("lang=\"ko\"").contains("data-theme=\"light\"");

        assertThat(AGENT.settingsCalls.get()).isEqualTo(before);
    }
}
