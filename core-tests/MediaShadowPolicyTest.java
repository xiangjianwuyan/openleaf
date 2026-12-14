package org.openleaf.reader;

import org.openleaf.reader.core.MediaShadowPolicy;

public final class MediaShadowPolicyTest {
    private static int passed = 0;
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError("FAIL: " + name);
        passed++;
    }

    public static void main(String[] args) {
        String a1 = MediaShadowPolicy.audioPath("content://com.android.providers.media/123");
        String a2 = MediaShadowPolicy.audioPath("content://com.android.providers.media/123");
        String a3 = MediaShadowPolicy.audioPath("content://com.android.providers.media/999");
        check(a1.equals(a2), "audio key deterministic");
        check(!a1.equals(a3), "different uri -> different key");
        check(a1.startsWith(MediaShadowPolicy.AUDIO_PREFIX), "audio namespace");
        check(a1.length() == MediaShadowPolicy.AUDIO_PREFIX.length() + 32, "audio key length");
        check(a1.indexOf("content:") < 0, "no plaintext uri");

        String v1 = MediaShadowPolicy.videoPath("c0ffee");
        check(v1.startsWith(MediaShadowPolicy.VIDEO_PREFIX), "video namespace");
        check(v1.equals(MediaShadowPolicy.videoPath("c0ffee")), "video key deterministic");
        check(!v1.equals(MediaShadowPolicy.videoPath("deadbeef")), "video keys differ");
        check(!a1.equals(v1), "audio/video namespaces disjoint");

        check(MediaShadowPolicy.isEphemeralShadowPath(a1), "audio marked ephemeral");
        check(MediaShadowPolicy.isEphemeralShadowPath(v1), "video marked ephemeral");
        check(!MediaShadowPolicy.isEphemeralShadowPath("book://12.txt"), "book not ephemeral");
        check(!MediaShadowPolicy.isEphemeralShadowPath("/storage/emulated/0/a.mp3"), "path not ephemeral");
        check(!MediaShadowPolicy.isEphemeralShadowPath(null), "null safe");
        check(!MediaShadowPolicy.isEphemeralShadowPath(""), "empty safe");
        check(!MediaShadowPolicy.isEphemeralShadowPath("audio://v9_abc"), "future namespace safe");

        System.out.println("MediaShadowPolicyTest: " + passed + " checks passed");
    }
}
