/**
 * Column Editor — create/edit Semantic Column modal. web_quvi 의 사본 — 저장 하나가 도구 여럿으로 나간다(EditColumn·
 * SetColumnVisibility·EditColumnLabel, core/sl-api.js). Masking·키 이름·이름 바꾸기·질의 표면에서 내리기의 영향은 서버가 사람에게
 * 묻는다(호스트의 확인 창) — web_quvi 가 여기서 띄우던 의존 확인은 그 물음이 된다. 선택지의 문장은 창을 열 때 읽는다 — 앱의
 * 언어는 모듈을 읽은 뒤에 호스트가 정한다.
 */
import { SlModal } from '../core/sl-modal.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { sourceCommentHint } from '../core/sl-source-comments.js';
import { wrappingHint } from '../core/sl-wrapping.js';
import { MaskFormatEditor, MASK_FORMAT_PICKS } from './mask-format-editor.js';
import { announceSave } from '../shared/citation-warnings.js';

// Lifecycle: 운영자는 INCLUDED ↔ EXCLUDED 만 수동 전환 가능. DEPRECATED 는
// import-from-db (DDL diff 로 사라진 컬럼) 만 마킹할 수 있음 — backend
// `SemanticLayerService.updateColumn` 가드와 일치. dropdown 에서 DEPRECATED 옵션 숨김으로
// 운영자 혼동 방지.
var EDITABLE_VISIBILITIES = ['INCLUDED', 'EXCLUDED'];
// 빈 값이 미선언이고 그게 기본이다 — 미선언은 "합산 가능" 이 아니라 "판정할 수 없음" 으로 읽히므로
// 아무도 저작하지 않아도 안전하다. import-from-db 는 이 축을 채우지 않는다.
function ADDITIVITY_OPTIONS() {
    return [
    { value: '', label: I18n.t('semantic_layer.columnEditor.additivityNone') },
    { value: 'ADDITIVE', label: I18n.t('semantic_layer.columnEditor.additivityAdditive') },
    { value: 'SEMI_ADDITIVE', label: I18n.t('semantic_layer.columnEditor.additivitySemi') },
    { value: 'NON_ADDITIVE', label: I18n.t('semantic_layer.columnEditor.additivityNon') }
];
}
var DATA_TYPES = ['integer', 'number', 'float', 'decimal', 'varchar', 'date', 'datetime', 'time', 'boolean'];
// Display Type — 코어 ColumnDisplayType 과 같은 어휘. Data Type(물리, DB 가 정본)은 잠겨 있어서 varchar 로
// 저장한 날짜·시각을 결과에서 date·time 으로 보이게 하려면 이 칸을 쓴다. 빈 값이 "" 로 나가면 서버가 지정을 푼다.
function DISPLAY_TYPES() {
    return [{ value: '', label: I18n.t('semantic_layer.columnEditor.displayTypeNone') }]
    .concat(['integer', 'number', 'varchar', 'date', 'datetime', 'time', 'boolean']);
}

var MASK_LEVEL_EVERYONE = 'HIDE_FROM_EVERYONE';

// 저장은 MaskLevel 한 칸이지만 화면은 두 칸으로 묻는다 — "누구에게" 와 "어디까지". 한 칸에 넷을 늘어놓으면
// 이름만으로는 어느 것이 기록까지 가리는지 모른다. "일반 사용자 · 기록까지" 는 없다: 기록을 가리면 운영자도
// Trace 에서 못 보게 되어 "일반 사용자에게만" 이 성립하지 않는다.
function MASK_WHO() {
    return [
    { value: 'NONE', label: I18n.t('semantic_layer.columnEditor.maskNone') },
    { value: 'USERS', label: I18n.t('semantic_layer.columnEditor.maskWhoUsers') },
    { value: 'EVERYONE', label: I18n.t('semantic_layer.columnEditor.maskWhoEveryone') }
];
}
var SCOPE_RECORDS = 'RECORDS';
function MASK_SCOPE() {
    return [
    { value: 'SCREEN', label: I18n.t('semantic_layer.columnEditor.maskScopeScreen') },
    { value: SCOPE_RECORDS, label: I18n.t('semantic_layer.columnEditor.maskScopeRecords') }
];
}

