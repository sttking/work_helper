/** 사람이 울리지 말라고 한 시간의 하루치 — 지금 그 안이거나 다음에 올 것이다(epoch ms, `to` 는 들지 않는다). 언제인지는 서버가 센다. */
export interface QuietHours {
  from: number;
  to: number;
}

const DAY_MS = 86_400_000;

let hours: QuietHours | null = null;

/** 확인할 메시지를 읽을 때마다 서버가 준 것으로 바꾼다. 정하지 않은 사람은 `null` 이다. */
export function setQuietHours(next: QuietHours | null): void {
  hours = next;
}

export function getQuietHours(): QuietHours | null {
  return hours;
}

/** 지금 시스템의 것을 울리지 않는가 — 카드·답·실패의 토스트·탭 제목·알림이 모두 이것을 본다. */
export function inQuietHours(now = Date.now()): boolean {
  if (hours === null || now < hours.from) return false;
  // 하루 넘게 다시 읽지 않은 화면에도 날마다 돌아온다 — 지난 하루치로 오늘 밤을 잰다.
  return (now - hours.from) % DAY_MS < hours.to - hours.from;
}
