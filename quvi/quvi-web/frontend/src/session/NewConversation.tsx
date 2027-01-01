import { useEffect, useRef, useState } from 'react';
import { t } from '../i18n';
import { Alert } from '../components/Alert';
import { useSessionNews } from '../shell/home';
import { navigate, withoutAsking } from '../shell/router';
import { WorkPaneButton } from '../shell/WorkPaneView';
import { announceSessionsChanged, ApiError, composerOffers, createSession, offersBefore, type ComposerOffers, type Orchestrator } from './api';
import { announceMeChanged } from '../people/api';
import { sessionPath } from './SessionList';
import './chat/main.css';
import './session.css';
import { draftOf, handOver, keepDraft, NEW_CONVERSATION, useDraft } from './chat/drafts';
import { useChatKeybindings } from './chat/keybindings';
import type { Held } from './chat/attachments';
import { QuestionInput } from './chat/QuestionInput';
import { useScreenWords } from './chat/screenText';
import { starterQuestions } from './chat/starter-questions';
import { AnswerPicker } from './chat/AnswerPicker';
import { useOfferedModels } from './chat/ModelPicker';
import { usePersonalPrefs } from '../personal/prefs';
import type { Effort } from '../settings/api';
import { describeFailure } from './failure';
import { MyContextStatus } from '../custom-context/MyContextStatus';
import { useHoldsUnsent } from '../desktop/unsent';
import { SessionMascot } from './SessionMascot';

const nothing = () => undefined;

/** The person's Universes and their default one (`/api/me`), absent until read. */
export interface MyUniverses {
  ids: number[];
  fallback?: number;
}

/**
 * `/new`, and `/` without a default chat — the empty conversation, drawn as a conversation with nothing in it yet (web_quvi `/chat`). The first question opens
 * it and moves to it; a file picked first opens it too, since a file goes into a conversation's
 * workspace, and the file and the text written so far go along. A person who reaches two or more Universes picks the one it
 * stands in on a chip, their default picked first (PID-I30).
 */
