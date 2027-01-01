package com.daquv.quviagent.words;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** The test's own thread speaks English, so a card's words can be asserted. */
public final class InEnglish implements BeforeEachCallback, AfterEachCallback {

    private static final ExtensionContext.Namespace OURS = ExtensionContext.Namespace.create(InEnglish.class);

    @Override
    public void beforeEach(ExtensionContext context) {
        context.getStore(OURS).put("scope", Words.speak("en"));
    }

    @Override
    public void afterEach(ExtensionContext context) {
        context.getStore(OURS).remove("scope", Words.Scope.class).close();
    }

    /** Work a test hands to another thread, in English there too. */
    public static <T> CompletableFuture<T> async(Supplier<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try (Words.Scope english = Words.speak("en")) {
                return work.get();
            }
        });
    }
}
