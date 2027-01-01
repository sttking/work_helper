package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — a delivery is listed only to an app that runs deliveries, with its domain's target and authentication and without the
 * address quring reads its package from; its stages are taken only after the person approved it and until a final one, and they
 * outlive the call's own wait for a result, so its creator reads how a package sent later ended.
 *
 * Rule: RD-I34, RD-C4, RD-I18
 */
@SpringBootTest
class ShipSendQueueTest {

    @Autowired
    private QuringPcCallRepository repository;
    @Autowired
    private LongTexts texts;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    private final SessionOwners owners = mock(SessionOwners.class);
    private final Instant[] now = {Instant.parse("2026-12-22T00:00:00Z")};
    private PcCalls calls;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_pc_call");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'pc_call'");
        PcCallTargets targets = (server, domain) -> PcCalls.SHIP.equals(server) && "acme".equals(domain)
                ? new PcCallTargets.Target(JsonMappers.DEFAULT.createObjectNode().put("host", "10.0.0.5").put("dir", "~/release")
                .putNull("jumpHost"), "key") : null;
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now[0];
            }
        };
        calls = new PcCalls(repository, texts, owners, mock(SessionStore.class), mock(NativeLinks.class), mock(AuditLog.class), clock,
                targets, () -> AppNotices.NONE, new PcCallFiles(), PcCallUses.ALL);
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
    }

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactions).execute(s -> work.get());
    }

    private String delivery() {
        return tx(() -> calls.create(new PcCalls.NewCall("s1", "maker", "packager", PcCalls.SHIP_SEND, "acme",
                JsonMappers.DEFAULT.createObjectNode().put("url", "https://packager.example/files/p1?t=secret").put("sha256", "a".repeat(64))
                        .put("size", 1234).put("name", "release.tar").put("tag", "v1.2.3"),
                false, null, List.of(ShipSends.CAPABILITY))));
    }

    private PcCalls.Reported report(String id, String stage) {
        return tx(() -> calls.report(id, "maker", new PcCallApi.ShipReport(stage, "laptop", "FAILED".equals(stage) ? "no route" : null,
                "DONE".equals(stage) ? Boolean.TRUE : null, null, null)));
    }

    @Test
    void aDeliveryIsListedOnlyToAnAppThatRunsOne_withItsDomainsTargetAndWithoutThePackagesAddress() {
        String id = delivery();

        assertThat(tx(() -> calls.pending("maker", Set.of("net", "secret", "seal", "remote")))).isEmpty();
        List<PcCallApi.Pending> listed = tx(() -> calls.pending("maker", Set.of("remote", "ship")));
        assertThat(listed).hasSize(1);
        PcCallApi.Pending p = listed.get(0);
        assertThat(p.id()).isEqualTo(id);
        assertThat(p.kind()).as("its creator").isEqualTo("packager");
        assertThat(p.domain()).isEqualTo("acme");
        assertThat(p.tool()).isEqualTo(PcCalls.SHIP_SEND);
        assertThat(p.auto()).isFalse();
        assertThat(p.auth()).isEqualTo("key");
        assertThat(p.target().toString()).isEqualTo("{\"host\":\"10.0.0.5\",\"dir\":\"~/release\",\"jumpHost\":null}");
        assertThat(p.args().toString()).doesNotContain("url").doesNotContain("secret").contains("\"name\":\"release.tar\"");
    }

    @Test
    void aStageIsTakenOnlyAfterTheApproval_andNotAfterAFinalOne() {
        String id = delivery();
        assertThat(report(id, "DOWNLOADING")).as("not approved yet").isEqualTo(PcCalls.Reported.NOT_FOUND);
        assertThat(tx(() -> calls.decision(id, "maker", true, "laptop", null))).contains(new PcCallApi.Decided(true));

        assertThat(report(id, "DOWNLOADING")).isEqualTo(PcCalls.Reported.TAKEN);
        assertThat(report(id, "SENT")).isEqualTo(PcCalls.Reported.BAD);
        assertThat(tx(() -> calls.report(id, "someone-else", new PcCallApi.ShipReport("DONE", "pc", null, true, null, null))))
                .isEqualTo(PcCalls.Reported.NOT_FOUND);
        assertThat(tx(() -> calls.report(id, "maker", new PcCallApi.ShipReport("UPLOADING", "laptop", null, null, 4096L, 4096L))))
                .isEqualTo(PcCalls.Reported.TAKEN);
        assertThat(report(id, "FAILED")).isEqualTo(PcCalls.Reported.TAKEN);
        assertThat(report(id, "DONE")).as("the record does not move again").isEqualTo(PcCalls.Reported.SETTLED);

        PcCallApi.ShipStage stage = tx(() -> calls.state(id, "packager", "s1")).orElseThrow().ship();
        assertThat(stage.stage()).isEqualTo("FAILED");
        assertThat(stage.device()).isEqualTo("laptop");
        assertThat(stage.error()).isEqualTo("no route");
        assertThat(stage.resumedFrom()).isEqualTo(4096L);
    }

    @Test
    void aPackageSentLaterIsReportedAfterTheCallStoppedWaitingForItsResult_andItsCreatorReadsBoth() {
        String id = delivery();
        tx(() -> calls.decision(id, "maker", true, "laptop", null));
        report(id, "DOWNLOADING");
        report(id, "DOWNLOADED");
        now[0] = now[0].plus(PcCalls.RESULT_WAIT).plusSeconds(1);
        tx(calls::expire);

        assertThat(report(id, "UPLOADING")).as("the VPN was on: the report comes late").isEqualTo(PcCalls.Reported.TAKEN);
        assertThat(report(id, "DONE")).isEqualTo(PcCalls.Reported.TAKEN);

        PcCallApi.State state = tx(() -> calls.state(id, "packager", "s1")).orElseThrow();
        assertThat(state.status()).isEqualTo("failed");
        assertThat(state.result().path("noResult").asBoolean()).isTrue();
        assertThat(state.ship().stage()).isEqualTo("DONE");
        assertThat(state.ship().remoteVerified()).isTrue();
        assertThat(state.ship().error()).isNull();
    }
}
