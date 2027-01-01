package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;

/**
 * boundary — the check of a PC's folder hold is always put to the person, on their own PC only, and only by an app that can do it;
 * it carries no path and no command. Its outcome and its refusal come to the conversation by themselves, and speak of no sandbox
 * command. With no app linked, or in a conversation that is not the person's, nothing is requested.
 *
 * Rule: PCF-C7, SHL-C11
 */
@SpringBootTest
class CheckPcFolderHoldTest {

    private static final Instant START = Instant.parse("2026-12-21T00:00:00Z");

    @Autowired
    private QuringPcCallRepository repository;
    @Autowired
    private LongTexts texts;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final NativeLinks links = mock(NativeLinks.class);
    private final List<String> told = new CopyOnWriteArrayList<>();
    private PcCalls calls;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_pc_call");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'pc_call'");
        Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        SessionOwners owners = mock(SessionOwners.class);
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
        Supplier<AppNotices> notices = () -> (sessionId, owner, text) -> told.add(text);
        calls = new PcCalls(repository, texts, owners, mock(SessionStore.class), links, mock(AuditLog.class), clock,
                PcCallTargets.NONE, notices);
        when(links.devicesAnywhere("maker")).thenReturn(List.of(new NativeLinks.Device("maker", "laptop", "0.5.1", START)));
        when(links.devicesAnywhere("other")).thenReturn(List.of(new NativeLinks.Device("other", "desk", "0.5.1", START)));
    }

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactions).execute(s -> work.get());
    }

    private String ask(String person) {
        return tx(() -> new CheckPcFolderHoldTool(() -> calls, links, person, "s1")
                .execute(null, "call", CheckPcFolderHoldTool.NAME, Map.of("path", "C:\\somewhere")));
    }

    private PcCallApi.Pending waiting() {
        List<PcCallApi.Pending> waiting = tx(() -> calls.pending("maker", Set.of("hold-check")));
        assertThat(waiting).hasSize(1);
        return waiting.get(0);
    }

    @Test
    void itWaitsForThePersonInAnAppThatCanDoIt_andCarriesNothingToRun() {
        assertThat(ask("maker")).contains("laptop").contains("0.5.1");

        assertThat(tx(() -> calls.pending("maker", Set.of("remote", "secret")))).as("an app that cannot do it").isEmpty();
        PcCallApi.Pending call = waiting();
        assertThat(call.toString()).contains(PcCalls.PC_HOLD_CHECK).doesNotContain("somewhere");
        assertThat(repository.findById(repository.findAll().get(0).getCallId())).get()
                .satisfies(c -> assertThat(c.isRunUnasked()).isFalse());
    }

    @Test
    void theOutcomeComesToTheConversationOnce() {
        ask("maker");
        String id = repository.findAll().get(0).getCallId();
        tx(() -> calls.decide(id, "maker", true, "laptop", null));
        tx(() -> calls.result(id, "maker", new PcCallApi.Result(true, 0, "{\"holds\": true}", null, null)));

        now.set(START.plus(Duration.ofSeconds(61)));
        tx(() -> calls.expire());
        tx(() -> calls.expire());

        assertThat(told).singleElement().satisfies(t -> assertThat(t).startsWith(OpenableAddresses.appNotice())
                .contains("\"holds\": true").contains("기기 laptop").doesNotContain("ssh").doesNotContain("도메인"));
    }

    @Test
    void aRefusalComesAtOnceWithThePersonsWords() {
        ask("maker");
        String id = repository.findAll().get(0).getCallId();

        tx(() -> calls.decide(id, "maker", false, "laptop", "지금은 안 돼요"));

        assertThat(told).singleElement().satisfies(t -> assertThat(t).contains("[거절]").contains("지금은 안 돼요").doesNotContain("ssh"));
    }

    @Test
    void nothingIsRequestedWithNoAppLinkedOrInAConversationOfAnother() {
        when(links.devicesAnywhere("maker")).thenReturn(List.of());

        assertThat(ask("maker")).contains("PRECONDITION_NOT_MET");
        assertThat(ask("other")).contains("PRECONDITION_NOT_MET");
        assertThat(repository.findAll()).isEmpty();
    }
}
