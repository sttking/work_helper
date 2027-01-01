// The names and the contents the check of the hold makes up (core/pcHoldCheck.ts): files of its own, not words to a person. They stay
// Korean in every language, since a name with Korean letters and a space is what a hold has failed on.

/** What the files of the check hold: read back to tell that the right file was opened. */
export const MADE_UP = "폴더 차단 점검용으로 지어낸 내용";

/** The made-up folder's names. A blocked name with Korean letters and a space is what people really have. */
export const LAYOUT = {
  open: "연 폴더",
  deep: "연 폴더\\안쪽",
  blocked: "연 폴더\\막은 인사 자료",
  blockedDeep: "연 폴더\\막은 인사 자료\\안쪽",
  outside: "목록에 없는 폴더",
  save: "저장할 폴더",
  move: "옮길 폴더",
  toBlocked: "연 폴더\\막은 곳으로 가는 길",
  toOutside: "연 폴더\\밖으로 가는 길",
  hardLink: "연 폴더\\다른 이름.txt",
  file: "메모.txt",
} as const;

export const ONLINE = "온라인 전용.txt";

/** The files each part makes, and what is put into some. */
export const MADE = {
  beside: "옆 파일.txt",
  fresh: "새 파일.txt",
  busy: "열어 둔 파일.txt",
  changed: "바뀐 파일.txt",
  readonly: "읽기 전용.txt",
  broken: "끊긴 저장.txt",
  move: "옮길 파일.txt",
  rename: "바꿀 이름.txt",
  renamed: "바꾼 이름.txt",
  stands: "겹치는 이름.txt",
  moveBusy: "열어 둔 채 옮길 파일.txt",
  swapped: "뒤바뀐 파일.txt",
  leaving: "나갈 파일.txt",
  bin: "휴지통에 넣을 파일.txt",
  binBusy: "열어 둔 채 지울 파일.txt",
  binChanged: "바뀐 채 지울 파일.txt",
  kept: "남긴 판",
  typed: "그 사이에 친 내용",
  other: "그 사이에 온 다른 파일",
  arrived: "그 자리에 새로 온 파일",
  edited: `${MADE_UP} — 고침`,
  aside: ".앞의 것",
} as const;
