// Purpose: boundary — the Agent screen's reads and writes reach the general tools the agent also uses, with the arguments those
// tools take: web_quvi's `/api/admin/agent/*`·`/decision-training/*`·`/decoding-rules/*`·`/column-profiles/*` reads become views of
// ListContexts (area agentNodes·toolTuning), ReadTraining and ListDecodingRules whose body is the same REST `data`, and the writes
// become the existing editing tools that aim by name (EditContext·AddContext·DeleteContext and their areas agentNodes·agentTags·
// toolTuning, EditDecodingRules). No app-only tool is called.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage, serveAgent, host, settle } from './agent-page.mjs';

await agentPage({ roles: ['SL_EDITOR'] });
serveAgent();
const { apiGet, apiPost } = await import('../admin/core/agent-api.js');
const { setCurrent } = await import('../admin/core/branch-write.js');
// 쓰기는 Branch 위에서 — main 이면 쓰기 앞에 Branch 를 묻는다(core/branch-write.js).
setCurrent({ versionId: 7, branchName: 'b1', isMain: false });

const decided = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result } });

function lastCall(name) {
    const found = host.calls.filter(c => c.name === name);
    assert.ok(found.length, name + ' was not called');
    return found[found.length - 1].arguments;
}

test('node 배선의 읽기 — ListContexts area agentNodes 의 view nodes·node·nodeContext(고르던 배선째)', async () => {
    host.reads.ListAgentNodes = () => ({ groups: [{ agentType: 'NL2SQL', nodes: [] }] });
    assert.deepEqual(await apiGet('/agent/nodes?versionId=7'), [{ agentType: 'NL2SQL', nodes: [] }]);
    assert.deepEqual(lastCall('ListContexts'), { area: 'agentNodes', view: 'nodes' });
    host.reads.GetAgentNode = (a) => ({ nodeType: a.nodeType });
    assert.deepEqual(await apiGet('/agent/nodes/SQL_AGENT?versionId=7'), { nodeType: 'SQL_AGENT' });
    assert.deepEqual(lastCall('ListContexts'), { area: 'agentNodes', view: 'node', filters: { nodeType: 'SQL_AGENT' } });
    host.reads.GetAgentNodeContext = (a) => ({ nodeType: a.nodeType });
    await apiGet('/agent/nodes/SQL_AGENT/context?versionId=7&systemPromptDescription=v2&toolNames=&residentToolsDefault=true');
    assert.deepEqual(lastCall('ListContexts'), { area: 'agentNodes', view: 'nodeContext',
        filters: { nodeType: 'SQL_AGENT', systemPromptDescription: 'v2', toolNames: '', residentToolsDefault: true } });
    await apiGet('/settings?versionId=7');
    assert.deepEqual(lastCall('ListContexts'), { area: 'agentNodes', view: 'universeSetting' });
});

test('본문 목록은 같은 영역의 view, Tool Tuning 은 ListContexts 의 toolTuning 영역', async () => {
    host.reads.ListAgentPrompts = () => ({ prompts: [{ promptId: 1, name: 'sql_agent', description: 'v1' }] });
    host.reads.ListAgentTools = () => ({ tools: [{ id: 2, toolName: 'ExecuteSql', description: 'd', parameters: '{}' }] });
    host.reads.ListAgentResponseFormats = () => ({ formats: [{ id: 3, formatName: 'answer' }] });
    assert.equal((await apiGet('/agent/prompts?versionId=7')).length, 1);
    assert.deepEqual(lastCall('ListContexts'), { area: 'agentNodes', view: 'prompts' });
    assert.equal((await apiGet('/agent/tools')).length, 1);
    assert.deepEqual(lastCall('ListContexts'), { area: 'agentNodes', view: 'tools' });
    assert.equal((await apiGet('/agent/response-formats')).length, 1);
    assert.deepEqual(lastCall('ListContexts'), { area: 'agentNodes', view: 'responseFormats' });
    const routed = host.tools.ListContexts;
    host.tools.ListContexts = () => ({ success: true, data: { body: { value: { versionId: 7, descriptions: { A: 'x' }, responses: [] } } } });
    assert.deepEqual(await apiGet('/agent/tool-tuning?versionId=7'), { descriptions: { A: 'x' }, responses: [] });
    assert.deepEqual(lastCall('ListContexts'), { area: 'toolTuning' });
    host.tools.ListContexts = routed;
});

