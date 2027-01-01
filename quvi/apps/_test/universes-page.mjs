// The Universes screen as the app stands it: its markup cut from index.html, the globals the copied web_quvi code reads, the tools
// answering as `spec` says (universes-tools.mjs), and the screen mounted and opened once at `address`. Messages come back as their
// keys with the arguments after a space. Not a `*.test.mjs`.
import { curationPage, screenMarkup } from './curation-page.mjs';
import { universesTools, tick } from './universes-tools.mjs';
import '../admin/shared/escape.js';

export { tick };

/** → the document, after the first read has drawn. `roles` are the host context's roles (null: unknown — nothing hidden). */
export async function universesPage(spec, { address = '/admin/universes', roles = null } = {}) {
    const doc = await curationPage(screenMarkup('universes-content'), address);
    await universesTools(spec, { connect: false });
    const { useRoles } = await import('../admin/core/roles.js');
    useRoles(roles);
    await import('../admin/shared/clip.js');
    const { Universes } = await import('../admin/operations/universes.js');
    Universes.mount();
    await Universes.open();
    await tick();
    return doc;
}