function whoScopeOf(level) {
    if (level === 'HIDE_FROM_USERS') return { who: 'USERS', scope: 'SCREEN' };
    if (level === 'HIDE_ON_SCREENS') return { who: 'EVERYONE', scope: 'SCREEN' };
    if (level === MASK_LEVEL_EVERYONE) return { who: 'EVERYONE', scope: SCOPE_RECORDS };
    return { who: 'NONE', scope: 'SCREEN' };
}

// 정책명 칸은 위의 Masking(큐비가 가림)과 따로 동작한다 — 바로 밑에 붙어 있으면 Masking 의 한 칸으로 읽힌다.
function separatePolicyField(modal) {
    var policy = modal.querySelector('[name="maskPolicy"]');
    var field = policy ? policy.closest('.modal__field') : null;
    if (!field) return;
    var divider = document.createElement('hr');
    divider.className = 'sl-mask-policy-divider';
    field.parentNode.insertBefore(divider, field);
}

function levelOf(who, scope) {
    if (who === 'USERS') return 'HIDE_FROM_USERS';
    if (who === 'EVERYONE') return scope === SCOPE_RECORDS ? MASK_LEVEL_EVERYONE : 'HIDE_ON_SCREENS';
    return 'NONE';
}

// 일반 사용자에게만 가리면 기록까지는 고를 수 없다. 꺼져 있으면 범위 칸 자체를 감춘다.
function bindMaskScope(modal) {
    var who = modal.querySelector('[name="maskWho"]');
    var scope = modal.querySelector('[name="maskScope"]');
    if (!who || !scope) return;
    var field = scope.closest('.modal__field');
    var format = modal.querySelector('[name="maskFormat"]');
    var formatField = format ? format.closest('.modal__field') : null;
    var records = scope.querySelector('option[value="' + SCOPE_RECORDS + '"]');
    function sync() {
        if (field) field.hidden = who.value === 'NONE';
        if (formatField) formatField.hidden = who.value === 'NONE';
        if (records) {
            records.disabled = who.value === 'USERS';
            if (records.disabled && scope.value === SCOPE_RECORDS) scope.value = 'SCREEN';
        }
    }
    who.addEventListener('change', sync);
    sync();
}

// Masking 은 화면 노출을 막을 뿐 "그 사람이 값을 알 수 없게" 는 보장하지 않는다 — agent 는 원본을 보고,
// 조건으로 범위를 좁히면 값을 뽑지 않고도 읽어낼 수 있다. 그 보장이 필요한 자리는 Access Rule 이다.
// 그래서 설명(i)과 "접근 제어가 아니다" 경고(눈에 남김)를 쪼갰다.
function MASKING_HINT() { return I18n.t('semantic_layer.columnEditor.maskingHintBody'); }
function MASKING_NOT_ACCESS_CONTROL() { return I18n.t('semantic_layer.columnEditor.maskingNotAccessControl'); }

// 키가 없는 배포에서는 "모든 사람에게 Masking" 을 켤 수 없다 — 켜 두면 다음 재기동에서 앱이 뜨지 않는다. 그 선택지를
// 빼고 이유와 할 일을 적는다. 이미 그 값이던 컬럼에서는 빼지 않는다 — 빼면 폼이 다른 값으로 열려 저장 한 번에 바뀐다.
function maskingNotice(keyMissing, storedOn) {
    var lines = [MASKING_NOT_ACCESS_CONTROL()];
    if (keyMissing) {
        lines.push(I18n.t('semantic_layer.columnEditor.noKeyHint'));
        if (storedOn) {
            lines.push(I18n.t('semantic_layer.columnEditor.noKeyStored'));
        }
    }
    return lines.join('\n');
}

