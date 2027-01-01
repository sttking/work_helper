// Purpose: boundary — the app↔host seam that replaces web_quvi's Versions REST. Each read the Version screen and its windows make
// goes out as `tools/call` to ReadVersions (a view, versionId as an argument — the connection's pin is never moved) or to EditVersions op test
// (the previews before a merge); a body the tool cuts into windows is read to its end and put back together. Each act goes out as one EditVersions op (or
// an EditIssues edit for Issue links) without asking for a Branch first, and comes back as what the person's card did: the act's
// result when applied, a rejection with the server's words when they cancelled or no card could be put to anyone.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

await versionsPage({ markup: '' });
const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');
const { setCurrent } = await import('../admin/core/branch-write.js');

const applied = (decision, result) => () => ({ success: true, data: { decidedBy: 'user1', decision, result } });
const callsTo = name => host.calls.filter(c => c.name === name).map(c => c.arguments);

beforeEach(() => {
    host.calls.length = 0;
    // 화면이 main 위여도 Version 의 행위는 Branch 를 묻지 않는다.
    setCurrent({ versionId: 1, isMain: true });
});

test('reads go to ReadVersions views and EditVersions op test, aimed at the Version by argument', async () => {
    host.tools.ReadVersions = (args) => ({ success: true, data: { view: args.view, body: args.view === 'myPullRequests'
        ? [{ versionId: 5 }] : args.view === 'branchIssues' ? [{ id: 3, title: 't' }] : args.view === 'issueLinkChoices' ? [] : { asked: args } } });
    host.tools.EditVersions = (args) => ({ success: true, data: { message: 'Nothing was changed.', test: args.test,
        result: { affected: [] } } });

    await SemanticLayerAPI.getMainHistory(42);
    await SemanticLayerAPI.listPullRequests(42);
    await SemanticLayerAPI.getReviewStatus(5);
    await SemanticLayerAPI.checkConflicts(5);
    await SemanticLayerAPI.diffVersions(1, 5);
    assert.deepEqual(callsTo('ReadVersions'), [
        { view: 'history' }, { view: 'pullRequests' }, { view: 'reviewStatus', versionId: 5 },
        { view: 'conflicts', versionId: 5 }, { view: 'diff', fromVersionId: 1, toVersionId: 5 }
    ]);

    host.calls.length = 0;
    assert.deepEqual(await SemanticLayerAPI.listMyPullRequests(42), [{ versionId: 5 }]);
    assert.deepEqual(await SemanticLayerAPI.listLinkedIssues(5), [{ id: 3, title: 't' }]);
    assert.deepEqual(await SemanticLayerAPI.listIssueLinkChoices(5), []);
    assert.deepEqual(callsTo('ReadVersions'), [
        { view: 'myPullRequests' }, { view: 'branchIssues', versionId: 5 }, { view: 'issueLinkChoices', versionId: 5 }
    ]);

    assert.deepEqual(await SemanticLayerAPI.previewEvalCaseCascade(5, ['column:orders.a']), { affected: [] });
    assert.deepEqual(callsTo('EditVersions'), [
        { op: 'test', test: 'evalCaseCascade', versionId: 5, entries: ['column:orders.a'] }
    ]);
});

test('a preview the tool refuses rejects with the tool\'s words, and it never asks for a Branch first', async () => {
    host.calls.length = 0;
    host.tools.CreateBranch = () => { throw new Error('a preview must not open a Branch'); };
    host.tools.EditVersions = () => host.toolError('The Eval Case cascade preview takes a Semantic Layer role');
    await assert.rejects(SemanticLayerAPI.previewEvalCaseCascade(5, ['column:orders.a']), /Semantic Layer role/);
    host.tools.EditVersions = () => ({ success: true, data: { message: 'Nothing was changed.' } });
    await assert.rejects(SemanticLayerAPI.previewEvalCaseCascade(5, ['column:orders.a']), /returned no result/);
    assert.deepEqual(callsTo('CreateBranch'), []);
});

test('the export file is read in large windows and put back together', async () => {
    const file = JSON.stringify({ exportedAt: '2026-12-17T09:00:00', tables: [{ name: 'orders' }] });
    host.calls.length = 0;
    host.tools.ReadVersions = (args) => {
        const from = args.offset || 0;
        const to = Math.min(file.length, from + 30);
        return { success: true, data: { view: 'export', totalChars: file.length, offset: from,
            nextOffset: to < file.length ? to : null, bodyText: file.slice(from, to) } };
    };
    assert.deepEqual(await SemanticLayerAPI.exportVersion(5, 'GLOBAL'), JSON.parse(file));
    callsTo('ReadVersions').forEach(a => assert.deepEqual({ view: a.view, versionId: a.versionId, scope: a.scope, windowChars: a.windowChars },
        { view: 'export', versionId: 5, scope: 'GLOBAL', windowChars: 200000 }));
    assert.ok(callsTo('ReadVersions').length > 1);
});

test('a body cut into windows is read on from each nextOffset and put back together', async () => {
    const whole = JSON.stringify({ entries: [{ category: 'expression', name: 'x'.repeat(30) }], summary: { added: 1 } });
    host.tools.ReadVersions = (args) => {
        const from = args.offset || 0;
        const to = Math.min(whole.length, from + 20);
        return { success: true, data: { view: 'diff', totalChars: whole.length, offset: from,
            nextOffset: to < whole.length ? to : null, bodyText: whole.slice(from, to) } };
    };
    const diff = await SemanticLayerAPI.diffVersions(1, 5);
    assert.deepEqual(diff, JSON.parse(whole));
    const offsets = callsTo('ReadVersions').map(a => a.offset);
    assert.equal(offsets[0], undefined);
    const expected = [];
    for (let o = 20; o < whole.length; o += 20) expected.push(o);
    assert.deepEqual(offsets.slice(1), expected);
    callsTo('ReadVersions').forEach(a => assert.deepEqual({ view: a.view, from: a.fromVersionId, to: a.toVersionId }, { view: 'diff', from: 1, to: 5 }));
});

