/**
 * web_quvi semantic-layer/sections/mask-format-editor.js 의 사본 — 목록·미리보기는 ListTables 의 area semanticLayer view maskFormats·maskFormatPreview 로 읽는다.
 *
 * Masking Format 편집 — Semantic Column 편집 모달의 Masking Format 칸 아래에 붙는 판.
 * 목록에서 고르기 → 자리로 지정 → 정규식(고급) 순서이고, 미리보기는 서버가 실제 규칙으로 계산한다.
 */
import { SemanticLayerAPI } from '../core/sl-api.js';
import { SG } from '../core/sg-ui.js';

var POSITION = 'POSITION';
var REGEX = 'REGEX';
var PRESET_IDS = ['FULL', 'HEAD_TAIL', 'LAST4', 'NAME', 'ACNO', 'CARD', 'PHONE'];

function t(key) {
    return I18n.t('semantic_layer.maskFormat.' + key);
}

// 목록 select 의 선택지 — 직접 설정 둘은 목록 뒤에 선다.
// 문장은 부를 때 읽는다 — 앱의 언어는 모듈을 읽은 뒤에 호스트가 정한다.
export function MASK_FORMAT_PICKS() {
    return PRESET_IDS.map(function (id) {
        return { value: id, label: t('preset.' + id) };
    }).concat([
        { value: POSITION, label: t('pick.POSITION') },
        { value: REGEX, label: t('pick.REGEX') }
    ]);
}

// 방식마다 딸린 예시 — [설명 키, 값, 기대값]. 자릿수·하이픈·공백이 여러 가지일 수 있다는 걸 보여 주려는 것이다.
// 값이 null 인 행은 글자(이름)라 화면 언어를 따른다 — 값·기대값을 sampleValue.·sampleExpected.<설명 키> 에서 읽는다.
var PRESET_SAMPLES = {
    FULL: [['text', null], ['digits', '1234567890', '***']],
    HEAD_TAIL: [['threeOrMore', 'abcdef', 'a****f'], ['two', 'ab', '***']],
    LAST4: [['noHyphen', '01012345678', '*******5678'], ['withHyphen', '010-1234-5678', '*********5678'], ['fourOrLess', '1234', '***']],
    NAME: [['name3', null], ['name4', null], ['name2', null], ['name1', null], ['nameSpace', null],
        ['nameLatin', 'Hong Gildong', 'H*********g']],
    ACNO: [['acno14Hyphen', '123-456-789012', '1234567*****'], ['acno13OtherHyphen', '1234-56-7890123', '12345678*****'],
        ['acno10', '1234567890', '12345*****'], ['acnoShort', '123456789', '***']],
    CARD: [['card16', '1234567812345678', '123456******5678'], ['card16Hyphen', '1234-5678-1234-5678', '1234-56**-****-5678'],
        ['card16Space', '1234 5678 1234 5678', '1234 56** **** 5678'], ['card15', '371234567890123', '371234*****0123'],
        ['card14', '36123456789012', '361234****9012'], ['cardShort', '12345', '***']],
    PHONE: [['mobileHyphen', '010-1234-5678', '010-1**4-**78'], ['mobile', '01012345678', '01012**56**'],
        ['seoulHyphen', '02-123-4567', '02-12**45**'], ['seoul', '0212345678', '0212**56**'], ['phoneShort', '1234', '***']]
};

function presetSamples(id) {
    return (PRESET_SAMPLES[id] || []).map(function (s) {
        if (s[1] === null) {
            return { note: t('sample.' + s[0]), value: t('sampleValue.' + s[0]), expected: t('sampleExpected.' + s[0]) };
        }
        return { note: t('sample.' + s[0]), value: s[1], expected: s[2] };
    });
}

/** 저장 형태 → 화면 상태. 읽지 못하면 FULL 로 연다(서버도 그렇게 읽는다). */
function parseToken(token, presets) {
    var state = { pick: 'FULL', separators: null, position: null, regex: null };
    if (!token) return state;
    if (token.charAt(0) !== '{') {
        state.pick = PRESET_IDS.indexOf(token) >= 0 ? token : 'FULL';
        return state;
    }
    var spec;
    try { spec = JSON.parse(token); } catch (e) { return state; }
    if (spec.preset) {
        state.pick = PRESET_IDS.indexOf(spec.preset) >= 0 ? spec.preset : 'FULL';
        state.separators = spec.separators || null;
        return state;
    }
    if (spec.type === POSITION) {
        state.pick = POSITION;
        state.position = spec;
    } else if (spec.type === REGEX) {
        state.pick = REGEX;
        state.regex = spec;
    }
    return state;
}

