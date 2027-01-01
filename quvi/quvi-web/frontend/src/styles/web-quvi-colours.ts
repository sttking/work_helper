// Where every colour token's value comes from in web_quvi — the variable (or, where web_quvi wrote no variable, the part)
// and its value in the light and the dark theme. The values are copies: web_quvi is going away, so nothing here reads it.
// tokens.test.ts holds tokens.css to this table; change a colour here first, with its web_quvi source.
//
// `from` names the web_quvi variable as web_quvi resolves it in that theme — a variable web_quvi leaves alone in the dark
// theme keeps its light value there. A token with no web_quvi counterpart takes a colour web_quvi already has and says
// why in `from`; it never gets a new colour. The light on the glass panes is the one exception: web_quvi drew no glass.

export interface ColourSource {
  from: string;
  value: string;
}

export interface TokenColours {
  light: ColourSource;
  dark: ColourSource;
}

const both = (from: string, value: string): TokenColours => ({ light: { from, value }, dark: { from, value } });
const each = (light: ColourSource, dark: ColourSource): TokenColours => ({ light, dark });
const at = (from: string, value: string): ColourSource => ({ from, value });

const DAQUV_BLUE = '#1785ff';
const WHITE = '#ffffff';
// Avatars stand for a conversation's several participants, which web_quvi never drew (it has one avatar: --daquv-blue-10
// under --daquv-blue). Six of web_quvi's colours that carry white text.
const AVATAR = (from: string, value: string) => both(`${from} (participants — no web_quvi counterpart)`, value);
// The message box is glass: the light on it, and the edge and shadow it and the sidebar float on.
const GLASS = (light: string, dark: string) => each(at('glass — no web_quvi counterpart', light), at('glass — no web_quvi counterpart', dark));

