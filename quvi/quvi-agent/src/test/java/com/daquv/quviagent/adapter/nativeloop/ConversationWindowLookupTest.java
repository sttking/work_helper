package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.nativeloop.SessionRestoreTest.EventCollector;
import com.daquv.quviagent.llm.common.ProviderWindowCache;
import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * invariant — a window the conversation itself could not read for its compaction threshold is recorded where Settings
 * reads it, so a model that runs without a threshold is said to.
 *
 * Rule: LLM-I29
 */
class ConversationWindowLookupTest {

    private static final String ADA = "person:ada";

    @Test
    void aWindowTheConversationCouldNotReadIsRecordedForSettings() throws Exception {
        LlmConfig config = LlmConfig.builder().url("http://127.0.0.1:1").modelName("window-" + UUID.randomUUID())
                .modelType("vllm").temperature(0).streamingDefault(false).build();
        EventCollector events = new EventCollector();
        OrchestratorSession session = new NativeLoopAdapter(new ScriptedLlm(config).thenText("hello"),
                NativeLoopSettings.DEFAULT).open(new OpenRequest("conv-window", Optional.empty(), TurnSetup.NONE,
                        Workspace.none(), McpEntry.none(), CredentialSource.none(), SandboxTier.TIER_0, ADA));
        try {
            session.events().subscribe(events);
            session.say(new UserInput("hi", ADA));
            events.awaitCompleted(1);
        } finally {
            session.close();
        }

        assertThat(ProviderWindowCache.shared().lookup(config)).get()
                .matches(ProviderWindowCache.Lookup::failed, "failed");
    }
}
