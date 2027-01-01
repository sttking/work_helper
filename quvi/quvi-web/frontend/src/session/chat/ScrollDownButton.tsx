import { Icon } from '../../components/Icon';
import { cx } from '../../components/cx';
import { t } from '../../i18n';

/** The arrow over the message box that goes back to the bottom — one for an agent conversation and a room of people. */
export function ScrollDownButton({ id, shown, onClick }: { id?: string; shown: boolean; onClick: () => void }) {
  return (
    <button type="button" id={id} className={cx('chat-scroll-btn', shown && 'is-shown')} aria-label={t('chat.scrollDown')}
      onClick={onClick}>
      <Icon name="arrowDown" />
    </button>
  );
}
