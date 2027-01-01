// Purpose: invariant — the System Admin who presses preview on the Pipelines screen is shown a sample of the source's records beside the
// fields found; a page with no record is drawn as an empty list.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { pipelinesPage, host } from './pipelines-page.mjs';

const doc = await pipelinesPage();
const { previewSource } = await import('../admin/operations/pipeline-form.js');

async function labels(sample) {
    host.tools.PreviewPipeline = () => ({ success: true, data: { stream: 'items', fetched: sample.length, sample, fields: [], arrays: [] } });
    const done = previewSource({ pipelineId: 9, definition: { sourceKind: 'HTTP', definition: {} } });
    await host.settle();
    const overlay = doc.body.children[doc.body.children.length - 1];
    const drawn = overlay.querySelectorAll('.form__label').map(l => l.textContent);
    assert.ok(overlay.querySelector('[data-code-view="2"]'), 'the sample has a view of its own');
    doc.dispatch('click', overlay.querySelector('[data-act="close"]'));
    await done;
    return drawn;
}

test('미리보기 창은 받은 레코드 몇 개를 보인다', async () => {
    assert.ok((await labels(['{"id":"1"}'])).includes('pipeline.preview.sample'));
    assert.ok((await labels([])).includes('pipeline.preview.sample'));
});
