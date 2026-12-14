package org.openleaf.reader.core;

import java.util.Locale;

/** Pure classification helpers for a user-authorized SAF video tree. */
public final class VideoFolderPolicy {
    private VideoFolderPolicy() {}

    public static boolean isDirectory(String mimeType) {
        return "vnd.android.document/directory".equalsIgnoreCase(mimeType == null ? "" : mimeType.trim());
    }

    public static boolean isVideo(String mimeType, String displayName) {
        String mime = mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
        if (mime.startsWith("video/")) return true;
        // Only trust the filename when the provider gives no useful MIME type.
        if (!mime.isEmpty() && !"application/octet-stream".equals(mime)) return false;
        if (displayName == null) return false;
        int dot = displayName.lastIndexOf('.');
        if (dot < 0 || dot == displayName.length() - 1) return false;
        String extension = displayName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (extension) {
            case "3gp", "avi", "m4v", "mkv", "mov", "mp4", "mpeg", "mpg", "ts", "webm", "wmv" -> true;
            default -> false;
        };
    }

    /** Folders always precede videos; within each group names compare case-insensitively. */
    public static int compare(boolean leftDirectory, String leftName, boolean rightDirectory, String rightName) {
        if (leftDirectory != rightDirectory) return leftDirectory ? -1 : 1;
        String left = leftName == null ? "" : leftName;
        String right = rightName == null ? "" : rightName;
        int folded = left.compareToIgnoreCase(right);
        return folded != 0 ? folded : left.compareTo(right);
    }
}
