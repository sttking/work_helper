package com.daquv.quviweb.apps;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Reads every {@code apps/<dir>/manifest.json} app on the classpath once at startup. {@code apps/_kit/} is shared:
 * its files go into each bundle under {@code _kit/}, so a bundle is self-contained and its hash covers them.
 *
 * <p>A hash this product does not own is looked up in the agent's apps, and what comes back is kept: the hash is the
 * content, so the copy is never out of date.
 */
@Component
public class AppBundleStore {

    private static final String ROOT = "classpath*:apps/";
    private static final String KIT_DIR = "_kit";
    private static final String MANIFEST = "manifest.json";

    private final Map<String, AppBundle> byHash;
    private final List<AppBundle> inOrder;
    private final AgentAppSource agent;
    private final AgentBundleCache agentBundles;
    private final Map<String, CompletableFuture<Optional<Map<String, byte[]>>>> inFlight = new ConcurrentHashMap<>();

    public AppBundleStore(ObjectMapper json, AgentAppSource agent,
            @Value("${quvi.apps.agent-cache-max-bytes:104857600}") long agentCacheMaxBytes) {
        this.agent = agent;
        this.agentBundles = new AgentBundleCache(agentCacheMaxBytes);
        Map<String, Map<String, byte[]>> perDir = readAll();
        Map<String, byte[]> kit = perDir.getOrDefault(KIT_DIR, Map.of());

        List<AppBundle> bundles = new ArrayList<>();
        for (Map.Entry<String, Map<String, byte[]>> dir : new TreeMap<>(perDir).entrySet()) {
            byte[] manifestBytes = dir.getValue().get(MANIFEST);
            if (manifestBytes == null) {
                continue;
            }
            AppManifest manifest = parse(json, dir.getKey(), manifestBytes);
            Map<String, byte[]> files = new LinkedHashMap<>(dir.getValue());
            kit.forEach((path, bytes) -> files.put(KIT_DIR + "/" + path, bytes));
            bundles.add(new AppBundle(manifest, AppBundle.hashOf(files), Map.copyOf(files)));
        }
        this.inOrder = List.copyOf(bundles);
        Map<String, AppBundle> index = new LinkedHashMap<>();
        bundles.forEach(b -> index.put(b.hash(), b));
        this.byHash = Map.copyOf(index);
    }

    public List<AppBundle> all() {
        return inOrder;
    }

    public Optional<AppBundle> byHash(String hash) {
        return Optional.ofNullable(byHash.get(hash));
    }

    /**
     * The files of the bundle at this hash: this product's own first, then the agent's. One fetch serves callers that ask
     * for the same hash at once.
     *
     * @throws AgentAppsUnavailableException when the hash is not this product's and the agent could not be asked
     */
    public Optional<Map<String, byte[]>> files(String hash) {
        Optional<AppBundle> own = byHash(hash);
        if (own.isPresent()) {
            return Optional.of(own.get().files());
        }
        Map<String, byte[]> kept = agentBundles.get(hash);
        if (kept != null) {
            return Optional.of(kept);
        }
        CompletableFuture<Optional<Map<String, byte[]>>> mine = new CompletableFuture<>();
        CompletableFuture<Optional<Map<String, byte[]>>> running = inFlight.putIfAbsent(hash, mine);
        if (running != null) {
            try {
                return running.join();
            } catch (CompletionException e) {
                throw (RuntimeException) e.getCause();
            }
        }
        try {
            Optional<Map<String, byte[]>> fetched = agent.bundle(hash);
            fetched.ifPresent(files -> agentBundles.put(hash, files));
            mine.complete(fetched);
            return fetched;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inFlight.remove(hash);
        }
    }

    private static AppManifest parse(ObjectMapper json, String dir, byte[] manifestBytes) {
        try {
            AppManifest manifest = json.readValue(manifestBytes, AppManifest.class);
            if (manifest.id() == null || !manifest.id().equals(dir)) {
                throw new IllegalStateException("apps/" + dir + "/manifest.json: id must equal the directory name, got " + manifest.id());
            }
            return manifest;
        } catch (IOException e) {
            throw new UncheckedIOException("apps/" + dir + "/manifest.json is not valid", e);
        }
    }

    private static Map<String, Map<String, byte[]>> readAll() {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Map<String, Map<String, byte[]>> perDir = new LinkedHashMap<>();
        try {
            List<String> roots = new ArrayList<>();
            for (Resource root : resolver.getResources(ROOT)) {
                String url = root.getURL().toString();
                roots.add(url.endsWith("/") ? url : url + "/");
            }
            for (Resource resource : resolver.getResources(ROOT + "**")) {
                String url = resource.getURL().toString();
                if (!resource.isReadable() || url.endsWith("/")) {
                    continue;
                }
                String root = roots.stream().filter(url::startsWith).findFirst().orElse(null);
                if (root == null) {
                    continue;
                }
                String relative = url.substring(root.length());
                int slash = relative.indexOf('/');
                if (slash < 0) {
                    continue;
                }
                try (InputStream in = resource.getInputStream()) {
                    perDir.computeIfAbsent(relative.substring(0, slash), d -> new LinkedHashMap<>())
                            .put(relative.substring(slash + 1), in.readAllBytes());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the app bundles on the classpath", e);
        }
        return perDir;
    }
}
