package org.openleaf.reader.core;

/**
 * 文件名：TextCleaningPolicyTest.java
 * 所属模块：OpenLeaf core 回归测试
 * 文件职责：验证固定广告的整行删除、换行保留和正文乱码提示的非破坏性。
 */
public final class TextCleaningPolicyTest {
    private static int checks;

    public static void main(String[] args) {
        String source = "本书由【月漪】整理，声明\n"
                + "第1章 开始\n"
                + "【月漪免费外群1号】——123456\n"
                + "这是正文，提到月漪免费外群但不属于广告模板。\n"
                + "这是一段正常中文正文，没有任何修改。\r\n"
                + "【月漪中转群1号】——234567\r\n";
        TextCleaningPolicy.Result cleaned = TextCleaningPolicy.clean(source, true);
        check(cleaned.removedAdLines == 3, "only exact ad template lines removed");
        check(cleaned.text.equals("第1章 开始\n"
                + "这是正文，提到月漪免费外群但不属于广告模板。\n"
                + "这是一段正常中文正文，没有任何修改。\r\n"), "ordinary prose and remaining newline styles preserved");
        check(TextCleaningPolicy.clean(source, false).text.equals(source), "disabled ad rule preserves source");
        TextCleaningPolicy.Result invalid = TextCleaningPolicy.clean(
                "\ufeff甲\u0001乙\uFFFD\t丙\n", false, true);
        check(invalid.text.equals("甲乙\t丙\n") && invalid.removedInvalidCharacters == 3,
                "invalid markers removed while tabs and line breaks remain");
        check(TextCleaningPolicy.clean("\ufeff甲", false, false).text.equals("\ufeff甲"),
                "optional invalid marker rule can be disabled");

        String noisy = "这句正文混入陾;⒐崎镏韭印+san8遛以及一些异常码，请仔细检查。\n";
        TextCleaningPolicy.Result flagged = TextCleaningPolicy.clean(noisy, false);
        check(flagged.text.equals(noisy), "suspicious text is never auto-deleted");
        check(flagged.suspiciousLineCount == 1 && !flagged.suspiciousSamples.isEmpty(),
                "mixed-script body line is surfaced for review");

        check(TextCleaningPolicy.clean("", true).text.isEmpty(), "empty input remains empty");

        byte[] previewSnapshot = new byte[]{(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'A', '\r', '\n'};
        check(TextCleaningPolicy.sourceSnapshotMatches(previewSnapshot, previewSnapshot.clone()),
                "unchanged source bytes still match the preview snapshot");
        byte[] changedSameLength = previewSnapshot.clone();
        changedSameLength[3] = 'B';
        check(!TextCleaningPolicy.sourceSnapshotMatches(previewSnapshot, changedSameLength),
                "same-length external edit invalidates the preview snapshot");
        check(!TextCleaningPolicy.sourceSnapshotMatches(previewSnapshot,
                        new byte[]{(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'A', '\r'}),
                "truncated source invalidates the preview snapshot");
        check(!TextCleaningPolicy.sourceSnapshotMatches(previewSnapshot,
                        new byte[]{(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'A', '\r', '\n', 'C'}),
                "extended source invalidates the preview snapshot");
        check(!TextCleaningPolicy.sourceSnapshotMatches(null, previewSnapshot)
                        && !TextCleaningPolicy.sourceSnapshotMatches(previewSnapshot, null),
                "missing source snapshot never authorizes an overwrite");

        TextCleaningPolicy.Result repaired = TextCleaningPolicy.clean(
                "肯恩转过头去，戴着黑框眼镜的少女不知起栮鏾〗铃(罒诌〒（七）伞逝玥——「衣〜何时已经出现在了自己身后。\n",
                false, true, java.util.Collections.singletonList(
                        new TextCleaningPolicy.RegexRule("不知[^何时]{2,}何时已经", "不知何时已经")));
        check(repaired.text.equals("肯恩转过头去，戴着黑框眼镜的少女不知何时已经出现在了自己身后。\n"),
                "custom regex repairs a bounded corrupted fragment");
        check(repaired.regexReplacements == 1, "custom regex replacement count");

        boolean badRegex = false;
        try {
            new TextCleaningPolicy.RegexRule("(", "");
        } catch (IllegalArgumentException expected) {
            badRegex = true;
        }
        check(badRegex, "invalid custom regex is rejected");
        System.out.println("PASS: " + checks + " text cleaning policy checks");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
}
