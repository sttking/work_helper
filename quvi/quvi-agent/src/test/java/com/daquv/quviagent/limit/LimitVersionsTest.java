package com.daquv.quviagent.limit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: what the organization's limits were at an earlier time can be read later — each change keeps the whole limit as it
 * stood after it, a change that alters nothing keeps none, a refused one saves neither the change nor a version, of two that
 * overlap only one is saved, a limit first changed later is told as not recorded, and an Audit Log line with a Basis names the
 * number then in force. Only a person who reads every line opens it, and nobody changes it.
 *
 * Rule: BND-I3, BND-I5, BND-C2
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
class LimitVersionsTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private LimitVersions versions;
    @Autowired
    private PcFileSettings pcFiles;
    @Autowired
    private AuditLog audit;
    @Autowired
    private List<SettingArea> areas;

    @BeforeEach
    void seed() {
        TestPermissions.clear(jdbc);
        jdbc.update("DELETE FROM quring_audit_log");
        jdbc.update("DELETE FROM quring_limit_version");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'limit_version'");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'pcFiles.%'");
        TestPermissions.role(jdbc, "root", "SYSTEM_ADMIN");
        TestPermissions.role(jdbc, "aud", "AUDITOR");
        TestPermissions.role(jdbc, "uma", "UNIVERSE_ADMIN");
    }

    @Test
    void theLimitOfAnEarlierTimeIsReadAsItStoodThen() throws Exception {
        pcFiles.change("root", new PcFileSettings.Patch(true, null, null));
        Instant tuesday = Instant.now();
        Thread.sleep(5);
        pcFiles.add("root", PcFileSettings.Added.BLOCKED, "*.pst");
        versions.change(LimitKind.BOX_SWITCH, "box-1", "root", new Counter()::next, () -> null);

        JsonNode then = detail("aud", tuesday.toString());
        assertThat(then.path("version").asLong()).isEqualTo(1);
        assertThat(then.path("limits")).hasSize(1);
        assertThat(then.at("/limits/0/limit").asText()).isEqualTo("pc-files");
        assertThat(then.at("/limits/0/changedBy").asText()).isEqualTo("root");
        assertThat(then.at("/limits/0/content/on").asBoolean()).isTrue();
        assertThat(then.at("/limits/0/content/blocked")).as("the later block is not in it").isEmpty();
        assertThat(then.path("notRecorded")).as("first changed later").hasSize(1);
        assertThat(then.at("/notRecorded/0/target").asText()).isEqualTo("box-1");

        JsonNode now = detail("aud", "3");
        assertThat(now.path("limits")).hasSize(2);
        assertThat(now.toString()).contains("*.pst");
        assertThat(now.path("notRecorded")).isEmpty();
    }

    @Test
    void whatChangesNothingOrIsRefusedKeepsNoVersion() {
        pcFiles.change("root", new PcFileSettings.Patch(false, null, null));
        assertThat(versions.current()).as("off already").isZero();

        String refused = versions.change(LimitKind.PC_FILES, LimitKind.DEPLOYMENT, "root", new Counter()::next, () -> {
            holdOnly();
            return "no";
        });
        assertThat(refused).isEqualTo("no");
        assertThat(versions.current()).isZero();
        assertThat(pcFiles.get().heldOnly()).as("the refused write is not saved").isFalse();
    }

    @Test
    void ofTwoOverlappingChangesTheLaterIsRefusedAndTheVersionHoldsWhatIsSaved() {
        AtomicInteger reads = new AtomicInteger();
        assertThatThrownBy(() -> versions.change(LimitKind.PC_FILES, LimitKind.DEPLOYMENT, "root", () -> {
            PcFileSettings.Policy read = pcFiles.get();
            if (reads.incrementAndGet() == 2) {
                CompletableFuture.runAsync(() -> pcFiles.add("aud", PcFileSettings.Added.BLOCKED, "*.pst")).join();
            }
            return read;
        }, () -> {
            holdOnly();
            return null;
        })).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(pcFiles.get().heldOnly()).as("the later change is not saved").isFalse();
        LimitVersions.State now = versions.at(versions.current());
        assertThat(now.standing()).singleElement().satisfies(v -> {
            assertThat(v.changedBy()).isEqualTo("aud");
            assertThat(v.content().path("blocked").toString()).isEqualTo("[\"*.pst\"]");
            assertThat(v.content().path("heldOnly").asBoolean()).isFalse();
        });
    }

    @Test
    void aLineWithABasisNamesTheNumberInForce() {
        pcFiles.change("root", new PcFileSettings.Patch(true, null, null));
        AuditEntry line = new AuditEntry(Instant.now(), "s1", null, "ada", AuditEntry.Action.PC_CALL, "pc-call:x", null, "approved",
                null, null);
        audit.record(line.because(AuditEntry.Basis.PERSON));
        audit.record(new AuditEntry(Instant.now(), null, null, "ada", AuditEntry.Action.LOGIN, "password", null, "OK", null, null));

        assertThat(jdbc.queryForList("SELECT limit_version FROM quring_audit_log WHERE verb = 'PC_CALL'", Long.class)).containsExactly(1L);
        assertThat(jdbc.queryForList("SELECT limit_version FROM quring_audit_log WHERE verb = 'LOGIN'", Long.class))
                .containsExactly((Long) null);
    }

    @Test
    void onlyWhoReadsEveryLineOpensItAndNobodyChangesIt() {
        assertThat(area().mayRead("root")).isTrue();
        assertThat(area().mayRead("aud")).isTrue();
        assertThat(area().mayRead("uma")).as("a Universe Admin reads only some lines").isFalse();
        assertThat(area().mayEdit("root")).isFalse();
        for (String wrong : List.of("9", "last tuesday")) {
            assertThatThrownBy(() -> area().detail("aud", wrong)).isInstanceOf(SettingRefusal.class);
        }
    }

    private void holdOnly() {
        jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                + " VALUES ('pcFiles.heldOnly', 'true', 'root', CURRENT_TIMESTAMP)");
    }

    private SettingArea area() {
        return areas.stream().filter(a -> a.name().equals("limits")).findFirst().orElseThrow();
    }

    private JsonNode detail(String person, String id) {
        return JsonMappers.DEFAULT.valueToTree(area().detail(person, id));
    }

    /** 읽을 때마다 다른 내용 — 바뀐 한도 노릇. */
    private static final class Counter {
        private int n;

        Map<String, Object> next() {
            return Map.of("n", n++);
        }
    }
}
