/**
 * 작업 표시줄(설치한 앱은 독)의 아이콘에 확인할 메시지의 수를 단다 — 뒤에 가린 창을 아이콘만 보고도 안다. 브라우저가 Badging API 를
 * 주지 않으면(설치하지 않은 탭 등) 아무 일도 하지 않는다. 권한을 묻지 않는다.
 */
interface BadgeNavigator {
  setAppBadge?: (count?: number) => Promise<void>;
  clearAppBadge?: () => Promise<void>;
}

export function setAppBadge(count: number, nav: BadgeNavigator = navigator as BadgeNavigator): void {
  const call = count > 0 ? nav.setAppBadge?.(count) : nav.clearAppBadge?.();
  // 설치하지 않은 탭이나 권한이 막힌 곳은 거절한다 — 잃는 것은 아이콘의 수뿐이다.
  void call?.catch(() => undefined);
}
