package com.daquv.quviweb.apps;

/**
 * The policy of {@code /workers/**}, where the build puts the workers that read a file somebody else made. A worker
 * loaded from an address follows the policy of its own response, not the page's: this one takes its origin away, so it
 * reaches no storage or session, leaves it no network, and lets it run WebAssembly, which the console's policy refuses.
 */
final class ConfinedWorkers {

    static final String PATH_PREFIX = "/workers/";

    // Never allow-same-origin, connect-src or 'self': what the worker needs is handed to it in messages.
    static final String POLICY = "sandbox allow-scripts; default-src 'none'; script-src 'wasm-unsafe-eval'";

    private ConfinedWorkers() {
    }
}
