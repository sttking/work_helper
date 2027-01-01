/**
 * Suggestion 의 지금 값 → 바꿀 값 — web_quvi quvibot/quvibot-tool-templates.js 의 suggestionChanges 와 그것이 부르는 것(diffLines·
 * suggestionValue·suggestionItem·suggestionIsText)만 옮긴 사본. Suggestions 의 보기 창이 판정 카드와 같은 렌더러로 그린다(그 화면이
 * web_quvi 에서 이 파일을 싣는 까닭). 줄 diff 는 jsdiff(window.Diff, index.html 의 classic script) — 없으면 통블록이다.
 */

function esc(str) {
    return DOMUtils.escapeHtml(str);
}

// 한 변경의 before/after 를 줄 단위 diff 로. jsdiff 가 있으면 context 포함 unified hunk, 없으면 before/after 통블록.
export function diffLines(before, after) {
    const b = before == null ? '' : String(before);
    const a = after == null ? '' : String(after);
    if (window.Diff && typeof window.Diff.structuredPatch === 'function') {
        const patch = window.Diff.structuredPatch('a', 'b',
            b.endsWith('\n') ? b : b + '\n', a.endsWith('\n') ? a : a + '\n', '', '', { context: 3 });
        if (!patch.hunks.length) return '<div class="quvibot-tool__diff-ctx">' + esc(I18n.t('quvibot.tool.noChanges')) + '</div>';
        let html = '';
        patch.hunks.forEach((h, i) => {
            if (i > 0) html += '<div class="quvibot-tool__diff-hunk">⋯</div>';
            h.lines.forEach(ln => {
                const t = ln.charAt(0);
                const cls = t === '+' ? 'quvibot-tool__diff-new'
                    : t === '-' ? 'quvibot-tool__diff-old' : 'quvibot-tool__diff-ctx';
                html += '<div class="' + cls + '">' + esc(ln) + '</div>';
            });
        });
        return html;
    }
    let html = '';
    if (b) html += '<div class="quvibot-tool__diff-old">- ' + esc(b) + '</div>';
    if (a) html += '<div class="quvibot-tool__diff-new">+ ' + esc(a) + '</div>';
    return html;
}

function suggestionValue(field, v) {
    if (v == null) return field === 'conditionCols' ? I18n.t('quvibot.tool.suggestion.allColumns') : I18n.t('quvibot.tool.suggestion.global');
    if (Array.isArray(v)) {
        if (!v.length) return field === 'conditionCols' ? I18n.t('quvibot.tool.suggestion.allColumns') : I18n.t('quvibot.tool.suggestion.none');
        if (v[0] && typeof v[0] === 'object') return v.map(x => suggestionItem(field, x)).join('\n');
        return v.join(',');
    }
    if (typeof v === 'boolean') return v ? I18n.t('quvibot.tool.suggestion.on') : I18n.t('quvibot.tool.suggestion.off');
    if (typeof v === 'object') return JSON.stringify(v);
    return String(v);
}

// 배열 칸의 한 항목 — Eval 화면이 그 칸을 읽는 순서대로 한 줄(후속 turn 은 Gold SQL 을 다음 줄에).
function suggestionItem(field, x) {
    if (field === 'altGoldSqls') return (x.sql || '') + (x.reason ? '  -- ' + x.reason : '');
    if (field === 'followUpTurns') {
        const kind = x.outcomeType && x.outcomeType !== 'PRODUCES_SQL' ? '[' + x.outcomeType + '] ' : '';
        return kind + (x.question || '') + (x.goldSql ? '\n    ' + x.goldSql : '');
    }
    if (field === 'toolLimits') return (x.toolName || '') + ' ≤ ' + x.maxCount;
    return JSON.stringify(x);
}

// 표 칸에 넣기에 긴 칸 — 표 밖에 원문 그대로 세운다.
function suggestionIsText(field) {
    return ['question', 'goldSql', 'description', 'expr', 'content', 'altGoldSqls', 'followUpTurns'].indexOf(field) >= 0;
}

/** 칸 줄 — 짧은 칸은 표(현재 → 바꿀 값), 긴 칸은 표 밖의 diff. kind 'add' 는 지금 값 칸이 없다. */
export function suggestionChanges(kind, changes) {
    let html = '';
    const rows = changes.filter(c => !suggestionIsText(c.field));
    if (rows.length) {
        html += '<div class="quvibot-tool__table-wrap"><table class="quvibot-tool__table"><thead><tr>'
            + '<th>' + esc(I18n.t('quvibot.tool.suggestion.setting')) + '</th>'
            + (kind === 'add' || kind === 'gold' ? ''
                : '<th>' + esc(I18n.t('quvibot.tool.suggestion.now')) + '</th>')
            + '<th>' + esc(I18n.t('quvibot.tool.suggestion.suggested')) + '</th></tr></thead><tbody>';
        rows.forEach(c => {
            html += '<tr><td>' + esc(c.label || c.field) + '</td>'
                + (kind === 'add' || kind === 'gold' ? ''
                    : '<td>' + esc(suggestionValue(c.field, c.current)) + '</td>')
                + '<td>' + esc(suggestionValue(c.field, c.suggested)) + '</td></tr>';
        });
        html += '</tbody></table></div>';
    }
    changes.filter(c => suggestionIsText(c.field)).forEach(c => {
        const label = esc(c.label || c.field);
        const text = v => v == null ? '' : (typeof v === 'string' ? v : suggestionValue(c.field, v));
        html += '<div class="quvibot-tool__diff"><div class="quvibot-tool__diff-file">' + label + '</div>';
        if (c.suggested == null && c.current != null) {
            html += '<div class="quvibot-tool__diff-old">' + esc(text(c.current)) + '</div>';
        } else if (c.current == null) {
            html += '<div class="quvibot-tool__diff-new">' + esc(text(c.suggested)) + '</div>';
        } else {
            html += diffLines(text(c.current), text(c.suggested));
        }
        html += '</div>';
    });
    return html;
}