test('listBranches reads one status per call and joins them; the auto-close rule is read from the setting area', async () => {
    host.tools.ReadVersions = (args) => args.area
        ? { success: true, data: { view: 'branchAutoClose', body: { editable: true, value: { idleDays: 14, nextSweepInMinutes: 30 } } } }
        : { success: true, data: { view: 'branches', body: { main: { versionId: 1 }, branches: [{ versionId: args.status === 'ACTIVE' ? 5 : 6 }] } } };
    assert.deepEqual(await SemanticLayerAPI.listBranches(42, 'ACTIVE,PR_OPEN'), { main: { versionId: 1 }, branches: [{ versionId: 5 }, { versionId: 6 }] });
    assert.deepEqual(await SemanticLayerAPI.getBranchAutoClose(42), { idleDays: 14, nextSweepInMinutes: 30 });
    assert.deepEqual(callsTo('ReadVersions'), [
        { view: 'branches', status: 'ACTIVE' }, { view: 'branches', status: 'PR_OPEN' }, { area: 'branchAutoClose' }
    ]);
});

test('each act is one EditVersions op aimed at the Version, with no Branch asked for first', async () => {
    host.tools.EditVersions = applied('apply', { ok: true });
    host.tools.CreateBranch = () => { throw new Error('a Version act must not open a Branch'); };

    await SemanticLayerAPI.openPullRequest(5, 'title', 'why', ['column:orders.a']);
    await SemanticLayerAPI.cancelPullRequest(5);
    await SemanticLayerAPI.reviewPullRequest(5, 'CHANGES_REQUESTED', 'fix it');
    await SemanticLayerAPI.declinePullRequest(5, 'no');
    await SemanticLayerAPI.mergePullRequest(5);
    await SemanticLayerAPI.partialMergePullRequest(5, ['a:b']);
    await SemanticLayerAPI.mergeBranch(5);
    await SemanticLayerAPI.partialMergeBranch(5, ['a:b']);
    await SemanticLayerAPI.discardBranchChanges(5, ['a:b']);
    await SemanticLayerAPI.rebaseBranch(5);
    await SemanticLayerAPI.updateBranch(5, 'new-name', 'msg');
    await SemanticLayerAPI.reopenBranch(5);
    await SemanticLayerAPI.deleteVersion(5);
    await SemanticLayerAPI.revertMain(2);

    assert.deepEqual(callsTo('EditVersions'), [
        { op: 'openPullRequest', versionId: 5, title: 'title', entries: ['column:orders.a'], description: 'why' },
        { op: 'withdrawPullRequest', versionId: 5 },
        { op: 'reviewPullRequest', versionId: 5, verdict: 'CHANGES_REQUESTED', comment: 'fix it' },
        { op: 'declinePullRequest', versionId: 5, reason: 'no' },
        { op: 'merge', versionId: 5 },
        { op: 'merge', versionId: 5, entries: ['a:b'] },
        { op: 'merge', versionId: 5 },
        { op: 'merge', versionId: 5, entries: ['a:b'] },
        { op: 'discardChanges', versionId: 5, entries: ['a:b'] },
        { op: 'rebaseBranch', versionId: 5 },
        { op: 'editBranch', versionId: 5, branchName: 'new-name', message: 'msg' },
        { op: 'reopenBranch', versionId: 5 },
        { op: 'deleteVersion', versionId: 5 },
        { op: 'revertMain', versionId: 2 }
    ]);
    assert.deepEqual(callsTo('CreateBranch'), []);
});

test('Issue links are EditIssues edits: a closing link per Issue, and one card unlinking all of an Issue\'s links', async () => {
    host.tools.EditIssues = applied('apply', { id: 3 });
    await SemanticLayerAPI.linkIssueToPullRequest('3', 5);
    await SemanticLayerAPI.unlinkIssue('3', ['11', '12']);
    assert.deepEqual(callsTo('EditIssues'), [
        { op: 'edit', id: 3, links: [{ type: 'PULL_REQUEST', refId: '5' }] },
        { op: 'edit', id: 3, unlinkIds: [11, 12] }
    ]);
});

test('the act\'s result comes back when the person applied the card', async () => {
    host.tools.EditVersions = applied('discard', { discarded: 2 });
    assert.deepEqual(await SemanticLayerAPI.discardBranchChanges(5, ['a:b']), { discarded: 2 });
});

test('a cancelled card, a card nobody could be asked, and a refused call all reject with the words said', async () => {
    host.tools.EditVersions = applied('cancel', 'Nothing was written.');
    await assert.rejects(SemanticLayerAPI.mergeBranch(5), /Nothing was written\./);

    host.tools.EditVersions = () => ({ success: true, data: { applied: false, suggestion: { kind: 'branch', act: 'merge' }, message: 'A card is up.' } });
    await assert.rejects(SemanticLayerAPI.mergeBranch(5), /A card is up\./);

    host.tools.EditVersions = () => host.toolError('This tool needs a confirmation that quring cannot put to the person. Nothing was written.');
    await assert.rejects(SemanticLayerAPI.mergeBranch(5), /cannot put to the person/);
});
