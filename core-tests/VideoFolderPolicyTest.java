package org.openleaf.reader.core;

public final class VideoFolderPolicyTest {
    private static int checks;
    private static void check(boolean value, String label) {
        checks++;
        if (!value) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        check(VideoFolderPolicy.isDirectory("vnd.android.document/directory"), "SAF directory MIME");
        check(!VideoFolderPolicy.isDirectory("video/mp4"), "video MIME is not a folder");
        check(VideoFolderPolicy.isVideo("video/mp4", "clip.bin"), "video MIME takes precedence");
        check(VideoFolderPolicy.isVideo(null, "CLIP.MP4"), "extension is case insensitive");
        check(VideoFolderPolicy.isVideo("application/octet-stream", "clip.mkv"), "generic MIME extension fallback");
        check(!VideoFolderPolicy.isVideo("image/jpeg", "poster.jpg"), "image excluded");
        check(!VideoFolderPolicy.isVideo("image/jpeg", "poster.mp4"), "explicit non-video MIME wins over extension");
        check(!VideoFolderPolicy.isVideo("text/plain", "notes.mkv"), "document MIME wins over extension");
        check(!VideoFolderPolicy.isVideo(null, "README"), "extensionless file excluded");
        check(!VideoFolderPolicy.isVideo(null, "clip.mp4.tmp"), "suffix must be final extension");
        check(VideoFolderPolicy.compare(true, "Z", false, "A") < 0, "folders precede videos");
        check(VideoFolderPolicy.compare(false, "Alpha", false, "beta") < 0, "names compare case-insensitively");
        check(VideoFolderPolicy.compare(true, null, true, "Folder") < 0, "null name sorts safely");
        System.out.println("PASS " + checks + " video folder policy checks");
    }
}
