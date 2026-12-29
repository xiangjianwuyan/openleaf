import io
p = r"C:\Users\欧阳\Documents\deepseek-harness\default-workspace\openleaf-readest-20261210\app\src\main\java\org\openleaf\reader\EpubActivity.java"
lines = io.open(p, encoding="utf-8").read().split("\n")
for i, line in enumerate(lines):
    if "value.matches" in line and "openPreview" in lines[i + 1]:
        print("PATCHING line", i + 1)
        indent = line[:len(line) - len(line.lstrip())]
        lines[i:i + 3] = [
            indent + 'if (value != null && value.length() >= 2 && value.charAt(0) == \'"\' && value.charAt(value.length() - 1) == \'"\') {',
            indent + '    String action = value.substring(1, value.length() - 1);',
            indent + '    if (action.startsWith("video:")) {',
            indent + '        openVideo(org.openleaf.reader.core.EpubVideoLayout.videoTokenFromDataAttr(action.substring(6)));',
            indent + '    } else if (action.startsWith("image:")) {',
            indent + '        openPreview(action.substring(6));',
            indent + '    } else if (action.matches("[0-9]{1,8}")) {',
            indent + '        openPreview(action); // Older scripts return a bare numeric token.',
            indent + '    } else dispatchReaderTap(paged ? x : y);',
            indent + '} else dispatchReaderTap(paged ? x : y);',
        ]
        break
else:
    raise SystemExit("pattern not found")
io.open(p, "w", encoding="utf-8", newline="\n").write("\n".join(lines))
