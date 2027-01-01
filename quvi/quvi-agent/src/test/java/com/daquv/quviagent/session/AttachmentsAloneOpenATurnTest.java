package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.SubmissionPublisher;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.SessionStore;

/**
 * incident — 2026-12 (#11640): a message of attachments alone opens the agent's turn with words naming the files, never with
 * empty words that the next turn's request carries and the provider refuses; in a conversation of several people, attachments
 * alone that call no agent are refused rather than posted as empty words with the files dropped.
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay"})
class AttachmentsAloneOpenATurnTest {

    static final List<UserInput> SAID = new CopyOnWriteArrayList<>();

    /** An orchestrator that keeps what it is told. */
    static final class KeepingAdapter implements OrchestratorAdapter {
        @Override
        public String id() {
            return "claude";
        }

        @Override
        public boolean keepsOwnSessionId() {
            return true;
        }

        @Override
        public Capabilities capabilities() {
            return new Capabilities(true, true, true, false, false, false, false, false, false, false, null);
        }

        @Override
        public OrchestratorSession open(OpenRequest request) {
            SubmissionPublisher<OrchestratorEvent> publisher = new SubmissionPublisher<>(Runnable::run, 64);
            return (OrchestratorSession) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {OrchestratorSession.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "orchestratorSessionId":
                                return "thread-" + request.sessionId();
                            case "events":
                                return publisher;
                            case "say":
                                SAID.add((UserInput) args[0]);
                                return SayMode.STARTED;
                            default:
                                if (method.getReturnType() == Optional.class) {
                                    return Optional.empty();
                                }
                                return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
                        }
                    });
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        KeepingAdapter keepingAdapter() {
            return new KeepingAdapter();
        }

        @Bean
        @Primary
        OrchestratorAdapters standingAdapters(KeepingAdapter own) {
            return new OrchestratorAdapters(List.of(own), "claude", a -> true);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void people() {
        SAID.clear();
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bob");
    }

    @Test
    void attachmentsAloneOpenTheTurnWithWordsNamingTheFiles() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        assertThat(sessions.say(id, "ada", "", null, List.of("shot-1.png", "shot-2.png")).mode()).isEqualTo("started");

        assertThat(SAID).singleElement().satisfies(input -> {
            assertThat(input.text()).isNotBlank().contains("shot-1.png", "shot-2.png");
            assertThat(input.attachments()).containsExactly("shot-1.png", "shot-2.png");
        });
        assertThat(sessions.find(id, "ada").orElseThrow().title()).isEqualTo("shot-1.png");
    }

    @Test
    void wordsWithAttachmentsGoAsTypedWithTheFilesNamedAfterThem() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        sessions.say(id, "ada", "what changed here?", null, List.of("shot-1.png"));

        assertThat(SAID).singleElement().extracting(input -> AttachedNote.read(input.text()))
                .isEqualTo(new AttachedNote.Words("what changed here?", List.of("shot-1.png")));
    }

    @Test
    void inAConversationOfSeveralPeopleAttachmentsAloneThatCallNoAgentAreRefused() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        store.addPerson(id, "bob", "Bob");

        assertThatThrownBy(() -> sessions.say(id, "ada", "", null, List.of("shot-1.png")))
                .isInstanceOf(SessionService.Rejected.class).extracting("code").isEqualTo("request.invalid");
        assertThat(SAID).isEmpty();
        assertThat(sessions.find(id, "ada").orElseThrow().title()).as("a refused message names nothing").isNull();
    }

    @Test
    void noWordsAndNoAttachmentsAreRefused() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        assertThatThrownBy(() -> sessions.say(id, "ada", " ", null, List.of()))
                .isInstanceOf(SessionService.Rejected.class).extracting("code").isEqualTo("request.invalid");
        assertThat(SAID).isEmpty();
    }
}
