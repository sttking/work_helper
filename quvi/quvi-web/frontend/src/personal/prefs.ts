import { useSyncExternalStore } from 'react';
import type { Effort, SettingsResponse } from '../settings/api';
import { appViewOf, type AppView } from '../apps/appView';
import type { Orchestrator } from '../session/api';
import { keyHere } from '../voice/key';
import { isTone, type Tone } from '../voice/tones';
import { WAITING, waitingWordsOf, type WaitingWords } from '../voice/waiting';

/**
 * 사람이 고른 대화 화면의 선호 — 채팅 위치·표 위치·이어서 물어보기·기본 Effort Preset·대화 칸 폭. 정본은 계정의 설정이고, 여기는 이
 * 문서가 읽어 둔 것이다. 읽기 전·못 읽었으면 web_quvi 의 기본값(왼쪽·패널·켬, 기본 채팅은 켬, 단계는 모델의 것, 폭은 CSS 의 것)이다.
 */
export interface PersonalPrefs {
  /** 계정의 설정을 읽었거나 읽지 못한 것으로 끝났다 — 그 전에는 아래 값이 기본값일 뿐이다. */
  read: boolean;
  chatSide: 'left' | 'right';
  resultPlace: 'workspace' | 'chat';
  followUps: boolean;
  defaultChat: boolean;
  /** 로그인하면 열리는 앱의 모양 — 사람이 고르지 않았으면 배포의 기본이 온다. */
  startAppView: AppView;
  /** null 이면 답하는 모델이 정한 단계. */
  effort: Effort | null;
  /** '' 이면 CSS 의 기본 폭. */
  chatPaneWidth: string;
  /** null 이면 배포의 기본이 돌린다. */
  orchestrator: Orchestrator | null;
  /** 이 기기에서 보이스를 부르는 단축키(Ctrl+Shift+Space) — 고르지 않은 사람의 기본은 맥에서 다르다. 읽기 전과 끈 사람은 'off'. */
  voiceKey: string;
  /** 꺼져 있을 때 로고가 화면에 서 있는가. */
  voiceLogo: 'shown' | 'hidden';
  /** 앱을 짚어 가며 설명하는 동안의 마이크. */
  voiceWhilePresenting: 'closed' | 'open';
  /** 보이스의 목소리 이름 — 고르지 않았으면 배포의 것이 온다. 모르면 ''. */
  voiceName: string;
  /** 그 목소리를 이 사람이 골랐다. */
  voiceChosen: boolean;
  /** null 이면 고르지 않았다. */
  voiceTone: Tone | null;
  /** 맡긴 일을 기다리게 하며 보이스가 하는 말. */
  voiceWaiting: WaitingWords;
}

const DEFAULTS: PersonalPrefs = { read: false, chatSide: 'left', resultPlace: 'workspace', followUps: true, defaultChat: true, startAppView: 'normal', effort: null, chatPaneWidth: '', orchestrator: null, voiceKey: 'off', voiceLogo: 'shown', voiceWhilePresenting: 'closed', voiceName: '', voiceChosen: false, voiceTone: null, voiceWaiting: WAITING };

let current: PersonalPrefs = DEFAULTS;
const listeners = new Set<() => void>();

export function getPersonalPrefs(): PersonalPrefs {
  return current;
}

export function setPersonalPrefs(r: SettingsResponse): void {
  const a = r.applied;
  if (!a) {
    prefsUnavailable();
    return;
  }
  current = {
    read: true,
    chatSide: a.chatSide === 'right' ? 'right' : 'left',
    resultPlace: a.resultPlace === 'chat' ? 'chat' : 'workspace',
    followUps: a.followUps !== 'off',
    defaultChat: a.defaultChat !== 'off',
    startAppView: appViewOf(a.startAppView),
    effort: r.settings?.effort ?? null,
    chatPaneWidth: a.chatPaneWidth ?? '',
    orchestrator: r.settings?.orchestrator ?? null,
    voiceKey: keyHere(a.voiceKey ?? 'off', r.settings?.voiceKey != null),
    voiceLogo: a.voiceLogo === 'hidden' ? 'hidden' : 'shown',
    voiceWhilePresenting: a.voiceWhilePresenting === 'open' ? 'open' : 'closed',
    voiceName: a.voiceName ?? '',
    voiceChosen: r.settings?.voiceName != null,
    voiceTone: isTone(r.settings?.voiceTone) ? r.settings.voiceTone : null,
    voiceWaiting: waitingWordsOf(a),
  };
  listeners.forEach((l) => l());
}

/** 설정을 읽지 못했다 — 기본값으로 선다. */
export function prefsUnavailable(): void {
  current = { ...current, read: true };
  listeners.forEach((l) => l());
}

/** As a document that has read nothing yet — for a test, whose documents share this module. */
export function prefsUnread(): void {
  current = DEFAULTS;
}

export function usePersonalPrefs(): PersonalPrefs {
  return useSyncExternalStore((l) => {
    listeners.add(l);
    return () => listeners.delete(l);
  }, getPersonalPrefs);
}
