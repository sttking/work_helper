/** 시간 표시와 수집 주기(Schedule) 입력 조각 — Agent 의 Decoding Rule·Decision Training 화면이 함께 쓴다. */
import { instantOf } from './ops-common.js';

/** 서버 시각을 짧게 — 같은 해면 월/일 시:분. */
export function shortTime(value, { withYear = false } = {}) {
    if (!value) return '';
    const d = instantOf(value);
    if (isNaN(d)) return String(value);
    const pad = n => String(n).padStart(2, '0');
    const md = pad(d.getMonth() + 1) + '/' + pad(d.getDate()) + ' ' + pad(d.getHours()) + ':' + pad(d.getMinutes());
    return !withYear && d.getFullYear() === new Date().getFullYear() ? md : d.getFullYear() + '/' + md;
}

// ── 자동 수집 시점 ──
// 저장 형식은 manual 이거나 Spring cron(초 분 시 일 월 요일) 하나다 — 화면의 주기·매일·매주·매월은 cron 으로 접고,
// 그 꼴로 되읽히지 않는 cron 은 "직접" 으로 연다. 보고서 자동 새로 고침과 같은 다섯 갈래다.

export const DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];

export function isManualSchedule(schedule) {
    return !schedule || !schedule.trim() || schedule.trim().toLowerCase() === 'manual';
}

/**
 * cron → 폼 값. 켜짐이 아니면 {on:false}. 계약: buildSchedule(parseSchedule(x)) 는 x 의 글자 그대로다.
 */
export function parseSchedule(schedule) {
    if (isManualSchedule(schedule)) return { on: false };
    const cron = schedule.trim();
    const form = formOf(cron);
    // 폼이 같은 글자로 접지 못하는 값(29–31일, 1–23 밖의 간격, 0 을 덧붙인 숫자)은 직접 칸으로 연다 — 폼 칸으로 열면
    // 다른 칸만 고친 저장이 그 값을 폼의 범위로 눌러 시점을 바꾼다(31일 → 28일).
    return form && buildSchedule(form) === cron ? form : { on: true, kind: 'cron', cron };
}

function formOf(cron) {
    const hm = (h, m) => String(h).padStart(2, '0') + ':' + String(m).padStart(2, '0');
    let m;
    if ((m = cron.match(/^0 0 \*\/(\d{1,2}) \* \* \*$/))) return { on: true, kind: 'interval', hours: Number(m[1]), cron };
    if ((m = cron.match(/^0 (\d{1,2}) (\d{1,2}) \* \* \*$/))) return { on: true, kind: 'daily', time: hm(m[2], m[1]), cron };
    if ((m = cron.match(/^0 (\d{1,2}) (\d{1,2}) \* \* (MON|TUE|WED|THU|FRI|SAT|SUN)$/))) {
        return { on: true, kind: 'weekly', time: hm(m[2], m[1]), dow: m[3], cron };
    }
    if ((m = cron.match(/^0 (\d{1,2}) (\d{1,2}) (\d{1,2}) \* \*$/))) {
        return { on: true, kind: 'monthly', time: hm(m[2], m[1]), dom: Number(m[3]), cron };
    }
    return null;
}

/** 폼 값 → 저장 형식. */
export function buildSchedule(form) {
    if (!form.on) return 'manual';
    const [h, mi] = (form.time || '03:00').split(':').map(Number);
    switch (form.kind) {
        case 'interval': return '0 0 */' + Math.max(1, Math.min(23, Number(form.hours) || 1)) + ' * * *';
        case 'daily': return '0 ' + mi + ' ' + h + ' * * *';
        case 'weekly': return '0 ' + mi + ' ' + h + ' * * ' + (form.dow || 'MON');
        case 'monthly': return '0 ' + mi + ' ' + h + ' ' + Math.max(1, Math.min(28, Number(form.dom) || 1)) + ' * *';
        default: return (form.cron || '').trim();
    }
}

/** 목록·머리에 쓰는 한 줄 — "매일 03:00". 말로 옮기지 못하는 직접 cron 만 식 그대로, 꺼져 있으면 빈 글자. */
export function describeSchedule(schedule) {
    const s = parseSchedule(schedule);
    if (!s.on) return '';
    // 직접 칸의 cron 도 상세가 푸는 대로 푼다 — 목록만 식으로 두면 같은 시점이 두 화면에서 달리 읽힌다.
    return s.kind === 'cron' ? scheduleInWords(s.cron) || s.cron : formInWords(s);
}

function formInWords(s) {
    switch (s.kind) {
        case 'interval': return I18n.t('curation.cm.schedule.everyHours', s.hours);
        case 'daily': return I18n.t('curation.cm.schedule.daily', s.time);
        case 'weekly': return I18n.t('curation.cm.schedule.weekly', I18n.t('curation.cm.schedule.day.' + s.dow), s.time);
        default: return I18n.t('curation.cm.schedule.monthly', s.dom, s.time);
    }
}

// 직접 칸의 cron 도 폼의 꼴이면 말로 푼다 — 폼이 되쓰지 못하는 값(31일·0 을 덧붙인 숫자)도 뜻은 같다. 범위를 벗어난 숫자는
// cron 이 다르게 읽으므로(*/30 시는 0시 하나) 풀지 않는다.
function readableForm(schedule) {
    if (isManualSchedule(schedule)) return null;
    const s = formOf(schedule.trim());
    if (!s) return null;
    const [h, mi] = (s.time || '00:00').split(':').map(Number);
    if (h > 23 || mi > 59) return null;
    if (s.kind === 'interval' && (s.hours < 1 || s.hours > 23)) return null;
    if (s.kind === 'monthly' && (s.dom < 1 || s.dom > 31)) return null;
    return s;
}

/** 직접 칸까지 말로 — "매월 31일 03:00". 말로 옮기지 못하면 빈 글자. */
export function scheduleInWords(schedule) {
    const s = readableForm(schedule);
    return s ? formInWords(s) : '';
}

/** 29–31일 매월이면 건너뛰는 달을 알리는 문자열 key, 아니면 null. */
export function skippedMonthsKey(schedule) {
    const s = readableForm(schedule);
    return s && s.kind === 'monthly' && s.dom >= 29 ? 'curation.cmd.auto.skip.' + s.dom : null;
}

