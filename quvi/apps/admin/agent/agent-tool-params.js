/** tool 의 parameters(JSON Schema 글)를 읽는 창의 인자 표 한 줄씩으로 푼다. 화면의 상태를 읽지 않는다. */

const MAX_DEPTH = 4;

function typeOf(schema) {
    if (Array.isArray(schema.type)) return schema.type.join(' | ');
    if (schema.type) return String(schema.type);
    const alternatives = schema.anyOf || schema.oneOf;
    if (Array.isArray(alternatives)) {
        return alternatives.map(a => (a && typeof a === 'object' ? typeOf(a) : '')).filter(Boolean).join(' | ');
    }
    return schema.enum ? 'enum' : '';
}

function walk(schema, prefix, depth, rows) {
    const props = schema.properties;
    if (!props || typeof props !== 'object' || depth > MAX_DEPTH) return;
    const required = new Set(Array.isArray(schema.required) ? schema.required : []);
    Object.entries(props).forEach(([name, raw]) => {
        const sub = raw && typeof raw === 'object' ? raw : {};
        rows.push({
            name: prefix + name,
            type: typeOf(sub),
            required: required.has(name),
            description: typeof sub.description === 'string' ? sub.description : '',
            choices: Array.isArray(sub.enum) ? sub.enum.map(String) : []
        });
        walk(sub, prefix + name + '.', depth + 1, rows);
        if (sub.items && typeof sub.items === 'object') walk(sub.items, prefix + name + '[].', depth + 1, rows);
    });
}

/**
 * 객체 인자의 칸을 위에서 아래로 늘어놓는다 — 안쪽 객체는 `a.b`, 배열 원소는 `a[].b`.
 * 읽을 수 없는 글이면 null(화면은 JSON 그대로를 보인다), 인자가 없으면 빈 배열이다.
 */
export function schemaRows(parameters) {
    let schema;
    try {
        schema = typeof parameters === 'string' ? JSON.parse(parameters) : parameters;
    } catch (e) {
        return null;
    }
    if (!schema || typeof schema !== 'object') return null;
    const rows = [];
    walk(schema, '', 0, rows);
    return rows;
}
