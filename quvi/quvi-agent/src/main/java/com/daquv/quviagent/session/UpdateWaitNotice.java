package com.daquv.quviagent.session;

import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.UnaryOperator;

import com.daquv.quviagent.nativeapp.AppUpdateNotices;
import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.store.SubSessionStore;
import com.daquv.quviagent.words.Words;

import lombok.extern.slf4j.Slf4j;

/**
 * 데스크톱 앱이 받아 둔 새 버전을 오래 설치하지 못할 때 그 사람의 기본 채팅에 알린다. 기본 채팅이 없거나 끈 사람에게는 알리지 않는다 —
 * 까닭은 앱의 로그에 남아 있다.
 */
@Slf4j
final class UpdateWaitNotice implements AppUpdateNotices {

    interface Teller {
        void tell(String sessionId, String person, String text);
    }

    private final SubSessions subSessions;
    private final SubSessionStore links;
    private final Teller teller;
    private final UnaryOperator<String> languageOf;
    // 앱의 연결을 읽는 스레드에서 턴을 열지 않는다.
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "update-wait-notice");
        t.setDaemon(true);
        return t;
    });

    UpdateWaitNotice(SubSessions subSessions, SubSessionStore links, Teller teller, UnaryOperator<String> languageOf) {
        this.languageOf = languageOf;
        this.subSessions = subSessions;
        this.links = links;
        this.teller = teller;
    }

    @Override
    public void waits(Waits w) {
        worker.execute(() -> {
            try (Words.Scope spoken = Words.speak(() -> languageOf.apply(w.userId()))) {
                Optional<String> chat = subSessions.on(w.userId()) ? links.defaultChatOf(w.userId()) : Optional.empty();
                chat.filter(id -> subSessions.usable(id, w.userId())).ifPresent(id -> teller.tell(id, w.userId(), text(w)));
            } catch (RuntimeException e) {
                log.warn("[update] 기다리는 새 버전을 기본 채팅에 알리지 못했다: {}", e.toString());
            }
        });
    }

    static String text(Waits w) {
        return Words.say("app.updateWaits", "mark", OpenableAddresses.appNotice(), "device", w.device(), "version", w.version(), "since", w.since(), "running", w.running(), "why", w.why());
    }

    /** Returns once what was told before it is done. */
    void idle() throws Exception {
        worker.submit(() -> { }).get();
    }

    void stop() {
        worker.shutdownNow();
    }
}
