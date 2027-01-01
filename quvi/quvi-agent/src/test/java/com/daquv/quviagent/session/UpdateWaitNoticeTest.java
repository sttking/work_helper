package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.nativeapp.AppUpdateNotices;
import com.daquv.quviagent.store.SubSessionStore;

/**
 * boundary — a version that waits is told in the person's own default chat, with what holds it back, and nowhere when they have no
 * such chat, turned it off or can no longer use it.
 *
 * Rule: SHL-C16
 */
class UpdateWaitNoticeTest {

    private final SubSessions subSessions = mock(SubSessions.class);
    private final SubSessionStore links = mock(SubSessionStore.class);
    private final List<List<String>> told = new CopyOnWriteArrayList<>();
    private final UpdateWaitNotice notice = new UpdateWaitNotice(subSessions, links, (chat, person, text) -> told.add(List.of(chat, person, text)), person -> "ko");

    @AfterEach
    void stop() {
        notice.stop();
    }

    private void waits(String person) throws Exception {
        notice.waits(new AppUpdateNotices.Waits(person, "Work PC", "0.5.1", "0.6.0", Instant.parse("2027-01-04T00:00:00Z"), "열린 터미널"));
        notice.idle();
    }

    @Test
    void itIsToldInThePersonsDefaultChat() throws Exception {
        when(subSessions.on("user1")).thenReturn(true);
        when(links.defaultChatOf("user1")).thenReturn(Optional.of("chat1"));
        when(subSessions.usable("chat1", "user1")).thenReturn(true);

        waits("user1");

        assertThat(told).hasSize(1);
        assertThat(told.get(0)).startsWith("chat1", "user1");
        assertThat(told.get(0).get(2)).contains("Work PC", "0.5.1", "0.6.0", "열린 터미널");
    }

    @Test
    void itIsNotToldWithoutADefaultChatThatCanBeUsed() throws Exception {
        when(subSessions.on("none")).thenReturn(true);
        when(links.defaultChatOf("none")).thenReturn(Optional.empty());
        when(links.defaultChatOf("off")).thenReturn(Optional.of("chat2"));
        when(subSessions.usable("chat2", "off")).thenReturn(true);
        when(subSessions.on("lost")).thenReturn(true);
        when(links.defaultChatOf("lost")).thenReturn(Optional.of("chat3"));

        waits("none");
        waits("off");
        waits("lost");

        assertThat(told).isEmpty();
    }
}
