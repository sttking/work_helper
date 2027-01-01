import { useEffect, useState } from 'react';
import { getAccount } from '../settings/api';

/** 공지방을 만들고 바꿀 수 있는 사람인가 — 서버가 허락한 일의 목록으로 안다. 모르는 동안은 아니다. */
export function useNoticeManager(): boolean {
  const [manager, setManager] = useState(false);
  useEffect(() => {
    let live = true;
    getAccount().then((account) => { if (live) setManager(account.adminActions?.includes('noticeRooms.manage') === true); }, () => undefined);
    return () => { live = false; };
  }, []);
  return manager;
}
