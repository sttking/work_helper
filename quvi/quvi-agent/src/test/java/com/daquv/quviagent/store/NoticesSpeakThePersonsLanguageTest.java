package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.coordination.AgentInstance;

/**
 * invariant — a notice this agent writes into a conversation is said in the screen language of the person whose turn it is; what
 * somebody else said stands as they said it.
 *
 * Rule: UX-I18
 */
@SpringBootTest
class NoticesSpeakThePersonsLanguageTest {

    private static final String ADA = "person:ada";
    private static final String BOB = "person:bob";

    @Autowired
    private QuringSessionRepository sessions;
    @Autowired
    private QuringWorkflowRepository workflows;
    @Autowired
    private QuringNodeRepository nodes;
    @Autowired
    private QuringSessionMemberRepository members;
    @Autowired
    private QuringEventRepository events;
    @Autowired
    private QuringGenerationRepository generations;
    @Autowired
    private QuringTextStoreRepository texts;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private DbSessionStore store;

    @BeforeEach
    void adaReadsEnglishAndBobKorean() {
        store = new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts, transactionManager,
                Clock.systemUTC(), new AgentInstance("notices", "boot-notices"));
        store.languageOf(person -> person.equals(ADA) ? "en" : "ko");
    }

    @Test
    void messagesThatDidNotReachTheAgentAreToldInTheLanguageOfWhoeverSentThem() {
        assertThat(told(ADA, turn -> OrchestratorEvent.Notice.warn(turn, "notice.untaken", "count", 2)))
                .isEqualTo("2 message(s) sent while the turn ran did not reach the agent. Send them again if they still matter.");
        assertThat(told(BOB, turn -> OrchestratorEvent.Notice.warn(turn, "notice.untaken", "count", 2)))
                .isEqualTo("답하는 동안 보낸 메시지 2개가 에이전트에게 전달되지 않았습니다. 아직 필요하면 다시 보내 주세요.");
    }

    @Test
    void whatTheOrchestratorSaidStandsAsItCame() {
        assertThat(told(BOB, turn -> new OrchestratorEvent.Notice(turn, "warn", "its own words"))).isEqualTo("its own words");
    }

    private String told(String person, Function<String, OrchestratorEvent.Notice> notice) {
        String session = "s-" + UUID.randomUUID();
        String turn = "turn-" + UUID.randomUUID();
        List<OrchestratorEvent> seen = new ArrayList<>();
        store.open(session, null, "nativeloop", person);
        WorkflowLog log = store.beginWorkflow(session, turn, person, seen::add);
        log.emit(new OrchestratorEvent.WorkflowStarted(turn));
        log.emit(notice.apply(turn));
        return seen.stream().filter(OrchestratorEvent.Notice.class::isInstance).map(OrchestratorEvent.Notice.class::cast)
                .map(OrchestratorEvent.Notice::message).findFirst().orElseThrow();
    }
}
