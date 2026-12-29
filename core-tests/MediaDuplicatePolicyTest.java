package org.openleaf.reader;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import org.openleaf.reader.core.MediaDuplicatePolicy;

/**
 * 文件名：MediaDuplicatePolicyTest.java
 * 所属模块：纯 JVM / 本地媒体导入测试
 * 文件职责：验证疑似重复候选的多信号判定，确保文件名不会单独导致合并提示。
 */
public final class MediaDuplicatePolicyTest {
    private static int passed;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        passed++;
    }

    private static MediaDuplicatePolicy.Incoming incoming(String kind, String name, long size,
            String title, String creator, String collection, String sha, String location) {
        return new MediaDuplicatePolicy.Incoming(
                kind, name, size, title, creator, collection, sha, location);
    }

    private static MediaDuplicatePolicy.Existing existing(String id, String kind, String name, long size,
            String title, String creator, String collection, String sha, String location) {
        return new MediaDuplicatePolicy.Existing(
                id, kind, name, size, title, creator, collection, sha, location);
    }

    private static String sha(char digit) {
        char[] value = new char[64];
        Arrays.fill(value, digit);
        return new String(value);
    }

    private static MediaDuplicatePolicy.Candidate onlyCandidate(
            MediaDuplicatePolicy.Incoming in, MediaDuplicatePolicy.Existing old) {
        List<MediaDuplicatePolicy.Candidate> candidates =
                MediaDuplicatePolicy.findCandidates(in, Collections.singletonList(old));
        check(candidates.size() == 1, "expected exactly one candidate");
        return candidates.get(0);
    }

    private static void has(MediaDuplicatePolicy.Candidate candidate,
            MediaDuplicatePolicy.MatchReason reason, String label) {
        check(candidate.reasons.contains(reason), label);
    }

    public static void main(String[] args) {
        MediaDuplicatePolicy.Incoming sameName = incoming(
                "book", "Journey.epub", 100, "Journey", "A", "", "sha-new", "loc-new");
        MediaDuplicatePolicy.Existing differentContent = existing(
                "old-1", "book", "Journey.epub", 200, "Other title", "B", "", "sha-old", "loc-old");
        check(MediaDuplicatePolicy.findCandidates(sameName, Collections.singletonList(differentContent)).isEmpty(),
                "same filename alone is not duplicate evidence");

        MediaDuplicatePolicy.Candidate sizeMatch = onlyCandidate(
                incoming("book", "new.epub", 100, "", "", "", null, "loc-new"),
                existing("same-size", "book", "old.epub", 100, "", "", "", null, "loc-old"));
        has(sizeMatch, MediaDuplicatePolicy.MatchReason.SAME_SIZE, "equal known size is candidate evidence");

        MediaDuplicatePolicy.Candidate metadataMatch = onlyCandidate(
                incoming("audio", "new.mp3", 100, "  Ａlbum One ", "Artist", "Collection", null, "loc-new"),
                existing("metadata", "audio", "old.mp3", 900, "album one", "artist", "", null, "loc-old"));
        has(metadataMatch, MediaDuplicatePolicy.MatchReason.SIMILAR_METADATA,
                "normalized title and creator are candidate evidence");

        MediaDuplicatePolicy.Candidate hashMatch = onlyCandidate(
                incoming("video", "new.mp4", 100, "", "", "", sha('A'), "loc-new"),
                existing("hash", "video", "old.mp4", 999, "", "", "", sha('a'), "loc-old"));
        has(hashMatch, MediaDuplicatePolicy.MatchReason.EXACT_SHA256, "equal known hashes are candidate evidence");

        MediaDuplicatePolicy.Candidate combined = onlyCandidate(
                incoming("book", "new.epub", 100, "Title", "Author", "", sha('b'), "loc-new"),
                existing("combined", "book", "old.epub", 100, "title", "author", "", sha('B'), "loc-old"));
        check(combined.reasons.size() == 3, "all independent match reasons are retained");

        check(MediaDuplicatePolicy.findCandidates(
                incoming("book", "new.epub", 100, "", "", "", sha('c'), "loc-new"),
                Collections.singletonList(existing(
                        "other-kind", "comic", "old.cbz", 100, "", "", "", sha('C'), "loc-old"))).isEmpty(),
                "different media kinds are never duplicate candidates");

        check(MediaDuplicatePolicy.findCandidates(
                incoming("audio", "track.mp3", 100, "Song", "", "", sha('d'), "same-location"),
                Collections.singletonList(existing(
                        "already-indexed", "audio", "track.mp3", 100, "Song", "", "", sha('D'), "same-location"))).isEmpty(),
                "same physical location is already indexed, not a duplicate candidate");

        List<MediaDuplicatePolicy.Candidate> sorted = MediaDuplicatePolicy.findCandidates(
                incoming("book", "new.epub", 100, "Title", "", "", null, "loc-new"),
                Arrays.asList(
                        existing("z", "book", "z.epub", 100, "", "", "", null, "z-loc"),
                        existing("a", "book", "a.epub", 100, "", "", "", null, "a-loc")));
        check(sorted.size() == 2 && "a".equals(sorted.get(0).itemId) && "z".equals(sorted.get(1).itemId),
                "candidate order is deterministic by item ID");
        check(MediaDuplicatePolicy.findCandidates(null, Collections.emptyList()).isEmpty(),
                "null incoming value is safe");
        check(MediaDuplicatePolicy.findCandidates(
                incoming("book", "new.epub", 10, "", "", "", null, "loc"),
                null).isEmpty(), "null existing list is safe");

        System.out.println("MediaDuplicatePolicyTest: " + passed + " checks passed");
    }
}
