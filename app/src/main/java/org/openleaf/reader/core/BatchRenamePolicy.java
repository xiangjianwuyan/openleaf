package org.openleaf.reader.core;

import com.google.re2j.Matcher;
import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 纯 JVM 线性时间正则批量重命名策略（v0.76.0，基于 re2j，防 ReDoS 回溯卡死）。
 * 生成确定性实时预览，自动拦截非法文件名、批内重名（忽略大小写）与未选中同目录文件冲突。
 */
public final class BatchRenamePolicy {

    private BatchRenamePolicy() {}

    public enum Status {
        UNCHANGED,
        READY,
        INVALID_NAME,
        DUPLICATE_TARGET,
        COLLIDES_EXISTING
    }

    public static final class SourceItem {
        public final String id;
        public final String currentName;
        public final boolean directory;

        public SourceItem(String id, String currentName, boolean directory) {
            this.id = id == null ? "" : id;
            this.currentName = currentName == null ? "" : currentName;
            this.directory = directory;
        }
    }

    public static final class Options {
        public final String findPattern;
        public final String replacement;
        public final boolean useRegex;
        public final boolean ignoreCase;
        public final boolean preserveExtension;
        public final int startIndex;
        public final int step;

        public Options(
                String findPattern,
                String replacement,
                boolean useRegex,
                boolean ignoreCase,
                boolean preserveExtension,
                int startIndex,
                int step) {
            this.findPattern = findPattern == null ? "" : findPattern;
            this.replacement = replacement == null ? "" : replacement;
            this.useRegex = useRegex;
            this.ignoreCase = ignoreCase;
            this.preserveExtension = preserveExtension;
            this.startIndex = Math.max(0, startIndex);
            this.step = step <= 0 ? 1 : step;
        }
    }

    public static final class RenameItem {
        public final String id;
        public final String currentName;
        public final String targetName;
        public final Status status;
        public final String reason;

        public RenameItem(String id, String currentName, String targetName, Status status, String reason) {
            this.id = id;
            this.currentName = currentName;
            this.targetName = targetName;
            this.status = status;
            this.reason = reason == null ? "" : reason;
        }
    }

    public static final class Plan {
        public final List<RenameItem> items;
        public final String patternError;
        public final int readyCount;
        public final int unchangedCount;
        public final int invalidCount;
        public final int duplicateCount;
        public final int collisionCount;

        public Plan(
                List<RenameItem> items,
                String patternError,
                int readyCount,
                int unchangedCount,
                int invalidCount,
                int duplicateCount,
                int collisionCount) {
            this.items = Collections.unmodifiableList(items);
            this.patternError = patternError;
            this.readyCount = readyCount;
            this.unchangedCount = unchangedCount;
            this.invalidCount = invalidCount;
            this.duplicateCount = duplicateCount;
            this.collisionCount = collisionCount;
        }

        public boolean canApply() {
            return patternError == null
                    && readyCount > 0
                    && invalidCount == 0
                    && duplicateCount == 0
                    && collisionCount == 0;
        }
    }