export function NewConversation({ universes }: { universes?: MyUniverses }) {
  const { workUnread } = useSessionNews();
  const [text, setText] = useDraft(NEW_CONVERSATION);
  const [offers, setOffers] = useState<ComposerOffers>(offersBefore);
  const [questions, setQuestions] = useState<string[]>([]);
  const [opening, setOpening] = useState(false);
  // Files picked before the conversation exists, shown as uploading while it opens.
  const [pending, setPending] = useState<Held[]>([]);
  useHoldsUnsent(pending.length > 0, true);
  const [error, setError] = useState('');
  // 칩에서 고른 생각 수준 — 첫 질문이 대화를 열 때 함께 간다. 고르지 않았으면 서버가 내 계정의 기본 단계로 연다.
  const [effort, setEffort] = useState<Effort | null>(null);
  // 칩에서 고른 모델 — 고르지 않았으면 서버가 내 계정의 기본(없으면 배포의 기본)으로 연다.
  const [model, setModel] = useState<string | null>(null);
  // 칩에서 고른 Universe — 고르지 않았으면 내 기본 Universe 가 미리 골라져 있다. 둘 이상에 닿을 때만 칩이 서고, 칩이 보이는 값이 곧 보내는 값이다.
  const [universe, setUniverse] = useState<number | null>(null);
  // 칩에서 고른 오케스트레이터 — 둘 이상 설 수 있을 때만 칩이 서고, 칩이 보이는 값이 곧 보내는 값이다(AGH-C16). 고르지 않았으면 배포의 기본이다.
  const [orchestrator, setOrchestrator] = useState<Orchestrator | null>(null);
  const ids = universes?.ids ?? [];
  const universeShown = ids.length < 2 ? undefined
    : universe !== null && ids.includes(universe) ? universe
      : universes?.fallback !== undefined && ids.includes(universes.fallback) ? universes.fallback : ids[0];
  const prefs = usePersonalPrefs();
  const stood = offers.orchestrators?.available ?? [];
  const orchestratorShown: Orchestrator | undefined = stood.length < 2 ? undefined
    : orchestrator !== null && stood.includes(orchestrator) ? orchestrator
      : prefs.orchestrator !== null && stood.includes(prefs.orchestrator) ? prefs.orchestrator
      : offers.orchestrators?.default && stood.includes(offers.orchestrators.default) ? offers.orchestrators.default : stood[0];
  // 첫 질문이 열 대화를 돌릴 것 — 칩이 없으면 배포의 것이다. Claude Code·Codex 에는 등록 모델도 계정의 기본 단계도 가지 않는다.
  const runs = orchestratorShown ?? offers.orchestrators?.default ?? stood[0];
  const own = runs === 'claude' || runs === 'codex';
  const sentEffort = runs === 'claude' && effort === 'none' ? null : effort;
  const words = useScreenWords(universeShown ?? universes?.fallback ?? ids[0]);
  const offeredModels = useOfferedModels();
  const inputRef = useRef<HTMLTextAreaElement>(null);
  const submitRef = useRef<HTMLButtonElement>(null);
  // 여는 동안 하던 말은 열린 대화의 것이다 — 친 글과 같다.
  const openedAs = useRef(NEW_CONVERSATION);

  const offersUniverse = universeShown ?? universes?.fallback ?? ids[0];
  useEffect(() => {
    let live = true;
    composerOffers(offersUniverse).then((offered) => { if (live) setOffers(offered); }, () => undefined);
    return () => { live = false; };
  }, [offersUniverse]);
  async function recheckImages() {
    const offered = await composerOffers(offersUniverse);
    // A failed read offers nothing — it must not take the attach button away.
    if (offered.attachments) setOffers(offered);
    return offered.imageAttachments;
  }

  useEffect(() => {
    let live = true;
    void starterQuestions().then((list) => { if (live) setQuestions(list); });
    return () => { live = false; };
  }, []);

  useChatKeybindings({ input: inputRef, submit: submitRef, canStop: false, onStop: nothing });

  async function open(firstMessage: string | undefined, files: File[]) {
    setOpening(true);
    setError('');
    setPending(files.map((f) => ({ name: f.name, size: f.size })));
    try {
      // The first question does not ride along: the conversation screen posts it once the Inquiry Purpose gate lets it
      // through, and the gate's tools need a conversation.
      const created = await createSession(undefined, sentEffort ?? undefined, own ? undefined : model ?? undefined, universeShown,
        orchestratorShown);
      // Text written while it opened is the new conversation's now; the empty one starts empty next time.
      keepDraft(created.id, draftOf(NEW_CONVERSATION));
      keepDraft(NEW_CONVERSATION, '');
      openedAs.current = created.id;
      handOver(created.id, { files, firstMessage });
      announceSessionsChanged();
      // The files go along (handOver).
      withoutAsking(() => navigate(sessionPath(created.id)));
    } catch (e) {
      setError(describeFailure(e));
      // The Universes changed under the chip (a Group left) — read them again so the chip offers what is mine now.
      if (e instanceof ApiError && e.code === 'universe.notYours') announceMeChanged();
      setPending([]);
      setOpening(false);
      if (firstMessage !== undefined) {
        const later = draftOf(NEW_CONVERSATION);
        setText(later ? `${firstMessage}\n${later}` : firstMessage);
      }
    }
  }

  function send(expanded?: string) {
    const typed = (expanded ?? text).trim();
    if (typed === '' || opening) return;
    setText('');
    void open(typed, []);
  }

  return (
    <div className="cv">
      <section id="chatPane" className="chat-pane is-empty" aria-label={t('session.screen.label')}>
        <header className="chat-pane-header">
          <WorkPaneButton unread={workUnread} />
          <SessionMascot running={opening} thinking={opening} tool={false} asking={false} failed={error !== ''} answered={false} />
        </header>
        <div className="chat-body">
          <div id="messageArea" className="chat-message-area">
            <div id="messageContainer" className="chat-message-container">
              <div id="emptyState" className="chat-empty-state">
                <h1 className="chat-empty-heading">{words.ready ? words.emptyHeading ?? t('chat.empty.heading') : ''}</h1>
              </div>
            </div>
          </div>
          {error && <div className="cv-line"><Alert tone="error" compact>{error}</Alert></div>}
          <QuestionInput
            text={text}
            setText={setText}
            onSend={send}
            empty
            members={[]}
            running={false}
            stopping={false}
            onStop={nothing}
            canAttach={offers.attachments}
            images={offers.imageAttachments}
            recheckImages={recheckImages}
            attachmentLimits={offers.attachmentLimits}
           
            attached={[]}
            uploading={pending}
            onAttach={(files) => { if (!opening) void open(undefined, files); }}
            onDetach={nothing}
            chip={(
              <AnswerPicker disabled={opening}
                universe={universeShown === undefined ? undefined
                  : { universes: ids, value: universeShown, fallback: universes?.fallback, onChoose: setUniverse }}
                orchestrator={orchestratorShown === undefined ? undefined
                  : { available: stood, value: orchestratorShown, fallback: offers.orchestrators?.default, onChoose: setOrchestrator }}
                model={{
                  effort: sentEffort, accountDefault: prefs.effort, orchestrator: runs, offered: offeredModels, model: own ? null : model,
                  onChoose: (c) => { if ('model' in c) setModel(c.model); else if ('effort' in c) setEffort(c.effort); },
                }} />
            )}
            inputRef={inputRef}
            submitRef={submitRef}
            starterQuestions={questions}
            status={<MyContextStatus universeId={universeShown} />}
            words={words}
          />
        </div>
      </section>
    </div>
  );
}