function defaultPosition() {
    return { type: POSITION, mode: 'MIDDLE', head: 1, tail: 1, count: 1, separators: 'KEEP', minLength: 0, whenShort: 'FULL', maskChar: '*' };
}

function defaultRegex() {
    return { type: REGEX, steps: [{ find: '', replace: '' }], separators: 'KEEP' };
}

function panelHtml() {
    var sep = '<select class="select--dark" data-mf="separators">'
        + ['KEEP', 'STRIP', 'COUNT'].map(function (v) {
            return '<option value="' + v + '">' + SG.esc(t('separators.' + v)) + '</option>';
        }).join('') + '</select>';
    var num = function (key, min) {
        return '<input type="number" min="' + min + '" max="1000" class="input--dark sl-mask__num" data-mf="' + key + '">';
    };
    return ''
        + '<div class="sl-mask" data-mf="panel">'
        + '<div class="modal__hint" data-mf="desc"></div>'
        + '<button type="button" class="sl-mask__link" data-mf="edit">' + SG.esc(t('editThis')) + '</button>'
        + '<div class="modal__field" data-mf="sepField"><div class="info-tip-head"><label class="modal__label">' + SG.esc(t('separators.label')) + '</label>'
        + window.InfoTip.html(t('separators.hint')) + '</div>'
        + sep + '</div>'
        // 자리로 지정
        + '<div class="modal__field" data-mf="positionField" hidden><label class="modal__label">' + SG.esc(t('pick.POSITION')) + '</label>'
        + '<div class="sl-mask__box">'
        + '<label class="sl-mask__row"><input type="radio" name="mfMode" value="MIDDLE"> ' + SG.esc(t('position.middle'))
        + ' — ' + SG.esc(t('position.head')) + ' ' + num('head', 0) + ' · ' + SG.esc(t('position.tail')) + ' ' + num('tail', 0) + '</label>'
        + '<label class="sl-mask__row"><input type="radio" name="mfMode" value="END"> ' + SG.esc(t('position.end')) + ' ' + num('countEnd', 1) + '</label>'
        + '<label class="sl-mask__row"><input type="radio" name="mfMode" value="START"> ' + SG.esc(t('position.start')) + ' ' + num('countStart', 1) + '</label>'
        + '<label class="sl-mask__row">' + SG.esc(t('position.minLength')) + ' ' + num('minLength', 0) + '</label>'
        + '<label class="sl-mask__row">' + SG.esc(t('position.whenShort')) + ' <select class="select--dark sl-mask__inline" data-mf="whenShort">'
        + '<option value="FULL">' + SG.esc(t('position.whenShortFull')) + '</option>'
        + '<option value="SHRINK">' + SG.esc(t('position.whenShortShrink')) + '</option></select></label>'
        + '<label class="sl-mask__row">' + SG.esc(t('position.maskChar')) + ' <input type="text" maxlength="2" class="input--dark sl-mask__char" data-mf="maskChar"></label>'
        + '</div></div>'
        // 정규식
        + '<div class="modal__field" data-mf="regexField" hidden><div class="info-tip-head"><label class="modal__label">' + SG.esc(t('pick.REGEX')) + '</label>'
        + window.InfoTip.html(t('regex.hint')) + '</div>'
        + '<div class="sl-mask__steps" data-mf="steps"></div>'
        + '<button type="button" class="button button--dark button--xs sl-mask__add" data-mf="addStep">' + SG.esc(t('regex.addStep')) + '</button>'
        + '</div>'
        // 미리보기
        + '<div class="modal__field"><div class="info-tip-head"><label class="modal__label">' + SG.esc(t('preview.title')) + '</label>'
        + window.InfoTip.html(t('preview.hint')) + '</div>'
        + '<div class="sl-mask__error" data-mf="error" hidden></div>'
        + '<table class="sl-mask__preview"><thead><tr>'
        + '<th>' + SG.esc(t('preview.note')) + '</th><th>' + SG.esc(t('preview.value')) + '</th>'
        + '<th>' + SG.esc(t('preview.output')) + '</th><th>' + SG.esc(t('preview.expected')) + '</th><th></th><th></th>'
        + '</tr></thead><tbody data-mf="samples"></tbody></table>'
        + '<button type="button" class="button button--dark button--xs sl-mask__add" data-mf="addSample">' + SG.esc(t('preview.addSample')) + '</button>'
        + '</div>'
        + '</div>';
}

