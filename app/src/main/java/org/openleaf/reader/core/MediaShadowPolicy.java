package org.openleaf.reader.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * v0.75.0 — deterministic, device-independent keys for ephemeral audio/video
 * shadow rows in the unified {@code media_items} table.
 *
 * <p>The keys are namespaced ({@code audio://v1_…} / {@code video://v1_…}) so a
 * restored backup can identify and discard them: unlike {@code book://…} rows
 * they are not backed by a portable library entry and must be rebuilt from the
 * device's own music library / download prefs. No SAF URI or path is stored in
 * the clear.</p>
 */
public final class MediaShadowPolicy {
    private MediaShadowPolicy() { }

    public static final String AUDIO_PREFIX = "audio://v1_";
    public static final String VIDEO_PREFIX = "video://v1_";

    /** Key for a local music track. The uri is folded into a stable digest. */
    public static String audioPath(String uri) {
        return AUDIO_PREFIX + key(uri);
    }

    /** Key for a completed video download registered in media_dl_index. */
    public static String videoPath(String downloadKey) {
        return VIDEO_PREFIX + key(downloadKey);
    }

    /** True when a media_items.path belongs to an ephemeral audio/video shadow. */
    public static boolean isEphemeralShadowPath(String path) {
        if (path == null) return false;
        return path.startsWith(AUDIO_PREFIX) || path.startsWith(VIDEO_PREFIX);
    }

    /** SHA-256, lowercase first 32 hex chars — pure JVM, no Android dependency. */
    private static String key(String raw) {
        String normalized = raw == null ? "" : raw.trim();
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(normalized.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                sb.append(String.format(Locale.ROOT, "%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is guaranteed by the Java platform; fall back to a
            // deterministic (if weaker) hash so shadow keys stay stable.
            int h = normalized.hashCode();
            return String.format(Locale.ROOT, "%08x%08x%08x%08x", h, h ^ 0x5A5A5A5A,
                    Integer.reverse(h), ~h);
        }
    }
}
