/** 둘러보기(`/apps`)의 두 탭 — 내 앱과 마켓. 탭마다 주소가 있어 링크와 뒤로 가기가 산다. */
export const MY_APPS_PATH = '/apps';
export const MARKET_PATH = '/apps/market';

export function isExplorePath(pathname: string): boolean {
  return /^\/apps(\/market)?\/?$/.test(pathname);
}

export function isMarketPath(pathname: string): boolean {
  return /^\/apps\/market\/?$/.test(pathname);
}
