import { useEffect, useState } from 'react';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { InfoTip, InfoTipHead } from '../components/InfoTip';
import { SettingsField, SettingsFields } from '../components/SettingsField';
import { t } from '../i18n';
import { dictateBridge, keyOf, setDictateKey, useDictateKey } from './dictateElsewhere';

/** The key for speaking into another program's window. Only in a desktop app that can. */
export function DictateKeyField() {
  const { key, taken } = useDictateKey();
  const [choosing, setChoosing] = useState(false);
  useEffect(() => {
    if (!choosing) return;
    const press = (e: KeyboardEvent) => {
      e.preventDefault();
      e.stopPropagation();
      const next = e.code === 'Escape' ? undefined : keyOf(e);
      if (next === null) return;
      if (next !== undefined) setDictateKey(next);
      setChoosing(false);
    };
    const away = () => setChoosing(false);
    window.addEventListener('keydown', press, true);
    window.addEventListener('blur', away);
    return () => {
      window.removeEventListener('keydown', press, true);
      window.removeEventListener('blur', away);
    };
  }, [choosing]);
  if (dictateBridge() === null) return null;
  const state = choosing ? t('desktop.dictate.press') : key === '' ? t('desktop.dictate.off') : taken ? t('desktop.dictate.taken', { key }) : key;
  return (
    <section className="dk-sec" data-testid="desktop-dictate">
      <Card flush>
        <SettingsFields>
          <SettingsField desc={state}
            label={<InfoTipHead><span>{t('desktop.dictate.title')}</span><InfoTip text={t('desktop.dictate.tip')} /></InfoTipHead>}
            control={(
              <>
                {key !== '' && <Button variant="ghost" size="sm" onClick={() => setDictateKey('')}>{t('desktop.dictate.turnOff')}</Button>}
                <Button variant="secondary" size="sm" onClick={() => setChoosing(true)}>{t('desktop.dictate.change')}</Button>
              </>
            )} />
        </SettingsFields>
      </Card>
    </section>
  );
}
