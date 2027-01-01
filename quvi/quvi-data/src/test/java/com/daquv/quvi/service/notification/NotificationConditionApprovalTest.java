package com.daquv.quvi.service.notification;

import com.daquv.quvi.dto.notification.NotificationConditionRequest;
import com.daquv.quvi.dto.notification.NotificationRecipientRequest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 받는 곳의 SQL 조건은 승인된 SELECT 만 쓰인다. 새로 걸기·고치기·빼기가 모두 요청이고, 요청한 사람이 아닌
 * 운영자가 승인해야 바뀐다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>새 조건은 승인 전까지 쓰이는 정의가 없다. 요청한 사람은 자기 요청을 승인하지 못한다.</li>
 *   <li>고치기·빼기 요청이 승인을 기다리는 동안 쓰이는 정의는 그대로다.</li>
 *   <li>SELECT 하나가 아닌 SQL, 요청한 사람의 신원으로 돌지 않는 SQL 은 요청으로 서지 않는다.</li>
 *   <li>승인은 승인자가 본 요청에 묶인다 — 그 사이 거두고 다시 올린 요청은 그 승인으로 켜지지 않는다.</li>
 *   <li>승인된 조건이 남은 받는 곳은 지워지지 않는다 — 지우고 같은 이름으로 다시 만들어 승인 없이 조건을 빼는 길이 없다.</li>
 *   <li>승인된 조건이 남은 받는 곳은 이름도 바뀌지 않는다 — 이름을 바꾸고 옛 이름으로 새로 만드는 것도 같은 길이다.</li>
 * </ul>
 */
class NotificationConditionApprovalTest {

    private static final Long UNIVERSE = 7L;
    private static final String SQL = "SELECT 1 FROM sales WHERE drop_pct > 15";

