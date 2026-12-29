#!/usr/bin/env bash
# Independent JVM regression lane; never invokes Gradle/adb or deletes shared output.
set -u -o pipefail
cd "$(dirname "$0")/.." || exit 2
out=build/import-compat-tests
logs=build/import-compat-tests/logs
mkdir -p "$out" "$logs"
tests=(BookParserTest BookParserEncodingTest ImportValidationTest TextChapterIndexerTest TextChapterIndexerBoundsTest TextChapterIndexerRuleTest TextChapterHeadingsTest EpubCompatibilityTest EpubChapterIndexerTest EpubIllustratedTest EpubTocTest ImportCompatibilityRegressionTest EpubOrphanEncryptionTest EpubStylesTest EpubCfiRenderTest ExternalCssTest EpubOriginalStyleTest EpubResourceCacheTest EpubReadingOpenTest PunctuationCompactorTest ParagraphReflowTest SourceOffsetTest BookSearchSourceOffsetTest EpubCfiTest ComicFlowTest ComicArchiveCoverTest ComicInfoTest ComicCacheFilesTest)
# 与全量 runner 使用同一组本地依赖；Windows JDK 路径分隔符与 Unix 不同。
sep=:
case "$OSTYPE" in msys*|cygwin*) sep=';' ;; esac
libs="app/libs/re2j-1.8.jar${sep}app/libs/jsoup-1.24.1.jar"
tests+=(VeneraComicsFormatTest ComicFolderGroupingTest EpubComicTest PdfComicTest)
sources=()
for test in "${tests[@]}"; do sources+=("core-tests/$test.java"); done
javac -J-Duser.language=en -J-Duser.country=US -J-Dfile.encoding=UTF-8 -encoding UTF-8 --release 17 -cp "$libs" -d "$out" app/src/main/java/org/openleaf/reader/core/*.java core-tests/EpubStreamingOomProbe.java "${sources[@]}" > "$logs/compile.log" 2>&1 || exit 2
passed=0
failed=0
for test in "${tests[@]}"; do
  heap=768m
  if [[ "$test" == TextChapterIndexerBoundsTest ]]; then heap=32m; fi
  if java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Xmx"$heap" -Djdk.xml.maxElementDepth=512 -Djdk.xml.maxGeneralEntitySizeLimit=0 -cp "$out$sep$libs" "$test" > "$logs/$test.log" 2>&1; then
    printf 'PASS %s\n' "$test"
    passed=$((passed + 1))
  else
    printf 'FAIL %s (see %s/%s.log)\n' "$test" "$logs" "$test"
    failed=$((failed + 1))
  fi
done
printf 'RESULT PASS=%s FAIL=%s TOTAL=%s\n' "$passed" "$failed" "${#tests[@]}"
(( failed == 0 ))
