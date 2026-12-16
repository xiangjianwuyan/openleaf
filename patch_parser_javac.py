import io
p = r"C:\Users\欧阳\Documents\deepseek-harness\default-workspace\openleaf-readest-20261210\app\src\main\java\org\openleaf\reader\core\BookParser.java"
s = io.open(p, encoding="utf-8").read()
old = "        public synchronized String videoPath(String token) {\n            requireOpen();"
new = "        public synchronized String videoPath(String token) {\n            if (closed) return null;"
print("FOUND", s.count(old))
s = s.replace(old, new)
io.open(p, "w", encoding="utf-8", newline="\n").write(s)