    private final Map<String, String> store = new HashMap<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-29T01:00:00Z"));
    private NotificationConditionRunner runner;
    private DbSourceService db;
    private NotificationSettingsService service;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(eq(TextStoreEntityType.NOTIFICATION), anyString(), anyString()))
                .thenAnswer(inv -> store.get(inv.getArgument(1) + "/" + inv.getArgument(2)));
        doAnswer(inv -> store.put(inv.getArgument(1) + "/" + inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(eq(TextStoreEntityType.NOTIFICATION), anyString(), anyString(), anyString());
        NamedLock lock = new NamedLock(mock(SchedulerLockRepository.class), mock(LeaseService.class),
                mock(PlatformTransactionManager.class)) {
            @Override
            public <T> T inLock(String lockName, Supplier<T> work) {
                return work.get();
            }
        };
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE);
        runner = mock(NotificationConditionRunner.class);
        when(runner.check(anyString(), anyString(), any(), anyBoolean()))
                .thenReturn(new NotificationConditionRunner.Check(true, 1, false, null));
        db = mock(DbSourceService.class);
        when(db.savedCoordinateForTurn(anyString(), any())).thenReturn(3L);
        McpServerVersionService mcp = mock(McpServerVersionService.class);
        when(mcp.catalog()).thenReturn(new McpServerVersionService.Catalog(false, List.of()));
        NotificationChannel mail = new NotificationChannel() {
            @Override
            public String id() {
                return MailNotificationChannel.ID;
            }

            @Override
            public String notReady() {
                return null;
            }

            @Override
            public void send(NotificationMessage message) {
            }
        };
        NotificationSettingsStore settingsStore = new NotificationSettingsStore(textStore, lock, "", 50, 1440, 0);
        NotificationMailSettings mailSettings = mock(NotificationMailSettings.class);
        when(mailSettings.current()).thenReturn(new NotificationMailRelay(true, "localhost", 25, "", "", false,
                "q@example.com"));
        service = new NotificationSettingsService(settings, settingsStore, InMemoryNotificationLedger.create(textStore, lock), runner,
                new NotificationSender(List.of(mail)), mailSettings, mcp, db,
                mock(UniverseSourceRepository.class), mock(NotificationMailStyleStore.class), clock);
        service.saveRecipient("alice", null,
                new NotificationRecipientRequest("재무팀", null, "mail", List.of("finance@example.com"), null));
    }

    private NotificationSettings.Recipient recipient() {
        return service.view("alice").recipients().get(0);
    }

    private NotificationSettings.Condition condition() {
        return recipient().getConditions().get(0);
    }

    private Instant seen() {
        return condition().getPending().getRequestedAt();
    }

    @Test
    void anApprovalDoesNotActivateARequestFiledAfterTheApproverLooked() {
        String rid = recipient().getId();
        service.requestCondition("alice", rid, null, new NotificationConditionRequest("drop", SQL, null));
        String cid = condition().getId();
        service.approve("bob", rid, cid, seen());

        service.requestCondition("alice", rid, cid, new NotificationConditionRequest("drop", "SELECT 1 FROM sales", null));
        Instant bobLooked = seen();
        service.reject("alice", rid, cid, bobLooked);
        clock.advance(Duration.ofSeconds(1));
        service.requestCondition("alice", rid, cid,
                new NotificationConditionRequest("drop", "SELECT 1 FROM payroll", null));
        assertThat(seen()).isEqualTo(bobLooked.plusSeconds(1));

        assertThatThrownBy(() -> service.approve("bob", rid, cid, bobLooked)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("changed");
        assertThat(condition().getActive().getSql()).isEqualTo(SQL);
        assertThat(condition().getPending().getSql()).isEqualTo("SELECT 1 FROM payroll");
    }

    @Test
    void aNewConditionIsUsedOnlyAfterSomeoneElseApprovesIt() {
        String rid = recipient().getId();
        service.requestCondition("alice", rid, null, new NotificationConditionRequest("drop", SQL, null));

        assertThat(condition().getActive()).isNull();
        assertThat(condition().getPending().getChange()).isEqualTo(NotificationSettings.Change.CREATE);
        assertThatThrownBy(() -> service.approve("alice", rid, condition().getId(), seen())).isInstanceOf(BusinessException.class);
        assertThat(condition().getActive()).isNull();

        service.approve("bob", rid, condition().getId(), seen());

        assertThat(condition().getActive().getSql()).isEqualTo(SQL);
        assertThat(condition().getActive().getUniverseSourceId()).isEqualTo(3L);
        assertThat(condition().getActive().getApprovedBy()).isEqualTo("bob");
        assertThat(condition().getPending()).isNull();
    }

    @Test
    void anEditOrRemovalWaitingForApprovalLeavesTheApprovedSqlInUse() {
        String rid = recipient().getId();
        service.requestCondition("alice", rid, null, new NotificationConditionRequest("drop", SQL, null));
        String cid = condition().getId();
        service.approve("bob", rid, cid, seen());

        service.requestCondition("alice", rid, cid, new NotificationConditionRequest("drop", "SELECT 1 FROM sales", null));
        assertThat(condition().getActive().getSql()).isEqualTo(SQL);
        service.reject("alice", rid, cid, seen());

        service.requestConditionDelete("alice", rid, cid);
        assertThat(condition().getActive().getSql()).isEqualTo(SQL);

        service.approve("bob", rid, cid, seen());
        assertThat(recipient().getConditions()).isEmpty();
    }

    @Test
    void aRecipientWithAnApprovedConditionIsNotDeletedWithoutApprovingItsRemoval() {
        String rid = recipient().getId();
        service.requestCondition("alice", rid, null, new NotificationConditionRequest("drop", SQL, null));
        String cid = condition().getId();
        service.approve("bob", rid, cid, seen());

        assertThatThrownBy(() -> service.deleteRecipient("alice", rid)).isInstanceOf(BusinessException.class);
        assertThat(condition().getActive().getSql()).isEqualTo(SQL);

        service.requestConditionDelete("alice", rid, cid);
        assertThatThrownBy(() -> service.deleteRecipient("alice", rid)).isInstanceOf(BusinessException.class);

        service.approve("bob", rid, cid, seen());
        service.deleteRecipient("alice", rid);
        assertThat(service.view("alice").recipients()).isEmpty();
    }

    @Test
    void aRecipientWithAnApprovedConditionIsNotRenamedSoItsNameCannotBeReusedWithoutTheCondition() {
        String rid = recipient().getId();
        service.requestCondition("alice", rid, null, new NotificationConditionRequest("drop", SQL, null));
        String cid = condition().getId();
        service.approve("bob", rid, cid, seen());

        assertThatThrownBy(() -> service.saveRecipient("alice", rid,
                new NotificationRecipientRequest("재무팀-old", null, "mail", List.of("finance@example.com"), null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("approved conditions");
        assertThat(recipient().getName()).isEqualTo("재무팀");

        service.saveRecipient("alice", rid,
                new NotificationRecipientRequest("재무팀", "월말", "mail", List.of("finance2@example.com"), null));
        assertThat(recipient().getAddresses()).containsExactly("finance2@example.com");

        service.requestConditionDelete("alice", rid, cid);
        service.approve("bob", rid, cid, seen());
        service.saveRecipient("alice", rid,
                new NotificationRecipientRequest("재무팀-old", null, "mail", List.of("finance@example.com"), null));
        assertThat(recipient().getName()).isEqualTo("재무팀-old");
    }

    @Test
    void aRecipientWhoseConditionsAreNotApprovedYetIsDeletedWithThem() {
        String rid = recipient().getId();
        service.requestCondition("alice", rid, null, new NotificationConditionRequest("drop", SQL, null));

        service.deleteRecipient("alice", rid);

        assertThat(service.view("alice").recipients()).isEmpty();
    }

    @Test
    void onlyASelectThatRunsAsTheRequesterStandsAsARequest() {
        String rid = recipient().getId();

        assertThatThrownBy(() -> service.requestCondition("alice", rid, null,
                new NotificationConditionRequest("bad", "DELETE FROM sales", null))).isInstanceOf(BusinessException.class);
        when(runner.check(eq("alice"), anyString(), any(), anyBoolean()))
                .thenReturn(new NotificationConditionRunner.Check(false, 0, false, "table not found"));
        assertThatThrownBy(() -> service.requestCondition("alice", rid, null,
                new NotificationConditionRequest("broken", SQL, null))).isInstanceOf(BusinessException.class);

        assertThat(recipient().getConditions()).isEmpty();
    }

    @Test
    void aConditionNamingNoDbSourceInAUniverseWithoutASoleOneIsRefusedNotPinnedToTheDefault() {
        String rid = recipient().getId();
        when(db.savedCoordinateForTurn(anyString(), any())).thenReturn(null);

        assertThatThrownBy(() -> service.requestCondition("alice", rid, null,
                new NotificationConditionRequest("undesignated", SQL, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("choose the DB Source");

        assertThat(recipient().getConditions()).isEmpty();
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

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
            return now;
        }
    }
}
