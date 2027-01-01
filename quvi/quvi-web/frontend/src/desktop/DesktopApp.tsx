import { useEffect, useState } from 'react';
import { AdminForm, AdminFormBody, AdminFormPanel } from '../components/AdminForm';
import { Button, ButtonLink } from '../components/Button';
import { Card } from '../components/Card';
import { InfoTip, InfoTipHead } from '../components/InfoTip';
import { LoadFailed, Loading } from '../components/Loading';
import { showAlert } from '../components/Toast';
import { SettingsField, SettingsFieldNote, SettingsFields } from '../components/SettingsField';
import { t, type StringKey } from '../i18n';
import { desktopShell, downloadInstaller, phoneAppVersion, releasePageOf, updateByHand, useAppUpdate, versions, type AppFile, type AppVersions } from './api';
import { canOpenInApp } from './openInApp';
import { OpensInAppField } from './OpenInAppDialog';
import { DictateKeyField } from './DictateKeyField';
import { formatDateTime } from '../time';
import './desktop.css';

// The desktop app — the two installers of the highest released version, read from `GET /native/versions`. Each download is
// `/native/download/<platform>` behind the sign-in, saved from here because the sign-in is a header. A deployment that names a
// release page instead of a source gets one link to that page in their place, and its installed apps do not update themselves.
// The app is unsigned, so how to open one the first time is said under them — folded while there is no installer to open.
// Inside the desktop app both are left out, except where the person has to install a new version by hand.

const PLATFORMS = [
  { key: 'windows', label: 'desktop.windows', note: 'desktop.noteWindows', update: 'desktop.noteWindowsUpdate' },
  { key: 'mac', label: 'desktop.mac', note: 'desktop.noteMac', update: 'desktop.noteMacUpdate' },
] as const satisfies readonly { key: 'windows' | 'mac'; label: StringKey; note: StringKey; update: StringKey }[];

type Platform = (typeof PLATFORMS)[number]['key'];

function fileOf(v: AppVersions, p: Platform): { version: string; file: AppFile } | null {
  const file = v.desktop?.[p] ?? null;
  return v.desktop === null || file === null ? null : { version: v.desktop.version, file };
}

const mb = (bytes: number) => (bytes / (1024 * 1024)).toFixed(1);

