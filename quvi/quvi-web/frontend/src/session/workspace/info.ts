// 「조회 정보」의 재료 — web_quvi 의 QueryBreakdown·AppliedAccess 칸이 각자 들던 것을 한 곳에 둔다. 칸을 그리는 것은
// PR 이 옮겨 온 `data/DbInfoFold` 이고, 여기는 지금 탭의 것을 들 뿐이다.
import type { Breakdown } from '../data/breakdown';
import type { AccessRule } from '../types';
import { notify } from './store';

export const QueryBreakdown = {
  current: null as Breakdown | null,
  show(breakdown: Breakdown | null): void {
    this.current = breakdown || null;
    notify();
  },
  clear(): void {
    this.show(null);
  },
};

export const AppliedAccess = {
  current: null as AccessRule[] | null,
  show(rules: AccessRule[] | null): void {
    this.current = rules && rules.length ? rules : null;
    notify();
  },
  clear(): void {
    this.show(null);
  },
};