    public static Plan preview(
            List<SourceItem> selectedItems,
            Set<String> allDirectoryNames,
            Options options) {
        if (selectedItems == null || selectedItems.isEmpty()) {
            return new Plan(Collections.emptyList(), null, 0, 0, 0, 0, 0);
        }
        Options opt = options == null ? new Options("", "", false, false, true, 1, 1) : options;

        Pattern compiled = null;
        if (!opt.findPattern.isEmpty()) {
            try {
                String expr = opt.useRegex ? opt.findPattern : Pattern.quote(opt.findPattern);
                int flags = opt.ignoreCase ? Pattern.CASE_INSENSITIVE : 0;
                compiled = Pattern.compile(expr, flags);
            } catch (PatternSyntaxException syntaxError) {
                return new Plan(
                        Collections.emptyList(),
                        "正则表达式无效：" + syntaxError.getDescription(),
                        0, 0, 0, 0, 0);
            }
        }

        Set<String> selectedLowerNames = new HashSet<>();
        for (SourceItem item : selectedItems) {
            selectedLowerNames.add(item.currentName.trim().toLowerCase(Locale.ROOT));
        }
        Set<String> unselectedExistingLower = new HashSet<>();
        if (allDirectoryNames != null) {
            for (String existing : allDirectoryNames) {
                if (existing != null) {
                    String lower = existing.trim().toLowerCase(Locale.ROOT);
                    if (!selectedLowerNames.contains(lower)) {
                        unselectedExistingLower.add(lower);
                    }
                }
            }
        }

        List<String> proposedTargets = new ArrayList<>(selectedItems.size());
        Map<String, Integer> targetCounts = new HashMap<>();
        for (int i = 0; i < selectedItems.size(); i++) {
            SourceItem item = selectedItems.get(i);
            int seq = opt.startIndex + i * opt.step;
            String target = computeTargetName(item, compiled, opt, seq);
            proposedTargets.add(target);
            if (StorageProvider.isValidFileName(target)) {
                String key = target.trim().toLowerCase(Locale.ROOT);
                targetCounts.put(key, targetCounts.getOrDefault(key, 0) + 1);
            }
        }

        List<RenameItem> result = new ArrayList<>(selectedItems.size());
        int ready = 0;
        int unchanged = 0;
        int invalid = 0;
        int duplicate = 0;
        int collision = 0;

        for (int i = 0; i < selectedItems.size(); i++) {
            SourceItem item = selectedItems.get(i);
            String target = proposedTargets.get(i);
            String trimmedTarget = target == null ? "" : target.trim();

            if (!StorageProvider.isValidFileName(trimmedTarget)) {
                invalid++;
                result.add(new RenameItem(item.id, item.currentName, trimmedTarget, Status.INVALID_NAME, "目标文件名非法"));
                continue;
            }

            String lowerTarget = trimmedTarget.toLowerCase(Locale.ROOT);
            if (targetCounts.getOrDefault(lowerTarget, 0) > 1) {
                duplicate++;
                result.add(new RenameItem(item.id, item.currentName, trimmedTarget, Status.DUPLICATE_TARGET, "批内目标重名"));
                continue;
            }

            if (trimmedTarget.equals(item.currentName)) {
                unchanged++;
                result.add(new RenameItem(item.id, item.currentName, trimmedTarget, Status.UNCHANGED, "无变化"));
                continue;
            }

            if (unselectedExistingLower.contains(lowerTarget)) {
                collision++;
                result.add(new RenameItem(item.id, item.currentName, trimmedTarget, Status.COLLIDES_EXISTING, "与目录已有文件重名"));
                continue;
            }

            ready++;
            result.add(new RenameItem(item.id, item.currentName, trimmedTarget, Status.READY, "可重命名"));
        }

        return new Plan(result, null, ready, unchanged, invalid, duplicate, collision);
    }

    private static String computeTargetName(
            SourceItem item,
            Pattern compiled,
            Options opt,
            int seq) {
        String current = item.currentName;
        int dot = (!item.directory && opt.preserveExtension)
                ? StorageProvider.splitExtensionIndex(current)
                : -1;
        String base = dot > 0 ? current.substring(0, dot) : current;
        String extWithDot = dot > 0 ? current.substring(dot) : "";
        String extWithoutDot = dot > 0 ? current.substring(dot + 1) : "";

        String expandedReplacement = expandTemplateTokens(opt.replacement, base, extWithoutDot, seq);

        String transformedBase;
        if (compiled == null) {
            transformedBase = opt.replacement.isEmpty() ? base : expandedReplacement;
        } else {
            Matcher matcher = compiled.matcher(base);
            if (opt.useRegex) {
                transformedBase = matcher.replaceAll(expandedReplacement);
            } else {
                transformedBase = matcher.replaceAll(Matcher.quoteReplacement(expandedReplacement));
            }
        }
        return transformedBase + extWithDot;
    }

    private static String expandTemplateTokens(String template, String base, String extWithoutDot, int seq) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        return template
                .replace("{name}", base)
                .replace("{ext}", extWithoutDot)
                .replace("{000n}", String.format(Locale.ROOT, "%04d", seq))
                .replace("{00n}", String.format(Locale.ROOT, "%03d", seq))
                .replace("{0n}", String.format(Locale.ROOT, "%02d", seq))
                .replace("{n}", Integer.toString(seq));
    }
}
