import { AppsScreen } from '../apps/AppsScreen';
import { isMarketPath, MARKET_PATH, MY_APPS_PATH } from '../apps/paths';
import { appPath } from '../apps';
import { EmptyState } from '../components/EmptyState';
import { Tabs, tabPanelProps } from '../components/Tabs';
import { Market } from '../market/Market';
import { navigate } from '../shell/router';
import { t } from '../i18n';
import './explore.css';

interface Props {
  path: string;
  /** 로그인한 사람의 계정 id. */
  me?: string;
  /** 그 사람의 Group 이 마켓을 껐다. */
  noMarket?: boolean;
  onStar: (star: boolean, appId: string) => Promise<boolean>;
  /** 사이드바에 서는 앱이 바뀌었을 수 있다. */
  onChanged: () => void;
}

/** 둘러보기 — 내가 여는 앱의 목록과 마켓, 탭 둘. */
export function ExploreScreen({ path, me, noMarket = false, onStar, onChanged }: Props) {
  const tab = isMarketPath(path) ? 'market' : 'mine';
  return (
    <div className="explore">
      <Tabs idPrefix="explore" value={tab} aria-label={t('shell.explore')}
        onChange={(next) => navigate(next === 'market' ? MARKET_PATH : MY_APPS_PATH)}
        tabs={[
          { id: 'mine', label: t('apps.list.title'), testId: 'explore-mine' },
          ...(noMarket ? [] : [{ id: 'market' as const, label: t('market.title'), testId: 'explore-market' }]),
        ]} />
      <div {...tabPanelProps('explore', tab)} className="explore__panel">
        {tab === 'mine'
          ? <AppsScreen onStar={onStar} onChanged={onChanged} />
          : noMarket ? <EmptyState><p>{t('shell.featureOff')}</p></EmptyState>
            : <Market me={me} onAppsChanged={onChanged} onOpenApp={(alias) => navigate(appPath(alias))} />}
      </div>
    </div>
  );
}