// 정책명만으로는 무엇을 적어야 할지 알 수 없다 — 나가는 형식을 그 컬럼 이름으로 직접 보여준다(입력마다 갱신).
// ⚠️ 토큰은 따옴표 안이다 — 게이트웨이가 따옴표를 붙이지 않는다. 여기 표기와 실제 감싸기가 갈리면
// 운영자는 화면을 믿고 정책명을 넣는데 조회는 0건이 된다.
function encKeyHint(column) {
    var col = column || I18n.t('semantic_layer.columnEditor.columnPlaceholder');
    return function (key) {
        var k = (key || '').trim();
        if (!k) {
            return I18n.t('semantic_layer.columnEditor.encHintEmpty', col);
        }
        return I18n.t('semantic_layer.columnEditor.encHint', col, k);
    };
}

function decKeyHint(column) {
    var col = column || I18n.t('semantic_layer.columnEditor.columnPlaceholder');
    return function (key) {
        var k = (key || '').trim();
        if (!k) {
            return I18n.t('semantic_layer.columnEditor.decHintEmpty');
        }
        return I18n.t('semantic_layer.columnEditor.decHint', col, k);
    };
}

// PROXY 가 아닌 소스에서는 정책명을 받아 줄 상대가 없다 — 토큰이 DB 로 그대로 나가 0건이 된다. 그래서 잠근다.
// 이미 저장된 값(JSON import·소스 변경 뒤)은 지우지 않고 그 사실만 알린다 — 다른 필드를 고치는 저장이
// 정책명을 조용히 지우면 안 된다.
function nonProxyEncHint(stored) {
    var base = I18n.t('semantic_layer.columnEditor.nonProxyHint');
    if ((stored || '').trim()) {
        return base + '\n' + I18n.t('semantic_layer.columnEditor.nonProxyStored');
    }
    return base;
}

// 복사 버튼일 뿐 자동으로 따라가지 않는다 — 조건 전용 컬럼(주민번호)에 복호화 정책명이 저절로 붙으면
// 화면에 평문이 풀려 나온다. 그래서 운영자가 눌러야만 채운다.
function bindCopyEncToDec(modal) {
    var enc = modal.querySelector('[name="encKey"]');
    var dec = modal.querySelector('[name="decKey"]');
    if (!enc || !dec) return;
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'modal__field-action';
    btn.textContent = I18n.t('semantic_layer.columnEditor.copyEncToDec');
    btn.title = I18n.t('semantic_layer.columnEditor.copyEncToDecTitle');
    btn.addEventListener('click', function () {
        dec.value = enc.value;
        dec.dispatchEvent(new Event('input'));
    });
    dec.parentNode.insertBefore(btn, dec.nextSibling);
}

