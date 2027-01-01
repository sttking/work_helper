package com.daquv.quviweb.apps;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The fonts the product ships under the SIL Open Font License, with each one's license text, served to every app at
 * {@code _fonts/<path>} beside the bundle's own files. A bundle that an agent stores holds text only, so a font file cannot be in
 * one; {@code font-src 'self'} lets the app load it from its own address instead.
 *
 * <p>Only the names below are served — the path comes from the request, so nothing is read by a name the caller gave.
 */
@Component
public class ProductFonts {

    public static final String PREFIX = "_fonts/";

    private static final String ROOT = "apps-fonts/";
    private static final Set<String> SERVED = Set.of(
            "pretendard/PretendardVariable.woff2", "pretendard/OFL.txt",
            "jetbrains-mono/JetBrainsMono-Regular.woff2", "jetbrains-mono/JetBrainsMono-Bold.woff2", "jetbrains-mono/OFL.txt");

    private final Map<String, byte[]> read = new ConcurrentHashMap<>();

    /** @param path the file path inside the bundle, starting with {@link #PREFIX} */
    public Optional<byte[]> file(String path) {
        if (!path.startsWith(PREFIX) || !SERVED.contains(path.substring(PREFIX.length()))) {
            return Optional.empty();
        }
        String name = path.substring(PREFIX.length());
        byte[] kept = read.get(name);
        if (kept == null) {
            ClassPathResource resource = new ClassPathResource(ROOT + name);
            if (!resource.exists()) {
                return Optional.empty();
            }
            try (InputStream in = resource.getInputStream()) {
                kept = in.readAllBytes();
            } catch (IOException e) {
                return Optional.empty();
            }
            read.put(name, kept);
        }
        return Optional.of(kept);
    }
}