test('Decision Training 은 ReadTraining, Decoding Rule·Column Profile 은 ListDecodingRules 의 view', async () => {
    host.reads.ListDecisionTrainingExamples = () => ({ items: [], total: 0 });
    await apiGet('/decision-training/examples?nodeType=LABEL_REVIEW&status=USED&answer=&page=2&size=50&versionId=7');
    assert.deepEqual(lastCall('ReadTraining'), { view: 'trainingSet', node: 'LABEL_REVIEW', status: 'USED', page: 2, size: 50 });
    host.reads.GetDecisionTrainingExample = (a) => ({ id: a.id });
    assert.deepEqual(await apiGet('/decision-training/examples/9?versionId=7'), { id: 9 });
    assert.deepEqual(lastCall('ReadTraining'), { view: 'example', id: 9 });
    host.reads.ListDecisionTrainingRuns = () => ({ runs: [{ id: 1 }] });
    assert.deepEqual(await apiGet('/decision-training/runs?nodeType=LABEL_REVIEW&polled=true'), [{ id: 1 }]);
    assert.deepEqual(lastCall('ReadTraining'), { view: 'runList', node: 'LABEL_REVIEW' });
    host.reads.GetDecisionTrainingRun = (a) => ({ id: a.id });
    assert.deepEqual(await apiGet('/decision-training/runs/4'), { id: 4 });
    assert.deepEqual(lastCall('ReadTraining'), { view: 'runResult', runId: 4 });
    host.reads.GetDecisionTrainingSummary = (a) => ({ node: a.nodeType });
    assert.deepEqual(await apiGet('/decision-training/summary?nodeType=SCHEMA_LINKING'), { node: 'SCHEMA_LINKING' });
    assert.deepEqual(lastCall('ReadTraining'), { view: 'summary', node: 'SCHEMA_LINKING' });
    host.reads.ListColumnProfileValues = (a) => ({ items: [], profileId: a.profileId });
    await apiGet('/column-profiles/5/values?page=0&size=100');
    assert.deepEqual(lastCall('ListDecodingRules'), { view: 'profileValuePage', profileId: 5, page: 0, limit: 100 });
    host.reads.GetDraftColumnProfile = () => ({});
    await apiGet('/column-profiles/draft?universeSourceId=3&tableName=t&columnName=c');
    assert.deepEqual(lastCall('ListDecodingRules'),
        { view: 'draftProfile', target: { universeSourceId: 3, tableName: 't', columnName: 'c' } });
});

test('배선 Apply 는 agentNodes 영역의 카드다 — 빈 patch 는 켜기, delete 는 끄기', async () => {
    host.tools.EditContext = () => decided({ message: 'ok' });
    await apiPost('/agent/nodes/SQL_AGENT?versionId=7', { systemPromptDescription: 'v2', toolNames: ['ExecuteSql'] });
    assert.deepEqual(lastCall('EditContext'),
        { area: 'agentNodes', op: 'update', id: 'SQL_AGENT', values: { systemPromptDescription: 'v2', toolNames: ['ExecuteSql'] } });
    await apiPost('/agent/nodes/LABEL', {});
    assert.deepEqual(lastCall('EditContext'), { area: 'agentNodes', op: 'enable', id: 'LABEL' });
    await apiPost('/agent/nodes/LABEL/delete');
    assert.deepEqual(lastCall('EditContext'), { area: 'agentNodes', op: 'disable', id: 'LABEL' });
});

test('prompt·tool·response format 의 본문은 이름으로 겨눈다 — 목록에서 읽은 id 의 이름', async () => {
    host.reads.ListAgentPrompts = () => ({ prompts: [{ promptId: 11, name: 'sql_agent', description: 'v1', content: 'a' }] });
    host.reads.ListAgentTools = () => ({ tools: [{ id: 12, toolName: 'ExecuteSql', description: 'd', parameters: '{}' }] });
    host.reads.ListAgentResponseFormats = () => ({ formats: [{ id: 13, formatName: 'answer', schema: '{}' }] });
    await apiGet('/agent/prompts');
    await apiGet('/agent/tools');
    await apiGet('/agent/response-formats');
    host.tools.EditContext = () => ({ success: true, data: { message: 'ok' } });
    host.tools.AddContext = () => ({ success: true, data: { message: 'ok', name: 'sql_agent' } });
    host.tools.DeleteContext = () => ({ success: true, data: 'deleted' });

    await apiPost('/agent/prompts/11?versionId=7', { content: 'b' });
    assert.deepEqual(lastCall('EditContext'), { type: 'prompt', name: 'sql_agent', description: 'v1', content: 'b' });
    await apiPost('/agent/prompts?versionId=7', { promptName: 'sql_agent', description: 'v2', content: 'c' });
    assert.deepEqual(lastCall('AddContext'), { type: 'prompt', name: 'sql_agent', description: 'v2', content: 'c' });
    await apiPost('/agent/prompts/11/delete?versionId=7');
    assert.deepEqual(lastCall('DeleteContext'), { type: 'prompt', name: 'sql_agent', description: 'v1' });
    // 바뀐 칸만 — 도구는 바뀌지 않은 호출을 거절한다.
    await apiPost('/agent/tools/12', { description: 'd', parameters: '{"type":"object"}' });
    assert.deepEqual(lastCall('EditContext'), { type: 'tool', name: 'ExecuteSql', content: '{"type":"object"}' });
    await apiPost('/agent/response-formats/13', { schema: '{"a":1}' });
    assert.deepEqual(lastCall('EditContext'), { type: 'responseFormat', name: 'answer', content: '{"a":1}' });

    host.tools.EditContext = () => decided({ message: 'ok' });
    await apiPost('/agent/prompts/11/agent-types', { agentTypes: ['NL2SQL'] });
    assert.deepEqual(lastCall('EditContext'), { area: 'agentTags', op: 'update', id: 'prompt:sql_agent', values: { agentTypes: ['NL2SQL'] } });
    await apiPost('/agent/response-formats/13/agent-types', { agentTypes: [] });
    assert.deepEqual(lastCall('EditContext'), { area: 'agentTags', op: 'update', id: 'responseFormat:answer', values: { agentTypes: [] } });
});

