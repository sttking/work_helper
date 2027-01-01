import { Button, ButtonLink } from '../components/Button';
import { Card } from '../components/Card';
import { Modal } from '../components/Modal';
import { SettingsField, SettingsFields } from '../components/SettingsField';
import { Toggle } from '../components/Toggle';
import { t } from '../i18n';
import { DESKTOP_PATH } from './api';
import { openApp, setOpensInApp, useOpensInApp } from './openInApp';

/** 다음부터 앱에서 열기 — in the dialog where it is chosen and on the app's screen, where it is taken back. */
export function OpensInAppField({ sayWhereOff = false }: { sayWhereOff?: boolean }) {
  const on = useOpensInApp();
  return (
    <Card flush>
      <SettingsFields>
        <SettingsField switch label={t('desktop.open.always')} desc={sayWhereOff ? `${t('desktop.open.alwaysDesc')} ${t('desktop.open.alwaysOff')}` : t('desktop.open.alwaysDesc')} htmlFor="opensInApp"
          control={<Toggle id="opensInApp" checked={on} onChange={setOpensInApp} />} />
      </SettingsFields>
    </Card>
  );
}

/**
 * Stands once the app was asked to open. A browser never says whether it did, so this only tells what to do when it did not: there is
 * no app, or one from before it could open a screen, which does nothing with the address.
 */
export function OpenInAppDialog({ onClose }: { onClose: () => void }) {
  return (
    <Modal open onClose={onClose} title={t('desktop.open.title')} data-testid="open-in-app-dialog"
      footerLeft={<ButtonLink variant="ghost" size="md" href={DESKTOP_PATH} onClick={onClose}>{t('desktop.open.install')}</ButtonLink>}
      footer={(
        <>
          <Button variant="dark" size="md" onClick={onClose}>{t('desktop.open.stay')}</Button>
          <Button variant="primary" size="md" onClick={openApp}>{t('desktop.open.again')}</Button>
        </>
      )}>
      <p className="dk-open">{t('desktop.open.line')}</p>
      <p className="dk-open">{t('desktop.open.not')}</p>
      <OpensInAppField sayWhereOff />
    </Modal>
  );
}
