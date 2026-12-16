import io
p = r"C:\Users\欧阳\Documents\deepseek-harness\default-workspace\openleaf-readest-20261210\app\src\main\java\org\openleaf\reader\EpubActivity.java"
s = io.open(p, encoding="utf-8").read()
old = '''                        String action = value.substring(1, value.length() - 1);
                        if (action.startsWith("video:")) {
                            openVideo(org.openleaf.reader.core.EpubVideoLayout.videoTokenFromDataAttr(action.substring(6)));
                        } else if (action.startsWith("image:")) {
                            openPreview(action.substring(6));
                        } else if (action.matches("[0-9]{1,8}")) {
                            openPreview(action); // Older scripts return a bare numeric token.
                        } else dispatchReaderTap(paged ? x : y);'''
new = '''                        String hit = value.substring(1, value.length() - 1);
                        if (hit.startsWith("video:")) {
                            openVideo(org.openleaf.reader.core.EpubVideoLayout.videoTokenFromDataAttr(hit.substring(6)));
                        } else if (hit.startsWith("image:")) {
                            openPreview(hit.substring(6));
                        } else if (hit.matches("[0-9]{1,8}")) {
                            openPreview(hit); // Older scripts return a bare numeric token.
                        } else dispatchReaderTap(paged ? x : y);'''
print("FOUND", s.count(old))
io.open(p, "w", encoding="utf-8", newline="\n").write(s.replace(old, new))
