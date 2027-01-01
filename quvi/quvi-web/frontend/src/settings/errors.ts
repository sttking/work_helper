import { t, type StringKey } from '../i18n';

const ERRORS: Record<string, StringKey> = {
  'auth.invalidCredentials': 'settings.error.currentPassword',
  'auth.paused': 'auth.error.paused',
  'auth.invalidSecondFactor': 'auth.error.invalidSecondFactor',
  'auth.weakPassword': 'auth.error.weakPassword',
  'auth.secondFactorRequired': 'settings.error.secondFactorRequired',
  'auth.invalidName': 'settings.error.name',
  'auth.ticketExpired': 'settings.error.expired',
  'auth.forbidden': 'settings.error.forbidden',
  'setting.invalidValue': 'settings.error.invalidValue',
  'universe.notYours': 'settings.error.universeNotYours',
};

// 두 API 모듈의 오류(SettingsError·AuthError) 모두 agent 의 code 를 싣는다.
export function messageOf(e: unknown, other: StringKey = 'settings.error.other'): string {
  const code = e instanceof Error && 'code' in e ? String((e as { code: unknown }).code) : '';
  return t(ERRORS[code] ?? other);
}
