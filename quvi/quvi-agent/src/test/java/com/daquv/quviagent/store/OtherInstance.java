package com.daquv.quviagent.store;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.time.Clock;
import java.util.UUID;

import org.springframework.context.ApplicationContext;

import com.daquv.quviagent.adapter.EventPosition;
import com.daquv.quviagent.adapter.NumberedReading;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;
import com.daquv.quviagent.runtime.loop.EventSink;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 시험이 같은 DB 를 보는 "다른 프로세스"의 저장소를 짓는다. {@link Killable#kill()} 은 그 프로세스가 죽은 것을 흉내 낸다 — 그 뒤로
 * 그 프로세스의 턴이 DB 에 쓰는 것은 하나도 없다(남은 스레드가 돌아도 기록은 닿지 않는다).
 */
public final class OtherInstance {

    private OtherInstance() {
    }

    public static Killable named(ApplicationContext context, String name) {
        AgentInstance who = new AgentInstance(name, "boot-" + UUID.randomUUID().toString().substring(0, 8));
        SessionStore store = new DbSessionStore(context.getBean(QuringSessionRepository.class),
                context.getBean(QuringWorkflowRepository.class), context.getBean(QuringNodeRepository.class),
                context.getBean(QuringSessionMemberRepository.class),
                context.getBean(QuringEventRepository.class),
                context.getBean(QuringGenerationRepository.class), context.getBean(QuringTextStoreRepository.class),
                context.getBean(PlatformTransactionManager.class), Clock.systemUTC(), who);
        return new Killable(store, who);
    }

    public static final class Killable implements SessionStore {

        private final SessionStore delegate;
        private final AgentInstance who;
        private volatile boolean dead;

        private Killable(SessionStore delegate, AgentInstance who) {
            this.delegate = delegate;
            this.who = who;
        }

        public AgentInstance who() {
            return who;
        }

        public void kill() {
            dead = true;
        }

        @Override
        public Opened open(String sessionId, String orchestratorSessionId, String adapter, String owner) {
            return delegate.open(sessionId, orchestratorSessionId, adapter, owner);
        }

        @Override
        public String keepSpoken(String sessionId, String text, String spoken) {
            return delegate.keepSpoken(sessionId, text, spoken);
        }

        @Override
        public Entry.UserMessage spokenWords(String sessionId, String whole) {
            return delegate.spokenWords(sessionId, whole);
        }

        @Override
        public String spokenWith(String sessionId, String person, String entryId) {
            return delegate.spokenWith(sessionId, person, entryId);
        }

        @Override
        public void unlist(String sessionId, String purpose) {
            delegate.unlist(sessionId, purpose);
        }

        @Override
        public void recordAnalysisIntent(String workflowId, String intent) {
            delegate.recordAnalysisIntent(workflowId, intent);
        }

        @Override
        public void recordStarterRating(String workflowId, String rating) {
            delegate.recordStarterRating(workflowId, rating);
        }

        @Override
        public Optional<Long> universe(String sessionId) {
            return delegate.universe(sessionId);
        }

        @Override
        public boolean closedToAgents(String sessionId) {
            return delegate.closedToAgents(sessionId);
        }

        @Override
        public void stampUniverse(String sessionId, Long universeId) {
            delegate.stampUniverse(sessionId, universeId);
        }

        @Override
        public Optional<String> credentialAccount(String sessionId) {
            return delegate.credentialAccount(sessionId);
        }

        @Override
        public void credentialAccount(String sessionId, String account) {
            delegate.credentialAccount(sessionId, account);
        }

        @Override
        public Map<String, Long> credentialAccountCounts() {
            return delegate.credentialAccountCounts();
        }

        @Override
        public List<PinnedSession> sessionsOnCredentialAccount(String account) {
            return delegate.sessionsOnCredentialAccount(account);
        }

        @Override
        public boolean moveCredentialAccount(String sessionId, String from, String to) {
            return delegate.moveCredentialAccount(sessionId, from, to);
        }

        @Override
        public void limitStopped(String sessionId, String account, Instant at) {
            delegate.limitStopped(sessionId, account, at);
        }

        @Override
        public boolean clearLimitStop(String sessionId) {
            return delegate.clearLimitStop(sessionId);
        }

        @Override
        public List<LimitStop> limitStops() {
            return delegate.limitStops();
        }

        @Override
        public int clearCredentialAccount(String account) {
            return delegate.clearCredentialAccount(account);
        }

        @Override
        public Chosen chosen(String sessionId) {
            return delegate.chosen(sessionId);
        }

        @Override
        public boolean choose(String sessionId, Chosen chosen) {
            return delegate.choose(sessionId, chosen);
        }

        @Override
        public boolean chooseForNextTurn(String sessionId, Chosen chosen) {
            return delegate.chooseForNextTurn(sessionId, chosen);
        }

        @Override
        public WorkflowLog beginWorkflow(String sessionId, String workflowId, String initiatorId, EventSink downstream) {
            WorkflowLog log = delegate.beginWorkflow(sessionId, workflowId, initiatorId, downstream);
            return new WorkflowLog() {
                @Override
                public void emit(OrchestratorEvent event) {
                    if (!dead) {
                        log.emit(event);
                    }
                }

                @Override
                public void emit(OrchestratorEvent event, EventPosition position) {
                    if (!dead) {
                        log.emit(event, position);
                    }
                }

                @Override
                public Optional<EventPosition> recorded() {
                    return dead ? Optional.empty() : log.recorded();
                }

                @Override
                public void message(LlmMessage message) {
                    if (!dead) {
                        log.message(message);
                    }
                }

                @Override
                public void compaction(LlmMessage head, int keptTail) {
                    if (!dead) {
                        log.compaction(head, keptTail);
                    }
                }

                @Override
                public void generation(WorkflowRecorder.Generation generation) {
                    if (!dead) {
                        log.generation(generation);
                    }
                }
            };
        }

        @Override
        public NumberedReading nextReading(String sessionId) {
            return delegate.nextReading(sessionId);
        }

        @Override
        public Retraction retract(String sessionId, String person, String entryId) {
            return delegate.retract(sessionId, person, entryId);
        }

        @Override
        public List<LlmMessage> conversationOf(String sessionId, String person) {
            return delegate.conversationOf(sessionId, person);
        }

        @Override
        public Optional<SessionInfo> find(String sessionId, String owner) {
            return delegate.find(sessionId, owner);
        }

        @Override
        public Map<String, SessionInfo> findAll(Collection<String> sessionIds, String person) {
            return delegate.findAll(sessionIds, person);
        }

        @Override
        public Optional<List<Entry.ResultTable>> tablesOf(String sessionId, String workflowId, String entryId,
                                                         String person) {
            return delegate.tablesOf(sessionId, workflowId, entryId, person);
        }

        @Override
        public boolean workflowVisible(String sessionId, String workflowId, String person) {
            return delegate.workflowVisible(sessionId, workflowId, person);
        }

        @Override
        public List<SessionInfo> list(String owner, String search, String cursor, int limit) {
            return delegate.list(owner, search, cursor, limit);
        }

        @Override
        public List<SessionInfo> listWithFinished(String owner, String cursor, int limit) {
            return delegate.listWithFinished(owner, cursor, limit);
        }

        @Override
        public boolean finish(String sessionId) {
            return delegate.finish(sessionId);
        }

        @Override
        public List<SessionInfo> standing(String person, Collection<String> working) {
            return delegate.standing(person, working);
        }

        @Override
        public List<ToCheck> toCheck(String person) {
            return delegate.toCheck(person);
        }

        @Override
        public List<ToCheck> toCheck(String person, String defaultChat) {
            return delegate.toCheck(person, defaultChat);
        }

        @Override
        public String readMark(String sessionId, String person) {
            return delegate.readMark(sessionId, person);
        }

        @Override
        public boolean questionAnswered(String sessionId, String questionId) {
            return delegate.questionAnswered(sessionId, questionId);
        }

        @Override
        public List<HandedCard> handedCards(String person, String defaultChat) {
            return delegate.handedCards(person, defaultChat);
        }

        @Override
        public List<HandedCard> waitingCards(String person, String sessionId, boolean withHanded) {
            return delegate.waitingCards(person, sessionId, withHanded);
        }

        @Override
        public List<HandedCard> handedCardsAnswered(String person, String defaultChat, int limit) {
            return delegate.handedCardsAnswered(person, defaultChat, limit);
        }

        @Override
        public List<HandedCard> handedCardsEnded(String person, String defaultChat, String turn, int limit) {
            return delegate.handedCardsEnded(person, defaultChat, turn, limit);
        }

        @Override
        public void recordSaid(String sessionId, String person, Entry.SystemMessage message) {
            delegate.recordSaid(sessionId, person, message);
        }

        @Override
        public boolean openedByTrigger(String sessionId) {
            return delegate.openedByTrigger(sessionId);
        }

        @Override
        public List<Said> saidUntold(String sessionId, String person, String turn, int max) {
            return delegate.saidUntold(sessionId, person, turn, max);
        }

        @Override
        public List<Said> saidSince(String sessionId, String person, Instant since, int max) {
            return delegate.saidSince(sessionId, person, since, max);
        }

        @Override
        public void recordTriggerMessage(String sessionId, String owner, long triggerId, Entry.SystemMessage message) {
            delegate.recordTriggerMessage(sessionId, owner, triggerId, message);
        }

        @Override
        public Optional<String> sessionOfTrigger(String owner, long triggerId) {
            return delegate.sessionOfTrigger(owner, triggerId);
        }

        @Override
        public Optional<Long> markRead(String sessionId, String person, Long at) {
            return delegate.markRead(sessionId, person, at);
        }

        @Override
        public Optional<Boolean> pin(String sessionId, String person, boolean pinned) {
            return delegate.pin(sessionId, person, pinned);
        }

        @Override
        public Runnable watchList(String person, Consumer<ListSignal> sink) {
            return delegate.watchList(person, sink);
        }

        @Override
        public void markListChanged(String sessionId) {
            delegate.markListChanged(sessionId);
        }

        @Override
        public List<StoredEntry> entries(String sessionId, String person, String beforeEntryId, int limit) {
            return delegate.entries(sessionId, person, beforeEntryId, limit);
        }

        @Override
        public Attachment attach(String sessionId, String person, long afterSeq, Consumer<FeedEvent> sink) {
            return delegate.attach(sessionId, person, afterSeq, sink);
        }

        @Override
        public Attachment attachRecent(String sessionId, String person, int turns, Consumer<FeedEvent> sink) {
            return delegate.attachRecent(sessionId, person, turns, sink);
        }

        @Override
        public EventPage earlierEvents(String sessionId, String person, long upToSeq, int turns) {
            return delegate.earlierEvents(sessionId, person, upToSeq, turns);
        }

        @Override
        public Optional<List<LlmMessage>> historyFor(String sessionId, String person) {
            return delegate.historyFor(sessionId, person);
        }

        @Override
        public Shared share(String sessionId, String workflowId, String person) {
            return delegate.share(sessionId, workflowId, person);
        }

        @Override
        public List<Member> members(String sessionId) {
            return delegate.members(sessionId);
        }

        @Override
        public Map<String, String> memberNames(String sessionId) {
            return delegate.memberNames(sessionId);
        }

        @Override
        public Member addPerson(String sessionId, String personId, String displayName) {
            return delegate.addPerson(sessionId, personId, displayName);
        }

        @Override
        public Member addAgent(String sessionId, String name) {
            return delegate.addAgent(sessionId, name);
        }

        @Override
        public boolean removePerson(String sessionId, String personId, String actor) {
            return delegate.removePerson(sessionId, personId, actor);
        }

        @Override
        public Entry.UserMessage recordPersonMessage(String sessionId, String personId, String text) {
            return delegate.recordPersonMessage(sessionId, personId, text);
        }

        @Override
        public boolean keepVoiceTalk(String sessionId, String person, String talkId, List<Entry.VoiceTalk.Line> lines) {
            return delegate.keepVoiceTalk(sessionId, person, talkId, lines);
        }

        @Override
        public Optional<Entry.VoiceTalk> voiceTalk(String sessionId, String person, String talkId) {
            return delegate.voiceTalk(sessionId, person, talkId);
        }

        @Override
        public void titleIfUntitled(String sessionId, String text) {
            delegate.titleIfUntitled(sessionId, text);
        }

        @Override
        public boolean rename(String sessionId, String title) {
            return delegate.rename(sessionId, title);
        }

        @Override
        public List<OpenQuestion> openQuestions(String sessionId, String person) {
            return delegate.openQuestions(sessionId, person);
        }

        @Override
        public List<Entry.Question> answeredQuestions(String sessionId, String person) {
            return delegate.answeredQuestions(sessionId, person);
        }

        @Override
        public boolean closeQuestion(String sessionId, String person, String questionId, String answer) {
            return delegate.closeQuestion(sessionId, person, questionId, answer);
        }

        @Override
        public void reopenQuestion(String sessionId, String person, String questionId) {
            delegate.reopenQuestion(sessionId, person, questionId);
        }
    }
}
