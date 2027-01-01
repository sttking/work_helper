// Purpose: incident — 2026-11-25: 쓰기 손잡이를 감춘 Training Set 이 비었을 때, Semantic Layer Editor 역할이 없는 사람에게도
// 'Trace 에서 가져오거나 직접 입력하세요' 라고 시켰다 — 누를 버튼이 어디에도 없었다 (#7982).
// web_quvi decision-training-empty-set-read-only 의 사본 — 읽기는 fake host 의 앱 도구, 역할은 host context 의 것이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const { doc } = await panelPage({ panel: 'decision-training-content', address: '/admin/agent?section=set', roles: [] });

const node = { nodeType: 'LABEL_REVIEW', choices: [{ meaning: 'asis' }, { meaning: 'reword' }], fields: ['column', 'label', 'question'] };
host.reads.ListDecisionTrainingNodes = () => ({ nodes: [node] });
host.reads.ListDecisionTrainingExamples = () => ({ items: [], total: 0, distribution: {} });

const { mountDecisionTraining } = await import('../admin/agent/decision-training.js');
await mountDecisionTraining({ nodeType: 'LABEL_REVIEW' });
await settle();

test('Training Set 을 고칠 수 없는 사람에게 빈 Training Set 은 가져오거나 입력하라고 시키지 않는다', () => {
    const empty = doc.getElementById('dtSetEmpty');
    assert.ok(!empty.hidden);
    assert.equal(empty.textContent, 'decision_training.set.emptyReadOnly');
});
