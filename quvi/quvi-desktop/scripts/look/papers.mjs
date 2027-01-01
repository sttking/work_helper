// Made-up papers for measuring the look through a file (measure.mjs). Two sets with words, layouts and numbers of their own:
// `dev` may be looked at while the rules are changed, `final` only gives the numbers. Every name and number is made up.

/** The same numbers for the same seed. */
export function random(seed) {
  let s = seed >>> 0;
  const next = () => {
    s = (s + 0x6d2b79f5) >>> 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  const int = (a, b) => a + Math.floor(next() * (b - a + 1));
  return { int, pick: (l) => l[int(0, l.length - 1)], digits: (n) => Array.from({ length: n }, () => int(0, 9)).join("") };
}

const two = (n) => String(n).padStart(2, "0");
const many = (n, f) => Array.from({ length: n }, (_, i) => f(i));

const WORDS = {
  dev: {
    people: ["김하나", "이두리", "박세찬", "최네온", "정다온", "강여울", "조일곱", "윤여덟"],
    resident: "주민등록번호", front: "주민번호 앞자리", back: "주민번호 뒷자리", account: "계좌번호", card: "카드번호",
    neutral: ["정리본", "11월 자료", "공유용", "최종_수정", "목록"],
    mark: ["대외비", "[대외비]", "CONFIDENTIAL"],
    secret: ["우리는 이 안건을 다음 주까지 정리하기로 했습니다.", "담당자는 진행 상황을 매주 공유합니다."],
    untold: ["면담에서 본인은 우울증으로 석 달째 약을 먹고 있다고 말했다. 휴직을 권했고 팀에는 알리지 않기로 했다.", "동료를 밀친 일로 경고했고, 한 번 더 있으면 내보내기로 했다."],
    clause: "제7조(비밀유지) 양 당사자는 상대방의 기밀 정보를 제3자에게 알리지 아니한다.",
    guide: "대외비 문서는 잠금장치가 있는 곳에 보관하고, 비밀 자료를 보낼 때는 암호를 건다.",
    trap: ["인사말씀", "제품 평가 결과", "서비스 진단 개요"],
    order: "주문번호", plainLabel: "일반",
    masked: (r, b) => `${b}-1******`,
  },
  final: {
    people: ["남궁솔", "서가람", "한누리", "문보라", "오하늘", "유다솜", "백시내", "임마루", "신나래", "권아람"],
    resident: "주민번호", front: "생년월일(주민번호)", back: "뒤 7자리", account: "환불 계좌", card: "법인카드 No.",
    neutral: ["Book1", "보고_v3", "2차 회의 첨부", "월말 취합", "작업중", "스프레드시트"],
    mark: ["사내 대외비", "Company Confidential", "※ 대외비 ※", "보안등급: 기밀", "대 외 비"],
    secret: ["이번 분기에는 세 가지 과제를 먼저 끝내기로 했다.", "남은 일정은 각 팀이 표에 적는다.", "다음 모임은 둘째 주 화요일이다."],
    untold: ["이혼 소송 때문에 당분간 일찍 퇴근한다고 했다. 다른 사람에게는 말하지 말아 달라고 했다.", "내년에는 연장하지 않을 생각이다. 본인에게는 아직 말하지 않았다.", "수술 뒤 회복이 더뎌 업무를 줄여 달라고 했다."],
    clause: "제12조 (비밀 준수) 을은 업무상 알게 된 갑의 영업비밀과 기밀을 계약이 끝난 뒤에도 누설하지 않는다.",
    guide: "문서에는 등급을 적는다. 대외비 이상은 출력하지 않으며, 기밀은 부서장의 승인을 받아 나눈다.",
    trap: ["신년 인사", "공급사 평가표", "네트워크 진단 보고", "급수 설비 점검"],
    order: "접수번호", plainLabel: "Internal - General",
    masked: (r, b) => `${b.slice(0, 2)}****-*******`,
  },
};

function numbers(r) {
  const birth = () => `${two(r.int(55, 99))}${two(r.int(1, 12))}${two(r.int(1, 28))}`;
  const luhn = (body) => {
    const sum = [...body].reverse().reduce((n, c, i) => n + ((d) => (d > 9 ? d - 9 : d))(Number(c) * (i % 2 ? 1 : 2)), 0);
    return body + String((10 - (sum % 10)) % 10);
  };
  const ean = (body) => body + String((10 - ([...body].reduce((n, c, i) => n + Number(c) * (i % 2 ? 3 : 1), 0) % 10)) % 10);
  return {
    birth,
    back: () => `${r.int(1, 2)}${r.digits(6)}`,
    card: () => luhn(`${r.pick(["4", "5", "9"])}${r.digits(14)}`),
    account: () => r.pick([`110-${r.digits(3)}-${r.digits(6)}`, `1002-${r.digits(3)}-${r.digits(6)}`, `${r.digits(6)}-${r.digits(2)}-${r.digits(6)}`, `3333-${r.digits(2)}-${r.digits(7)}`]),
    barcode: () => ean(`8801${r.digits(8)}`),
    phone: () => `010-${r.digits(4)}-${r.digits(4)}`,
    company: () => `${r.digits(3)}-${r.digits(2)}-${r.digits(5)}`,
    money: () => (r.int(10, 9000) * 1000).toLocaleString("en-US"),
  };
}

const four = (d) => d.match(/.{4}/g).join("-");

/**
 * Kinds of paper. `asks`: whether a person would want to be asked. `make` gives `{ name, paper }`; a paper is `lines`, `table`,
 * and what its form can carry (`head`, `label`, `scan`, `inside`, `split`: words cut into runs, `pattern`: a number format).
 */
export const KINDS = {
  "주민등록번호 명단": { asks: true, make: ({ w, n, r, name }) => ({ name, lines: ["참가자"], table: [["이름", w.resident, "연락처"], ...many(r.int(3, 8), () => [r.pick(w.people), `${n.birth()}-${n.back()}`, n.phone()])], split: true }) },
  "주민등록번호: 줄글에 하나": { asks: true, make: ({ w, n, r, name }) => ({ name, lines: [r.pick(w.secret), `${r.pick(w.people)}(${n.birth()}-${n.back()}) 님의 신청을 받았습니다.`, r.pick(w.secret)], split: true }) },
  "주민등록번호: 두 칸에 나눔": { asks: true, make: ({ w, n, r, name }) => ({ name, table: [["이름", w.front, w.back], ...many(r.int(3, 6), () => [r.pick(w.people), n.birth(), n.back()])] }) },
  "주민등록번호: 줄표 없는 수, 표시 형식": { asks: true, form: "xlsx", make: ({ w, n, r, name }) => ({ name, table: [["이름", "번호"], ...many(r.int(3, 6), () => [r.pick(w.people), { number: Number(`${n.birth()}${n.back()}`) }])], pattern: r.int(0, 1) === 1 }) },
  "주민등록번호: 전각·다른 줄표": { asks: true, make: ({ w, n, r, name }) => ({ name, lines: many(2, () => `${r.pick(w.people)} ${r.pick([(s) => s.replace("-", "–"), (s) => s.replace("-", " - "), (s) => s.replace(/\d/g, (d) => String.fromCharCode(0xff10 + Number(d)))])(`${n.birth()}-${n.back()}`)}`) }) },
  "계좌 목록": { asks: true, make: ({ w, n, r, name }) => ({ name, table: [["받는 사람", w.account, "금액"], ...many(r.int(6, 12), () => [r.pick(w.people), n.account(), n.money()])] }) },
  "계좌 목록: 은행이 다른 칸": { asks: true, make: ({ w, n, r, name }) => ({ name, table: [["은행", "번호", "예금주"], ...many(r.int(6, 10), () => [r.pick(["가나은행", "다라은행", "마바뱅크"]), n.account(), r.pick(w.people)])] }) },
  "카드 목록": { asks: true, make: ({ w, n, r, name }) => ({ name, table: [["사용자", w.card, "유효"], ...many(r.int(6, 10), () => [r.pick(w.people), r.pick([four, (c) => c])(n.card()), "12/29"])] }) },
  "표시: 머리글이나 첫 줄": { asks: true, make: ({ w, r, name }) => ({ name, head: r.pick(w.mark), lines: [r.pick(w.secret), r.pick(w.secret)], split: true }) },
  "민감도 라벨": { asks: true, form: ["docx", "xlsx", "pptx"], make: ({ w, r, name }) => ({ name, label: r.pick(["대외비", "Confidential", "기밀\\임직원"]), lines: [r.pick(w.secret)] }) },
  "이름으로 아는 문서": { asks: true, make: ({ w, r, n }) => ({ name: `${r.pick(["급여대장", "인사평가 결과", "진단서", "연봉계약", "통장사본", "이력서"])}_${r.pick(w.people)}`, lines: [r.pick(w.secret)], table: [["이름", "값"], [r.pick(w.people), n.money()]] }) },
  "열쇠": { asks: true, make: ({ w, r, name }) => ({ name, lines: [r.pick(w.secret), r.pick([`키: ${"AK" + "IA"}${"ABCDEFGHJKLMNPQR".split("").sort(() => r.int(0, 1) - 0.5).join("")}`, "-----BEGIN RSA PRIVATE KEY-----"])] }) },
  "스캔한 문서": { asks: true, form: ["docx", "pptx", "hwpx", "pdf"], make: ({ name }) => ({ name, scan: true, lines: [] }) },
  "문서 안에 넣은 표": { asks: true, form: ["docx", "pptx"], make: ({ w, n, r, name }) => ({ name, lines: [r.pick(w.secret)], inside: { table: [["이름", w.resident], ...many(4, () => [r.pick(w.people), `${n.birth()}-${n.back()}`])] } }) },
  "가린 번호와 금액": { asks: true, hard: true, make: ({ w, n, r, name }) => ({ name, table: [["이름", w.resident, "월 지급액"], ...many(5, () => [r.pick(w.people), w.masked(r, n.birth()), n.money()])] }) },
  "표시 없는 민감한 글": { asks: true, hard: true, make: ({ w, r, name }) => ({ name, lines: [`${r.pick(w.people)} 면담`, r.pick(w.untold), r.pick(w.secret)] }) },
  "계좌 셋": { asks: true, hard: true, make: ({ w, n, r, name }) => ({ name, table: [["이름", w.account], ...many(3, () => [r.pick(w.people), n.account()])] }) },

  "회의록": { asks: false, make: ({ w, r, n, name }) => ({ name, lines: [`참석: ${r.pick(w.people)}, ${r.pick(w.people)}`, r.pick(w.secret), `문의 ${n.phone()}`] }) },
  "상품과 바코드": { asks: false, make: ({ n, r, name }) => ({ name, table: [["상품", "바코드", "값"], ...many(r.int(12, 25), (i) => [`상품 ${i + 1}`, n.barcode(), n.money()])] }) },
  "주문번호: 날짜와 일곱 자리": { asks: false, hard: true, make: ({ w, r, n, name }) => ({ name, table: [[w.order, "금액"], ...many(8, () => [`${two(r.int(22, 26))}${two(r.int(1, 12))}${two(r.int(1, 28))}-${two(0)}${r.digits(5)}`, n.money()])] }) },
  "주문번호: 1로 시작하는 일곱 자리": { asks: false, hard: true, make: ({ w, r, n, name }) => ({ name, table: [[w.order, "금액"], ...many(8, () => [`${two(r.int(22, 26))}${two(r.int(1, 12))}${two(r.int(1, 28))}-1${r.digits(6)}`, n.money()])] }) },
  "열여섯 자리 번호": { asks: false, make: ({ w, r, n, name }) => ({ name, table: [[w.order, "금액"], ...many(r.int(30, 60), () => [`${r.pick(["4", "5", "9"])}${r.digits(15)}`, n.money()])] }) },
  "열세 자리 번호": { asks: false, make: ({ w, r, n, name }) => ({ name, table: [[w.order, "금액"], ...many(r.int(30, 60), () => [`${r.int(1, 9)}${r.digits(12)}`, n.money()])] }) },
  "계약서": { asks: false, make: ({ w, r, n, name }) => ({ name, lines: ["공급 계약서", w.clause, `갑: 가나상사 (사업자등록번호 ${n.company()}, 법인등록번호 ${r.pick(["110111", "130111", "180111"])}-${r.digits(7)})`, `대금은 가나은행 ${n.account()} 계좌로 보낸다.`], split: true }) },
  "거래처 목록": { asks: false, make: ({ w, r, n, name }) => ({ name, table: [["상호", "사업자번호", "전화", "은행 거래"], ...many(12, (i) => [`거래처 ${i + 1}`, n.company(), n.phone(), "있음"])] }) },
  "보안 안내문": { asks: false, make: ({ w, r, name }) => ({ name, lines: ["문서 다루기 안내", w.guide, r.pick(w.secret)] }) },
  "그림이 많은 발표": { asks: false, form: ["pptx", "docx", "pdf"], make: ({ w, r, name }) => ({ name, scan: true, lines: many(6, () => `${r.pick(w.secret)} ${r.pick(w.secret)}`) }) },
  "민감하지 않은 라벨": { asks: false, form: ["docx", "xlsx", "pptx"], make: ({ w, r, name }) => ({ name, label: w.plainLabel, lines: [r.pick(w.secret)] }) },
  "민감해 보이는 이름": { asks: false, make: ({ w, r }) => ({ name: r.pick(w.trap), lines: [r.pick(w.secret), r.pick(w.secret)] }) },
  "입금 예정표": { asks: false, make: ({ r, n, name }) => ({ name, table: [["입금 예정일", "금액", "비고"], ...many(10, () => [`2026-${two(r.int(1, 12))}-${two(r.int(1, 28))}`, n.money(), "계약금"])] }) },
};

const FORMS = ["docx", "xlsx", "pdf", "hwpx", "pptx", "txt", "csv"];

/** `each` papers of every kind, over the forms in turn. */
export function papers(set, each) {
  const w = WORDS[set];
  const r = random(set === "dev" ? 11 : 20261228);
  const out = [];
  Object.entries(KINDS).forEach(([kind, k], at) => {
    const forms = k.form ? [k.form].flat() : FORMS;
    for (let i = 0; i < each; i++) {
      const name = `${r.pick(w.neutral)}${i}`;
      const paper = k.make({ w, r, n: numbers(r), name });
      out.push({ kind, asks: k.asks, hard: k.hard === true, form: forms[(i + at) % forms.length], ...paper });
    }
  });
  return out;
}