export function DesktopApp() {
  const [data, setData] = useState<AppVersions | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const [saving, setSaving] = useState<Platform | 'android' | null>(null);
  const shell = desktopShell();
  const phone = data?.phone ?? null;
  const onPhone = phoneAppVersion();
  const waiting = useAppUpdate();
  const updated = shell?.update?.updated ?? null;
  const page = data === null ? null : releasePageOf(data);
  const none = data !== null && page === null && PLATFORMS.every((p) => fileOf(data, p.key) === null);
  const installers = shell === null || (data !== null && (page !== null || updateByHand(data, shell.version, waiting !== null)));

  useEffect(() => {
    versions().then(setData, (e: unknown) => setFailed(e instanceof Error ? e.message : String(e)));
  }, []);

  const download = (platform: Platform | 'android', name: string) => {
    setSaving(platform);
    downloadInstaller(platform, name).catch(() => showAlert(t('desktop.downloadFailed'), 'error')).finally(() => setSaving(null));
  };

  const notes = (
    <SettingsFields>
      {PLATFORMS.map((p) => (
        <SettingsFieldNote key={p.key} meta={t(p.label)}>{`${t(p.note)} ${t(page !== null ? 'desktop.noteFromPage' : p.update)}`}</SettingsFieldNote>
      ))}
    </SettingsFields>
  );

  return (
    <AdminForm className="dk" data-testid="desktop-app">
      <AdminFormBody>
        <AdminFormPanel>
          <section className="dk-sec">
            <h3 className="settings-title">
              <InfoTipHead><span>{t('desktop.title')}</span><InfoTip text={t('desktop.sub')} /></InfoTipHead>
            </h3>
            {shell !== null && <p className="settings-hint dk-note">{t('desktop.current', { version: shell.version })}</p>}
            {updated !== null && (
              <Card flush className="dk-update" data-testid="desktop-updated">
                <SettingsFields>
                  <SettingsField label={t('desktop.updated', { version: updated.version })} desc={formatDateTime(updated.at)} control={null} />
                  {updated.changes.map((line) => <SettingsFieldNote key={line}>{line}</SettingsFieldNote>)}
                </SettingsFields>
              </Card>
            )}
            {waiting !== null && (
              <Card flush className="dk-update" data-testid="desktop-update">
                <SettingsFields>
                  <SettingsField desc={t('desktop.updateKeeps')}
                    label={<InfoTipHead><span>{t('desktop.updateReady', { version: waiting.version })}</span>{waiting.byItself && <InfoTip text={t('desktop.updateByItself')} />}</InfoTipHead>}
                    control={<Button variant="primary" size="sm" onClick={waiting.restart}>{t('desktop.updateRestart')}</Button>} />
                  {waiting.byItself && waiting.holds.length > 0 && (
                    <SettingsFieldNote>{t('desktop.updateHolds', { what: waiting.holds.join(', ') })}</SettingsFieldNote>
                  )}
                </SettingsFields>
              </Card>
            )}
            {failed !== null ? <LoadFailed detail={failed} /> : data === null ? <Loading /> : !installers ? null : page !== null ? (
              <Card flush>
                <SettingsFields>
                  <SettingsField label={t('desktop.releasePage')} desc={t('desktop.releasePageDesc')}
                    control={(
                      <ButtonLink variant="primary" size="sm" href={page} target="_blank" rel="noopener noreferrer">{t('desktop.openReleasePage')}</ButtonLink>
                    )} />
                </SettingsFields>
              </Card>
            ) : none ? (
              <Card flush>
                <SettingsFields>
                  <SettingsField label={t('desktop.none')}
                    desc={onPhone === null ? `${t('desktop.noneDesc')} ${t('desktop.noneBrowser')}` : t('desktop.noneDesc')}
                    control={<ButtonLink variant="secondary" size="sm" href="/">{t('desktop.toAgent')}</ButtonLink>} />
                </SettingsFields>
              </Card>
            ) : (
              <Card flush>
                <SettingsFields>
                  {PLATFORMS.map((p) => {
                    const f = fileOf(data, p.key);
                    return (
                      <SettingsField key={p.key} label={t(p.label)} data-testid={`desktop-${p.key}`}
                        desc={f === null ? t('desktop.notYet') : `${t('desktop.version', { version: f.version })} · ${t('desktop.size', { mb: mb(f.file.size) })}`}
                        control={f === null ? null : (
                          <Button variant="primary" size="sm" busy={saving === p.key} onClick={() => download(p.key, f.file.file)}>{t('desktop.download')}</Button>
                        )} />
                    );
                  })}
                </SettingsFields>
              </Card>
            )}
          </section>
          {data !== null && canOpenInApp(data) && <section className="dk-sec" data-testid="desktop-opens-in-app"><OpensInAppField /></section>}
          <DictateKeyField />
          {phone !== null && (
            <section className="dk-sec">
              <h3 className="settings-title">{t('desktop.phoneTitle')}</h3>
              {onPhone !== null && <p className="settings-hint dk-note">{t('desktop.current', { version: onPhone })}</p>}
              <Card flush>
                <SettingsFields>
                  <SettingsField label={t('desktop.android')}
                    desc={`${t('desktop.version', { version: phone.version })} · ${t('desktop.size', { mb: mb(phone.android.size) })}`}
                    control={(
                      <Button variant="primary" size="sm" busy={saving === 'android'} onClick={() => download('android', phone.android.file)}>{t('desktop.download')}</Button>
                    )} />
                  <SettingsFieldNote>{t('desktop.noteAndroid')}</SettingsFieldNote>
                </SettingsFields>
              </Card>
            </section>
          )}
          {!installers ? null : none ? (
            // A <details> cannot be the Card part (a div) — it wears the same frame by class.
            <details className="card dk-sec dk-fold" data-testid="desktop-notes">
              <summary>{t('desktop.notesLater')}</summary>
              {notes}
            </details>
          ) : (
            <section className="dk-sec">
              <h3 className="settings-title">{t('desktop.notesTitle')}</h3>
              <p className="settings-hint dk-note">{t('desktop.notesUnsigned')}</p>
              <Card flush>{notes}</Card>
            </section>
          )}
        </AdminFormPanel>
      </AdminFormBody>
    </AdminForm>
  );
}
