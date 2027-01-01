// Purpose: invariant — what a save on main does is told beside the Branch picker, on the Agent screen only, to a person who can
// edit: the version bar is every screen's, so an Agent read that ends after the person moved on writes nothing on it.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, openAgent, settle, ROOT } from './agent-page.mjs';
import { screenMarkup } from './eval-page.mjs';

const BAR = '<select id="versionBarSelect"></select><div id="versionBarNote" hidden></div><span id="versionBarBadge" hidden></span>';
const { doc } = await agentPage({ roles: ['SL_EDITOR'], markup: BAR + screenMarkup(ROOT) });
doc.getElementById(ROOT).hidden = false;
serveAgent();
const Agent = await openAgent();
const { VersionBar } = await import('../admin/version/version-bar.js');
const note = () => doc.getElementById('versionBarNote');

test('on main the bar tells it in one line, with the whole of it behind the i', () => {
    assert.equal(note().hidden, false);
    assert.equal(note().querySelector('.version-bar__note-text').textContent, 'agent.mainNotice');
    assert.equal(note().querySelector('.info-tip').textContent, 'agent.mainNotice.help');
});

test('a read that ends on another screen leaves that screen\'s bar alone', async () => {
    const reading = Agent.open();
    VersionBar.note(null);
    doc.getElementById(ROOT).hidden = true;
    await reading;
    await settle();
    assert.equal(note().hidden, true);
    doc.getElementById(ROOT).hidden = false;
});

test('on a Branch the line goes', async () => {
    await Agent.open();
    assert.equal(note().hidden, false);
    serveAgent({ branch: { versionId: 42, branchName: 'fix' } });
    await VersionBar.refresh();
    await Agent.open();
    await settle();
    assert.equal(note().hidden, true);
});
