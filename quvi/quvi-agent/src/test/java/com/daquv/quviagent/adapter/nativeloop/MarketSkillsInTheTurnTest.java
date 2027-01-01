package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.customcontext.TurnCustomContext.Item;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.runtime.tool.ProductSkills;

/**
 * invariant — a Skill picked from the market is listed under its own heading after the person's own Skills and before the
 * data server's; one whose alias a Skill ahead of it already has (Product, organization, Group, own) is not carried, so
 * the model never sees two lines of one name. Only a carried pick the turn loaded is told to the market as a use: loading the
 * Skill that hides a pick is not.
 *
 * Rule: MKT-I8, MKT-I10, MKT-A2
 */
class MarketSkillsInTheTurnTest {

    private static Item skill(String name) {
        return new Item(name, "when " + name, "BODY " + name);
    }

    @Test
    void marketSkillsStandAfterTheOwnSkillsUnderTheirHeading() {
        String slot = NativeLoopSession.customContext("", List.of(), List.of(), List.of(), List.of(),
                List.of(skill("org-one")), List.of(), List.of(skill("mine")), List.of(skill("picked")), List.of());

        assertThat(slot).contains("## User skills\n- mine: when mine\n## Market skills\n- picked: when picked");
        assertThat(slot).doesNotContain("BODY picked");
    }

    @Test
    void aPickWhoseAliasAnEarlierSkillHasIsNotCarried() {
        String product = ProductSkills.ALL.isEmpty() ? null : ProductSkills.ALL.get(0).name();
        List<Item> market = product == null ? List.of(skill("Mine"), skill("org-one"), skill("free"))
                : List.of(skill("Mine"), skill("org-one"), skill("free"), skill(product));

        List<Item> carried = NativeLoopSession.marketSkills(market, List.of(), List.of(skill("org-one")),
                List.of(), List.of(skill("mine")));

        assertThat(carried).extracting(Item::name).containsExactly("free");
    }

    @Test
    void onlyACarriedPickThatWasLoadedIsAUse() throws Exception {
        List<Long> uses = new CopyOnWriteArrayList<>();
        TurnCustomContext.Source source = new TurnCustomContext.Source() {
            @Override
            public TurnCustomContext forTurn(String initiator, Long universe) {
                return new TurnCustomContext(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(skill("mine")),
                        List.of(new Item("Mine", "when Mine", "HIDDEN", 1L), new Item("free", "when free", "FREE", 2L),
                                new Item("idle", "when idle", "IDLE", 3L)));
            }

            @Override
            public void used(String initiator, String workflowId, List<Long> marketItemIds) {
                uses.addAll(marketItemIds);
            }
        };
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenTool("s1", "Skill", Map.of("skill", "mine")).thenText("own")
                .thenTool("s2", "Skill", Map.of("skill", "mine")).thenTool("s3", "Skill", Map.of("skill", "free"))
                .thenText("both");
        TestClock clock = new TestClock(Instant.parse("2026-12-14T00:00:00Z"));
        OrchestratorSession session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT,
                new Relay(RelaySettings.DEFAULT, clock, e -> { }), e -> HttpMcpClient.stateless(e.address(), e.token()),
                clock).withCustomContext(source).open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE,
                        Workspace.none(), McpEntry.none(), CredentialSource.none(), SandboxTier.TIER_0, "bob"));
        try {
            EventLog log = new EventLog();
            session.events().subscribe(log);

            session.say(new UserInput("first"));
            log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() >= 1);
            assertThat(uses).as("the own Skill that hides a pick").isEmpty();

            session.say(new UserInput("second"));
            log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() >= 2);
            assertThat(uses).containsExactly(2L);
        } finally {
            session.close();
        }
    }
}