export const MaskFormatEditor = {
    /**
     * Masking Format select(`[name="maskFormat"]`) 아래에 판을 붙인다.
     * @returns {{collect: function(): {maskFormat: string, maskSamples: string}, changed: function(): boolean, ready: Promise}}
     *   collect 는 저장 직전에 부른다 — 규칙이 틀렸으면 Error 를 던져 저장을 막는다.
     *   changed 는 저장이 보낼 형식·예시가 연 때와 다른가 — 판이 접혀 있으면(가리지 않음) 보내지 않으므로 늘 false 다.
     */
    attach: function (modal, element) {
        var select = modal.querySelector('[name="maskFormat"]');
        var levelSelect = modal.querySelector('[name="maskWho"]');
        var field = select.closest('.modal__field');
        field.insertAdjacentHTML('beforeend', panelHtml());
        var panel = field.querySelector('[data-mf="panel"]');
        var q = function (key) { return panel.querySelector('[data-mf="' + key + '"]'); };

        var presets = {};
        var state = parseToken(element.maskFormat, presets);
        var position = state.position || defaultPosition();
        var regex = state.regex || defaultRegex();
        var lastValid = true;
        var lastError = '';
        var timer = null;
        var seq = 0;

        select.value = state.pick;

        function presetSeparators(id) {
            var p = presets[id];
            return p && p.spec ? p.spec.separators || null : null;
        }

        function currentSeparators() {
            return q('separators').value;
        }

        // 저장·미리보기에 쓰는 형태. 목록의 방식에 그 방식의 기본 하이픈 처리면 이름 하나다.
        function buildFormat(pick) {
            if (pick === POSITION) return JSON.stringify(Object.assign({}, position, { separators: currentSeparators() }));
            if (pick === REGEX) return JSON.stringify(Object.assign({}, regex, { separators: currentSeparators() }));
            var sep = currentSeparators();
            var base = presetSeparators(pick);
            if (!base || !sep || sep === base) return pick;
            return JSON.stringify({ preset: pick, separators: sep });
        }

        function renderSteps() {
            var box = q('steps');
            box.innerHTML = regex.steps.map(function (s, i) {
                return '<div class="sl-mask__step" data-step="' + i + '">'
                    + '<span class="sl-mask__step-no">' + (i + 1) + '</span>'
                    + '<input type="text" class="input--dark sl-mask__mono" data-step-find placeholder="' + SG.esc(t('regex.find')) + '" value="' + SG.esc(s.find) + '">'
                    + '<span class="sl-mask__arrow">→</span>'
                    + '<input type="text" class="input--dark sl-mask__mono" data-step-replace placeholder="' + SG.esc(t('regex.replace')) + '" value="' + SG.esc(s.replace) + '">'
                    + '<button type="button" class="button button--dark button--xs" data-step-del title="' + SG.esc(t('regex.removeStep')) + '">×</button>'
                    + '</div>';
            }).join('');
            box.querySelectorAll('[data-step]').forEach(function (row) {
                var i = Number(row.getAttribute('data-step'));
                row.querySelector('[data-step-find]').addEventListener('input', function (e) { regex.steps[i].find = e.target.value; schedule(); });
                row.querySelector('[data-step-replace]').addEventListener('input', function (e) { regex.steps[i].replace = e.target.value; schedule(); });
                row.querySelector('[data-step-del]').addEventListener('click', function () {
                    regex.steps.splice(i, 1);
                    if (!regex.steps.length) regex.steps.push({ find: '', replace: '' });
                    renderSteps();
                    schedule();
                });
            });
        }

        function renderPosition() {
            panel.querySelectorAll('input[name="mfMode"]').forEach(function (r) { r.checked = r.value === position.mode; });
            q('head').value = position.head;
            q('tail').value = position.tail;
            q('countEnd').value = position.mode === 'END' ? position.count : (position.count || 1);
            q('countStart').value = position.mode === 'START' ? position.count : (position.count || 1);
            q('minLength').value = position.minLength || 0;
            q('whenShort').value = position.whenShort || 'FULL';
            q('maskChar').value = position.maskChar || '*';
        }

        function addSampleRow(sample) {
            var tr = document.createElement('tr');
            tr.innerHTML = '<td><input type="text" class="input--dark" data-s="note" placeholder="' + SG.esc(t('preview.notePlaceholder')) + '"></td>'
                + '<td><input type="text" class="input--dark sl-mask__mono" data-s="value"></td>'
                + '<td class="sl-mask__out" data-s="out"></td>'
                + '<td><input type="text" class="input--dark sl-mask__mono" data-s="expected" placeholder="—"></td>'
                + '<td class="sl-mask__check" data-s="check"></td>'
                + '<td><button type="button" class="button button--dark button--xs" data-s="del" title="' + SG.esc(t('preview.removeSample')) + '">×</button></td>';
            tr.querySelector('[data-s="note"]').value = sample.note || '';
            tr.querySelector('[data-s="value"]').value = sample.value || '';
            tr.querySelector('[data-s="expected"]').value = sample.expected || '';
            tr.querySelectorAll('input').forEach(function (inp) { inp.addEventListener('input', schedule); });
            tr.querySelector('[data-s="del"]').addEventListener('click', function () { tr.remove(); schedule(); });
            q('samples').appendChild(tr);
        }

        function loadSamples(list) {
            q('samples').innerHTML = '';
            (list && list.length ? list : [{}]).forEach(addSampleRow);
        }

        function sampleRows() {
            return Array.prototype.map.call(q('samples').querySelectorAll('tr'), function (tr) {
                return {
                    note: tr.querySelector('[data-s="note"]').value,
                    value: tr.querySelector('[data-s="value"]').value,
                    expected: tr.querySelector('[data-s="expected"]').value
                };
            });
        }

        function samplesToSave() {
            var rows = sampleRows().filter(function (s) { return s.note || s.value || s.expected; });
            return rows.length ? JSON.stringify(rows) : '';
        }

        function renderResults(res) {
            var rows = q('samples').querySelectorAll('tr');
            lastValid = !!(res && res.valid);
            lastError = res && res.error ? res.error : '';
            q('error').hidden = lastValid;
            q('error').textContent = lastValid ? '' : I18n.t('semantic_layer.maskFormat.preview.invalid', lastError);
            rows.forEach(function (tr, i) {
                var out = tr.querySelector('[data-s="out"]');
                var check = tr.querySelector('[data-s="check"]');
                var value = tr.querySelector('[data-s="value"]').value;
                var expected = tr.querySelector('[data-s="expected"]').value;
                var r = lastValid && res.results ? res.results[i] : null;
                if (!r || value === '') {
                    out.textContent = '—';
                    check.textContent = '';
                    check.className = 'sl-mask__check';
                    return;
                }
                out.innerHTML = (r.segments || []).map(function (seg) {
                    return seg.masked ? '<mark>' + SG.esc(seg.text) + '</mark>' : SG.esc(seg.text);
                }).join('') + (r.fellBack ? ' <span class="pill pill--red">' + SG.esc(t('preview.fellBack')) + '</span>' : '');
                if (expected === '') {
                    check.textContent = '';
                    check.className = 'sl-mask__check';
                } else {
                    var hit = expected === r.text;
                    check.textContent = hit ? '✓' : '✗';
                    check.className = 'sl-mask__check ' + (hit ? 'sl-mask__check--ok' : 'sl-mask__check--ng');
                    check.title = hit ? '' : I18n.t('semantic_layer.maskFormat.preview.expectedTitle', r.text);
                }
            });
        }

        function preview() {
            var mine = ++seq;
            var values = sampleRows().map(function (s) { return s.value; });
            SemanticLayerAPI.previewMaskFormat(buildFormat(select.value), values).then(function (res) {
                if (mine === seq) renderResults(res);
            }).catch(function (err) {
                if (mine === seq) renderResults({ valid: false, error: err && err.message ? err.message : String(err) });
            });
        }

        function schedule() {
            clearTimeout(timer);
            timer = setTimeout(preview, 250);
        }

        function sync() {
            var pick = select.value;
            var isPosition = pick === POSITION;
            var isRegex = pick === REGEX;
            var custom = isPosition || isRegex;
            q('positionField').hidden = !isPosition;
            q('regexField').hidden = !isRegex;
            q('edit').hidden = custom || pick === 'FULL';
            q('sepField').hidden = !custom && pick === 'FULL';
            q('desc').textContent = custom ? t('pickDesc.' + pick) : t('presetDesc.' + pick);
            if (isPosition) renderPosition();
            if (isRegex) renderSteps();
            schedule();
        }

        function syncLevel() {
            panel.hidden = !levelSelect || !levelSelect.value || levelSelect.value === 'NONE';
        }

        // ===== 입력 =====
        select.addEventListener('change', function () {
            var pick = select.value;
            // 목록에서 고르면 그 방식의 예시와 하이픈 처리로 바꾼다. 직접 설정으로 옮길 때는 예시를 그대로 둔다 —
            // 고쳐 쓰는 중에 확인하던 값이 사라지지 않게.
            if (PRESET_IDS.indexOf(pick) >= 0) {
                loadSamples(presetSamples(pick));
                var sep = presetSeparators(pick);
                if (sep) q('separators').value = sep;
            } else if (pick === POSITION) {
                q('separators').value = position.separators || 'KEEP';
            } else if (pick === REGEX) {
                q('separators').value = regex.separators || 'KEEP';
            }
            sync();
        });
        q('edit').addEventListener('click', function () {
            var p = presets[select.value];
            if (!p || !p.spec) return;
            var spec = JSON.parse(JSON.stringify(p.spec));
            spec.separators = currentSeparators();
            if (spec.type === POSITION) {
                position = spec;
                select.value = POSITION;
            } else if (spec.type === REGEX) {
                regex = spec;
                select.value = REGEX;
            }
            sync();
        });
        q('separators').addEventListener('change', function () {
            if (select.value === POSITION) position.separators = currentSeparators();
            if (select.value === REGEX) regex.separators = currentSeparators();
            schedule();
        });
        panel.querySelectorAll('input[name="mfMode"]').forEach(function (r) {
            r.addEventListener('change', function () {
                position.mode = r.value;
                if (r.value === 'END') position.count = Number(q('countEnd').value) || 1;
                if (r.value === 'START') position.count = Number(q('countStart').value) || 1;
                schedule();
            });
        });
        [['head', 'head'], ['tail', 'tail'], ['minLength', 'minLength']].forEach(function (pair) {
            q(pair[0]).addEventListener('input', function (e) { position[pair[1]] = Number(e.target.value) || 0; schedule(); });
        });
        // 숫자 칸을 고치면 그 칸의 방식이 골라진 것으로 본다 — 라디오를 따로 누르지 않아도 된다.
        [['head', 'MIDDLE'], ['tail', 'MIDDLE'], ['countEnd', 'END'], ['countStart', 'START']].forEach(function (pair) {
            q(pair[0]).addEventListener('focus', function () {
                if (position.mode === pair[1]) return;
                position.mode = pair[1];
                if (pair[1] !== 'MIDDLE') position.count = Number(q(pair[0]).value) || 1;
                renderPosition();
                schedule();
            });
        });
        q('countEnd').addEventListener('input', function (e) { if (position.mode === 'END') { position.count = Number(e.target.value) || 0; schedule(); } });
        q('countStart').addEventListener('input', function (e) { if (position.mode === 'START') { position.count = Number(e.target.value) || 0; schedule(); } });
        q('whenShort').addEventListener('change', function (e) { position.whenShort = e.target.value; schedule(); });
        q('maskChar').addEventListener('input', function (e) { position.maskChar = e.target.value; schedule(); });
        q('addStep').addEventListener('click', function () { regex.steps.push({ find: '', replace: '' }); renderSteps(); schedule(); });
        q('addSample').addEventListener('click', function () { addSampleRow({}); schedule(); });
        if (levelSelect) levelSelect.addEventListener('change', syncLevel);

        // ===== 처음 열 때 =====
        var saved = null;
        try { saved = element.maskSamples ? JSON.parse(element.maskSamples) : null; } catch (e) { saved = null; }
        loadSamples(saved && saved.length ? saved : presetSamples(PRESET_IDS.indexOf(state.pick) >= 0 ? state.pick : 'FULL'));
        syncLevel();
        var openingSamples = samplesToSave();
        // 하이픈 처리의 처음 값은 목록이 와야 정해진다 — 그 전에는 형식을 견주지 않는다.
        var openingFormat = null;

        var ready = SemanticLayerAPI.getMaskFormats().then(function (list) {
            (list || []).forEach(function (p) { presets[p.id] = p; });
        }).catch(function () { /* 목록을 못 받아도 저장은 된다 — 고쳐 쓰기만 비활성 */ }).then(function () {
            q('separators').value = state.separators
                || (state.pick === POSITION ? position.separators : state.pick === REGEX ? regex.separators : presetSeparators(state.pick))
                || 'KEEP';
            openingFormat = buildFormat(state.pick);
            sync();
        });

        return {
            ready: ready,
            collect: function () {
                if (!lastValid) {
                    throw new Error(I18n.t('semantic_layer.maskFormat.preview.invalid', lastError));
                }
                return {
                    maskFormat: buildFormat(select.value),
                    maskSamples: samplesToSave()
                };
            },
            changed: function () {
                if (panel.hidden) return false;
                return samplesToSave() !== openingSamples
                    || (openingFormat !== null && buildFormat(select.value) !== openingFormat);
            }
        };
    }
};

/** 표의 칩에 적을 이름 — 직접 설정은 종류만 적는다(규칙 전문은 편집 창이 보여 준다). */
export function maskFormatLabel(token) {
    var state = parseToken(token, {});
    if (state.pick === POSITION || state.pick === REGEX) return t('pick.' + state.pick);
    return t('preset.' + state.pick);
}