export const WEB_QUVI_COLOURS: Record<string, TokenColours> = {
  '--fill-ground': each(at('--bg-primary', WHITE), at('--bg-primary', '#1e1e1e')),
  '--fill-surface': each(at('--editor-bg', WHITE), at('--editor-bg', '#1e1e1e')),
  '--fill-surface-alt': each(at('--bg-tertiary', '#f3f4f6'), at('--bg-tertiary', '#2d2d30')),
  '--fill-hover': each(at('--editor-hover-bg', '#f3f4f6'), at('--editor-hover-bg', '#2d2d30')),
  '--fill-selected': each(at('--editor-selected-bg', 'rgba(23, 133, 255, 0.1)'), at('--editor-selected-bg', 'rgba(23, 133, 255, 0.2)')),
  '--fill-brand': both('--daquv-blue', DAQUV_BLUE),
  // --daquv-blue-light is --daquv-blue-10 laid on white; on a dark ground it would glare, so the dark theme takes the tint.
  '--fill-brand-weak': each(at('--daquv-blue-light', '#e8f3ff'), at('--daquv-blue-10', 'rgba(23, 133, 255, 0.1)')),
  '--fill-brand-deep': both('--daquv-blue-deep', '#0b3f7a'),
  '--fill-danger': both('--color-red-600 (.button--danger)', '#dc2626'),
  '--fill-danger-weak': each(at('--color-danger-bg', '#fef2f2'), at('--color-danger-bg', 'rgba(247, 118, 142, 0.1)')),
  '--fill-success-weak': each(at('--color-success-bg', '#f0fdf4'), at('--color-success-bg', 'rgba(158, 206, 106, 0.15)')),
  // web_quvi has no --color-warning-bg.
  '--fill-warning-weak': each(at('--color-amber-50', '#fffbeb'), at('--color-amber-500-tint', 'rgba(245, 158, 11, 0.13)')),
  '--fill-scrim': both('.modal background', 'rgba(75, 85, 99, 0.5)'),
  '--fill-avatar-1': AVATAR('--daquv-blue', DAQUV_BLUE),
  '--fill-avatar-2': AVATAR('--color-purple-600', '#7c3aed'),
  '--fill-avatar-3': AVATAR('--daquv-green', '#6aaa5f'),
  '--fill-avatar-4': AVATAR('--color-amber-600', '#d97706'),
  '--fill-avatar-5': AVATAR('--color-indigo-600', '#4f46e5'),
  '--fill-avatar-6': AVATAR('--daquv-blue-deep', '#0b3f7a'),
  '--fill-strong': both('--color-gray-400 (.status-badge dot)', '#9ca3af'),
  '--fill-knob': both('.toggle__thumb', WHITE),
  // The report's page is white paper in both themes — the Canvas draws a page written for a white ground.
  '--fill-page': both('.dashboard-body (dashboard.css background-color: #fff)', WHITE),
  '--fill-inverse': each(at('--tooltip-bg', '#1f2937'), at('--tooltip-bg', '#e5e7eb')),
  '--fill-success': both('--color-green-500 (.status-badge dot)', '#22c55e'),
  '--fill-warning': both('--color-amber-500 (.status-badge dot)', '#f59e0b'),
  '--fill-category-blue': both('--color-blue-500-tint', 'rgba(23, 133, 255, 0.13)'),
  '--fill-category-green': both('--color-green-500-tint', 'rgba(34, 197, 94, 0.13)'),
  '--fill-category-red': both('--color-red-500-tint', 'rgba(239, 68, 68, 0.13)'),
  '--fill-category-amber': both('--color-amber-500-tint', 'rgba(245, 158, 11, 0.13)'),
  '--fill-category-purple': both('--color-purple-500-tint', 'rgba(139, 92, 246, 0.13)'),
  '--fill-category-indigo': both('--color-indigo-500-tint', 'rgba(99, 102, 241, 0.13)'),
  // web_quvi set what is read and what is pressed in one grey; the conversation and the sidebar need a darker one.
  '--text-strong': each(at('db.css .db-sql-monaco (reading text — no web_quvi counterpart)', '#0d1117'), at('--tooltip-bg (reading text — no web_quvi counterpart)', '#e5e7eb')),
  '--text-primary': each(at('--text-primary', '#333333'), at('--text-primary', '#d4d4d4')),
  '--text-secondary': each(at('--text-secondary', '#666666'), at('--text-secondary', '#a0a0a0')),
  '--text-tertiary': each(at('--text-muted', '#999999'), at('--text-muted', '#858585')),
  '--text-brand': both('--daquv-blue', DAQUV_BLUE),
  '--text-on-brand': both('--color-white', WHITE),
  '--text-on-danger': both('--color-white', WHITE),
  // The SQL editor's Monaco theme (db-sql-monaco.js quvi-sql-dark) is dark in both themes — its background and the empty-editor
  // hint (db.css .db-sql-monaco / .db-sql-monaco-placeholder).
  '--fill-code': both('db.css .db-sql-monaco (quvi-sql-dark editor.background)', '#0d1117'),
  '--text-code-muted': both('db.css .db-sql-monaco-placeholder (quvi-sql-dark editorLineNumber.foreground)', '#6e7681'),
  '--text-on-avatar': both('--color-white', WHITE),
  '--text-danger': each(at('--color-danger', '#dc2626'), at('--color-danger', '#f7768e')),
  '--text-success': each(at('--color-success', '#16a34a'), at('--color-success', '#9ece6a')),
  '--text-warning': each(at('--color-warning', '#b45309'), at('--color-warning', '#e0af68')),
  '--text-inverse': each(at('--tooltip-text', '#f9fafb'), at('--tooltip-text', '#1f2937')),
  '--text-category-blue': both('--color-blue-500 (.pill--blue)', DAQUV_BLUE),
  '--text-category-green': both('--color-green-500 (.pill--green)', '#22c55e'),
  '--text-category-red': both('--color-red-500 (.pill--red)', '#ef4444'),
  '--text-category-amber': both('--color-amber-600 (.pill--amber)', '#d97706'),
  '--text-category-purple': both('--color-purple-500 (.pill--purple)', '#8b5cf6'),
  '--text-category-indigo': both('--color-indigo-500 (.pill--indigo)', '#6366f1'),
  '--border-line': each(at('--border-color', '#e5e7eb'), at('--border-color', '#3e3e42')),
  '--border-strong': both('--color-gray-400 (.alert--neutral edge)', '#9ca3af'),
  '--border-brand': both('--daquv-blue', DAQUV_BLUE),
  '--border-brand-weak': both('--daquv-blue-30', 'rgba(23, 133, 255, 0.3)'),
  '--border-danger': each(at('--color-danger-border', '#fecaca'), at('--color-danger-border', 'rgba(247, 118, 142, 0.3)')),
  '--border-warning': both('--color-amber-500 (.toast--warning edge)', '#f59e0b'),
  '--shadow-raised': both('--shadow-sm', '0 1px 2px 0 rgba(0, 0, 0, 0.05)'),
  '--shadow-popover': both('--shadow-lg', '0 10px 15px -3px rgba(0, 0, 0, 0.1), 0 4px 6px -2px rgba(0, 0, 0, 0.05)'),
  '--shadow-overlay': both('--shadow-xl', '0 20px 25px -5px rgba(0, 0, 0, 0.1), 0 10px 10px -5px rgba(0, 0, 0, 0.04)'),
  '--fill-float': each(at('--editor-bg', '#ffffff'), at('--bg-tertiary', '#2d2d30')),
  '--fill-glass': GLASS('rgba(255, 255, 255, 0.74)', 'rgba(59, 61, 66, 0.72)'),
  '--fill-glass-end': GLASS('rgba(243, 245, 248, 0.6)', 'rgba(43, 44, 47, 0.6)'),
  '--border-glass': GLASS('rgba(255, 255, 255, 0.9)', 'rgba(255, 255, 255, 0.1)'),
  '--shadow-float': GLASS('0 10px 30px rgba(15, 23, 42, 0.1), 0 0 0 1px rgba(15, 23, 42, 0.07)', '0 10px 30px rgba(0, 0, 0, 0.45)'),
  '--shadow-float-low': GLASS('0 2px 8px rgba(15, 23, 42, 0.06), 0 0 0 1px rgba(15, 23, 42, 0.07), inset 0 1px 0 rgba(255, 255, 255, 0.6)', '0 2px 8px rgba(15, 23, 42, 0.06), 0 0 0 1px rgba(15, 23, 42, 0.07), inset 0 1px 0 rgba(255, 255, 255, 0.6)'),
};
