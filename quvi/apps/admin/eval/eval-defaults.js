/**
 * web_quvi eval/eval/eval-defaults.js — Eval 의 Global settings, 자기 값을 정하지 않은 Eval Case 가 따르는 채점
 * 설정(전역). 값은 Semantic Layer version 의 설정이라 operator tool ReadVersions 가 설정 영역(area settings)으로 연결의 Branch 에서 읽는다.
 * 고치는 것은 채팅에서 에이전트가 EditVersions 로 한다 — 이 창은 누구에게나 보기만 한다(칸은 잠기고 바닥은 [닫기] 하나).
 *
 * 그리는 규칙은 web_quvi 그대로다: 숫자의 빈칸은 placeholder 로 제품 기본값을 보이고, boolean 은 해소값(저장값, 없으면 제품 기본값)으로
 * 그린다.
 */
import { formModal, guard } from '../shared/ops-common.js';
import { EvalAPI } from '../core/eval-api.js';

function fieldsSpec() {
    return [
        { key: 'evalGlobalTolerance', label: I18n.t('eval_main.defaults.tolerance'), type: 'number',
          hint: I18n.t('eval_main.defaults.tolerance.hint') },
        { key: 'evalGlobalMaxNl2sqlTimeMs', label: I18n.t('eval_main.defaults.maxNl2sqlTime'), type: 'number' },
        { key: 'evalGlobalMaxSqlExecTimeMs', label: I18n.t('eval_main.defaults.maxSqlExecTime'), type: 'number' },
        { key: 'evalGlobalMaxTotalToolCalls', label: I18n.t('eval_main.defaults.maxTotalToolCalls'), type: 'number' },
        { key: 'evalGlobalIgnoreRowOrder', label: I18n.t('eval_main.defaults.ignoreRowOrder'), type: 'checkbox' },
        { key: 'evalGlobalIgnoreColumnOrder', label: I18n.t('eval_main.defaults.ignoreColumnOrder'), type: 'checkbox' },
        { key: 'evalGlobalAllowExtraColumn', label: I18n.t('eval_main.defaults.allowExtraColumn'), type: 'checkbox' },
        // 제품 기본값이 없는 3-상태라 checkbox 로 그리지 않는다 — 비움이 "Range 로 둔다" 라는 값이다.
        { key: 'evalGlobalAllowWiderRange', label: I18n.t('eval_main.defaults.allowWiderRange'), type: 'select', tristate: true,
          options: [
              { value: '', label: I18n.t('eval_main.defaults.allowWiderRange.notSet') },
              { value: 'true', label: I18n.t('eval_main.defaults.allowWiderRange.on') },
              { value: 'false', label: I18n.t('eval_main.defaults.allowWiderRange.off') }
          ],
          hint: I18n.t('eval_main.defaults.allowWiderRange.hint') },
        { key: 'evalGlobalCodeLabelEquivalent', label: I18n.t('eval_main.defaults.codeLabelEquivalent'), type: 'checkbox',
          hint: I18n.t('eval_main.defaults.codeLabelEquivalent.hint') }
    ];
}

function resolved(field, setting, defaults) {
    const v = setting[field.key] ?? null;
    if (field.type !== 'checkbox' || v !== null) return v;
    const d = defaults.values[field.key];
    return typeof d === 'boolean' ? d : null;
}

function placeholder(key, defaults) {
    if ((defaults.noLimitWhenBlank || []).includes(key)) return I18n.t('eval_main.defaults.noLimit');
    const v = defaults.values[key];
    return v === undefined || v === null ? '' : String(v);
}

export async function openDefaults() {
    // web_quvi 는 저장값(`/settings`)과 제품 기본값(`/settings/defaults`)을 따로 읽었다 — 도구는 한 번에 준다.
    const data = await guard(() => EvalAPI.versionSettings(), I18n.t('eval_main.defaults.loadFailed'));
    if (!data) return;
    const setting = data.version || {};
    const defaults = { values: data.productDefaults || {}, noLimitWhenBlank: data.noLimitWhenBlank || [] };

    const values = {};
    const fields = fieldsSpec().map(f => {
        if (f.tristate) {
            const v = setting[f.key];
            values[f.key] = v === true ? 'true' : (v === false ? 'false' : '');
        } else {
            values[f.key] = resolved(f, setting, defaults);
        }
        return Object.assign({}, f, { disabled: true }, f.type === 'number' ? { placeholder: placeholder(f.key, defaults) } : {});
    });

    await formModal({
        title: I18n.t('eval_main.defaults.title'),
        submitLabel: I18n.t('ops.close'),
        fields,
        values
    });
}