export const ColumnEditor = {
    /**
     * @param enc.proxy      이 Semantic Column 의 Semantic Table 이 PROXY 소스인가 — 아니면 정책명 입력을 잠그고 보내지 않는다
     * @param enc.keyChoices 이 version 에서 이미 쓰이는 정책명 — 입력 후보일 뿐 자유 입력을 막지 않는다
     * @param enc.policyChoices 이 version 에서 이미 쓰이는 마스킹 정책명 — 입력 후보일 뿐이다
     * @param enc.maskingAvailable 이 배포에 at-rest 키가 있는가 — false 면 Masking 입력을 잠그고 보내지 않는다.
     *                             생략하면 잠그지 않는다(판정의 정본은 저장 경로다)
     */
    showEdit: async function (table, column, onSuccess, enc) {
        var encEnabled = !!(enc && enc.proxy);
        var keyChoices = (encEnabled && enc.keyChoices) || [];
        var maskingEnabled = !(enc && enc.maskingAvailable === false);
        var masksRecords = column.maskLevel === MASK_LEVEL_EVERYONE;
        var whoScope = whoScopeOf(column.maskLevel);
        var currentType = column.visibility;
        // 현재 Semantic Column 이 이미 DEPRECATED 면 그대로 노출 (운영자가 변경 X — 재마킹은 import 경로).
        var typeOptions = currentType === 'DEPRECATED'
            ? ['DEPRECATED']
            : EDITABLE_VISIBILITIES.slice();
        var typeDisabled = currentType === 'DEPRECATED';
        // Delete 는 DEPRECATED 만 허용 (backend deleteColumn 가드와 일치).
        var deleteHandler = currentType === 'DEPRECATED'
            ? async function () {
                  await SemanticLayerAPI.deleteSemanticColumn(table, column);
                  SemanticUtils.showAlert(I18n.t('semantic_layer.tables.columnDeleted'), 'success');
                  if (onSuccess) onSuccess();
              }
            : null;
        var descriptionHint = column.column
            ? await sourceCommentHint(column.tableId, column.column)
            : undefined;
        var maskEditor;
        SlModal.show({
            title: I18n.t('semantic_layer.columnEditor.title', column.name || column.column || ''),
            fields: [
                { name: 'name', label: I18n.t('semantic_layer.common.name'), type: 'text', placeholder: column.column ? I18n.t('semantic_layer.tableEditor.nameDefault', column.column) : '',
                  hint: wrappingHint(column.column) },
                { name: 'visibility', label: I18n.t('semantic_layer.columnEditor.visibility'), type: 'select', options: typeOptions, disabled: typeDisabled },
                {
                    name: 'additivity',
                    label: I18n.t('semantic_layer.columnEditor.additivity'),
                    type: 'select',
                    options: ADDITIVITY_OPTIONS(),
                    hint: I18n.t('semantic_layer.columnEditor.additivityHint')
                },
                // 빈 칸이 "" 로 나가면 서버가 미선언으로 되돌린다 — 지우는 길이 이것이다.
                {
                    name: 'notation',
                    label: I18n.t('semantic_layer.columnEditor.notation'),
                    type: 'text',
                    placeholder: I18n.t('semantic_layer.columnEditor.notationPlaceholder'),
                    hint: I18n.t('semantic_layer.columnEditor.notationHint')
                },
                { name: 'type', label: I18n.t('semantic_layer.columnEditor.dataType'), type: 'select', options: DATA_TYPES, disabled: true },
                {
                    name: 'displayType',
                    label: I18n.t('semantic_layer.columnEditor.displayType'),
                    type: 'select',
                    options: DISPLAY_TYPES(),
                    hint: I18n.t('semantic_layer.columnEditor.displayTypeHint')
                },
                { name: 'label', label: I18n.t('semantic_layer.tables.colLabel'), type: 'text' },
                { name: 'description', label: I18n.t('semantic_layer.common.description'), type: 'textarea', className: 'textarea--desc',
                  hint: descriptionHint, hintShown: true },
                { name: 'column', label: I18n.t('semantic_layer.tables.colColumn'), type: 'textarea', disabled: true },
                // 암호화·복호화 정책명은 독립이다 — 조건에만 쓰는 컬럼은 encKey 만, 출력만 하는 컬럼은 decKey 만.
                // 정책명의 정본은 게이트웨이 설정이라 quvi-data 가 목록을 갖지 않는다 — 자유 입력 + 기존 값 후보.
                {
                    name: 'encKey',
                    label: I18n.t('semantic_layer.columnEditor.encKey'),
                    type: 'text',
                    disabled: !encEnabled,
                    placeholder: encEnabled ? I18n.t('semantic_layer.columnEditor.encKeyPlaceholder') : I18n.t('semantic_layer.columnEditor.proxyOnlyPlaceholder'),
                    hint: encEnabled ? encKeyHint(column.column) : nonProxyEncHint(column.encKey),
                    hintShown: !encEnabled,
                    datalist: keyChoices
                },
                {
                    name: 'decKey',
                    label: I18n.t('semantic_layer.columnEditor.decKey'),
                    type: 'text',
                    disabled: !encEnabled,
                    placeholder: encEnabled ? I18n.t('semantic_layer.columnEditor.decKeyPlaceholder') : I18n.t('semantic_layer.columnEditor.proxyOnlyPlaceholder'),
                    hint: encEnabled ? decKeyHint(column.column) : nonProxyEncHint(column.decKey),
                    hintShown: !encEnabled,
                    datalist: keyChoices
                },
                // 암호화 정책명과 달리 PROXY 게이팅이 없다 — Masking 을 하는 주체가 게이트웨이가 아니라 quvi 다.
                {
                    name: 'maskWho',
                    label: I18n.t('semantic_layer.columnEditor.masking'),
                    type: 'select',
                    options: MASK_WHO(),
                    value: whoScope.who
                },
                // 기록까지 가리는 쪽만 at-rest 키가 필요하다 — 키가 없으면 그 선택지만 뺀다(이미 그 값이던 컬럼은 둔다).
                {
                    name: 'maskScope',
                    label: I18n.t('semantic_layer.columnEditor.maskScope'),
                    type: 'select',
                    options: MASK_SCOPE().filter(function (scope) {
                        return maskingEnabled || masksRecords || scope.value !== SCOPE_RECORDS;
                    }),
                    value: whoScope.scope,
                    hint: MASKING_HINT(),
                    notice: maskingNotice(!maskingEnabled, masksRecords)
                },
                // 목록에서 고르는 칸 — 고른 뒤의 하이픈 처리·직접 설정·미리보기는 MaskFormatEditor 가 이 칸 아래에 붙인다.
                {
                    name: 'maskFormat',
                    label: I18n.t('semantic_layer.columnEditor.maskFormat'),
                    type: 'select',
                    options: MASK_FORMAT_PICKS(),
                    hint: I18n.t('semantic_layer.columnEditor.maskFormatHint'),
                    hintShown: true
                },
                // API 응답에 싣는 정책명 — quvi-data 는 정책명을 해석하지 않고 결과 컬럼 메타데이터에 실어 보낸다. 위의 두 칸(quvi-data 가
                // 가리는 길)과 독립이라 둘 다 둘 수 있다: 바깥 API 로는 원본+정책명이, quvi 화면에는 quvi-data 가 가린 값이 나간다.
                {
                    name: 'maskPolicy',
                    label: I18n.t('semantic_layer.columnEditor.maskPolicy'),
                    type: 'text',
                    placeholder: I18n.t('semantic_layer.columnEditor.maskPolicyPlaceholder'),
                    hint: I18n.t('semantic_layer.columnEditor.maskPolicyHint'),
                    datalist: (enc && enc.policyChoices) || []
                }
            ],
            data: column,
            attach: function (modal) {
                if (encEnabled) bindCopyEncToDec(modal);
                bindMaskScope(modal);
                separatePolicyField(modal);
                maskEditor = MaskFormatEditor.attach(modal, column);
                return maskEditor.changed;
            },
            onSave: async function (formData) {
                formData.maskLevel = levelOf(formData.maskWho, formData.maskScope);
                delete formData.maskWho;
                delete formData.maskScope;
                // 잠긴 입력은 보내지 않는다(absent = 그대로) — 빈 칸이 "" 로 나가면 저장된 정책명이 지워진다.
                if (!encEnabled) {
                    delete formData.encKey;
                    delete formData.decKey;
                }
                // 꺼진 컬럼의 형식·예시는 보내지 않는다 — 서버가 NONE 과 함께 지운다.
                if (!formData.maskLevel || formData.maskLevel === 'NONE') {
                    delete formData.maskFormat;
                } else {
                    // 규칙이 틀렸으면 여기서 던진다 — 모달은 열린 채로 이유를 띄운다.
                    var mask = maskEditor.collect();
                    formData.maskFormat = mask.maskFormat;
                    formData.maskSamples = mask.maskSamples;
                }
                // 이름 바꾸기의 다시 쓰기와 질의 표면에서 내리기의 함께 지워지는 정의는 서버가 사람에게 묻는다. 물리면 그 단계부터
                // 저장되지 않아 거절로 온다 — 창은 고친 값을 든 채 열려 있고, 앞 단계가 이미 썼으면 뒤의 화면은 다시 읽는다.
                var result;
                try {
                    result = await SemanticLayerAPI.updateSemanticColumn(table, column, formData);
                } catch (err) {
                    if (err.wrote && onSuccess) onSuccess();
                    throw err;
                }
                announceSave(result, I18n.t('semantic_layer.columnEditor.updated'));
                if (onSuccess) onSuccess();
            },
            onDelete: deleteHandler
        });
    }
};