test('Tool Tuning 저장은 통째로 바꾼다 — 지운 tool 의 description 은 null 로 걷는다', async () => {
    host.tools.ListContexts = () => ({ success: true, data: { body: { value: { descriptions: { A: 'x', B: 'y' }, responses: [] } } } });
    host.tools.EditContext = () => decided({ message: 'ok' });
    await apiPost('/agent/tool-tuning?versionId=7', { descriptions: { A: 'z' }, responses: [{ id: 'r1' }] });
    assert.deepEqual(lastCall('EditContext'),
        { area: 'toolTuning', op: 'set', values: { descriptions: { A: 'z', B: null }, responses: [{ id: 'r1' }] } });
});

test('Decoding Rule 은 EditDecodingRules — column 은 Table.column, * 규칙과 답변 본문 규칙은 kind 로', async () => {
    const target = { universeSourceId: 1, dbName: null, schemaName: 's', tableName: 'ORDERS', columnName: 'STATUS' };
    host.reads.ListDecodingRuleCandidateColumns = () => ({ columns: [{ target, semanticName: 'Orders.status' }] });
    host.reads.ListDecodingRuleRows = () => ({ rules: [
        { id: 1, kind: 'VALUE_PENALTY', targetKey: '*', target: null, enabled: true, params: { strength: '2' } },
        { id: 2, kind: 'VALUE_PENALTY', targetKey: 'k', target, semanticName: 'Orders.status', enabled: true, params: { strength: '3' } },
        { id: 3, kind: 'CHARSET_PENALTY', target: null, enabled: true, params: { strength: '5', sets: 'HAN' } }
    ] });
    await apiGet('/decoding-rules/candidate-columns');
    await apiGet('/decoding-rules');
    host.tools.EditDecodingRules = () => ({ success: true, data: { column: 'Orders.status' } });

    await apiPost('/decoding-rules?versionId=7', { kind: 'VALUE_PENALTY', target, enabled: true, params: { strength: '4' } });
    assert.deepEqual(lastCall('EditDecodingRules'), { op: 'add', kind: 'VALUE_PENALTY', column: 'Orders.status', strength: 4 });
    await apiPost('/decoding-rules/2', { kind: 'VALUE_PENALTY', target, enabled: false, params: { strength: '3' } });
    assert.deepEqual(lastCall('EditDecodingRules'), { op: 'edit', kind: 'VALUE_PENALTY', column: 'Orders.status', enabled: false });
    await apiPost('/decoding-rules/1', { kind: 'VALUE_PENALTY', target: null, enabled: false, params: { strength: '2' } });
    assert.deepEqual(lastCall('EditDecodingRules'), { op: 'edit', kind: 'VALUE_PENALTY', column: '*', enabled: false, stopFollowers: true });
    await apiPost('/decoding-rules/3', { kind: 'CHARSET_PENALTY', enabled: true, params: { strength: '5', sets: 'HAN,KATAKANA' } });
    assert.deepEqual(lastCall('EditDecodingRules'), { op: 'edit', kind: 'CHARSET_PENALTY', sets: ['HAN', 'KATAKANA'] });
    await apiPost('/decoding-rules/2/delete', {});
    assert.deepEqual(lastCall('EditDecodingRules'), { op: 'delete', kind: 'VALUE_PENALTY', column: 'Orders.status' });
});

test('앱에 없는 길 — Custom Context 탭의 읽기·쓰기와 Column Profile 지금 수집은 도구로 가지 않는다', async () => {
    const before = host.calls.length;
    await assert.rejects(apiGet('/agent/custom-context?versionId=7'), /No tool answers GET \/agent\/custom-context/);
    await assert.rejects(apiPost('/column-profiles/collect?ruleId=2', {}), /No tool answers POST/);
    await settle();
    assert.equal(host.calls.length, before);
});
