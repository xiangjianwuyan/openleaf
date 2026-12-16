# OpenLeaf 0.70.0 vc82: illustrated EPUB resource cache

Implemented scope: `IllustratedBook.image`, `IllustratedBook.font`, a private shared payload cache, and `IllustratedBook.close` in `BookParser.java`. No styles, DRM, import, parser, manifest, Gradle, or device changes.

## Hypothesis and design

Repeated browser requests for the same validated image/font currently repeat `Archive.readDisplay`, ZIP inflation, and grow/copy byte buffers. Retaining a small working set per open `IllustratedBook` should remove those repeated inflations. The archive constructor's complete ZIP validation and chapter/CSS reads remain unchanged; this targets resource transport during repeated viewing only.

The implementation uses one access-order `LinkedHashMap<String, byte[]>`, keyed by canonical archive path, shared by images and fonts. The payload budget is 4 MiB (4,194,304 bytes), with a 1 MiB (1,048,576 bytes) inclusive admission cutoff. Larger resources use the existing read path and do not evict useful cached entries. Admissions evict the least recently accessed entries until the new payload fits. The cache and byte accounting belong to one book and are cleared before archive close, including if close subsequently throws. Existing synchronized public methods serialize all cache access.

`requireOpen()` remains first. Unknown tokens still return null while open. Image declaration/signature matching, font signature/table bounds, existing 8 MiB font limit, and resource read exceptions retain their existing paths. Admission occurs only after successful validation. Null/invalid/failed results are never cached. MIME/signature validation also remains on cache hits.

Public `EpubImage.bytes` and `EpubFont.bytes` remain mutable caller-owned arrays. A cold successful read stores a clone privately and returns the original array; each hit returns a fresh clone. A caller cannot poison later results by modifying either its cold or warm result. No cached array escapes.

## Executed validation

JDK: workspace `.tools/jdk/jdk-17.0.21.1+2`, `javac --release 17 -encoding UTF-8`, dependency `app/libs/re2j-1.8.jar`. `TEMP`, `TMP`, and `-Djava.io.tmpdir` resolve to the absolute workspace `.tools/tmp-build`. Class output and helper evidence are confined to workspace `.tools/resource-cache-070`.

Replay from the workspace root:

```text
python .tools/resource-cache-070/run.py contracts
python .tools/resource-cache-070/run.py baseline
python .tools/resource-cache-070/run.py benchmark
```

The helper captured the exact current pre-cache parser (SHA-256 `350553effe9dd2f5891c543cb70ccf3a6c2704e7292b16e1fd364fc7eaba9033`) before mutation, rather than using the older pre-style backup. It compiles baseline and patched parser into separate class directories. The pre-change test failed as intended: `one real ZIP inflation per image/font: 8` versus the expected 2. The patched cache test passes 41 assertions.

Coverage includes repeated image and font requests, mutation of both cold and warm arrays, mixed image/font byte accounting, exact 4 MiB cap, exact/just-below 1 MiB admission boundary, image/font over-cutoff bypass, access-order eviction after a hit, reinsert after eviction, independent book lifetime, clearing and idempotent close, warm/unknown resource and HTML access after close, image signature rejection, image MIME mismatch, font table bounds, existing oversized-font exclusion, and recoverable image/font ZIP I/O failures.

Related suites: original style 180/180 assertions (7 groups, 0 errors), illustrated EPUB 14/14 checks, orphan encryption 43/43 checks. The root integrator owns the full core suite and Android/package validation; no Gradle or adb was run for this task.

The new test observes actual `ZipFile.getInputStream` calls and decompressed bytes through a counting `ZipFile` subclass installed by reflection after book construction/HTML token generation. Resources are requested through public `html`, `image`, and `font` APIs. No production counter, fake archive reader, or result substitution is used. Constructor preflight and HTML/CSS streams are intentionally excluded from the resource count. Failure injection is confined to that test wrapper. Minimal SFNT and signature-only padded image boundary fixtures test transport/validation contracts, not rendering. The timing fixture instead uses a real Java ImageIO PNG and the installed Windows Lucida Console TTF.

## Real ZIP benchmark

Each process creates a fresh DEFLATED EPUB ZIP (264,767 bytes). Its resources are a seeded 256 x 256 RGB PNG encoded with ImageIO (197,064 bytes) and `C:/Windows/Fonts/lucon.ttf` (111,108 bytes). Five trials each open a fresh book/cache, time one cold image+font pair, then time 300 repeated pairs. ZIP/HTML opening is outside the timed resource block. Every call checks exact bytes and MIME against the independent fixture inputs; checksums match on original and patched builds. Both builds run the same test class/workload.

| Trial | Original cold pair ms | Cached cold pair ms | Original 300 repeated pairs ms | Cached 300 repeated pairs ms |
| --- | ---: | ---: | ---: | ---: |
| 0 | 4.958 | 4.318 | 545.455 | 35.206 |
| 1 | 1.376 | 1.388 | 345.768 | 22.372 |
| 2 | 1.277 | 1.252 | 642.214 | 18.952 |
| 3 | 0.997 | 0.987 | 323.089 | 19.389 |
| 4 | 1.129 | 0.858 | 573.438 | 11.311 |
| Median | 1.277 | 1.252 | 545.455 | 19.389 |

Observed median repeated-block speedup: 28.13x in this desktop JVM workload. Cold pair medians are similar; a cache miss adds a retained defensive copy rather than avoiding the initial inflation. These wall-clock measurements are descriptive, not a timing test threshold.

| Deterministic observation, each trial | Original | Cached |
| --- | ---: | ---: |
| Cold pair ZIP inflations | 2 | 2 |
| Additional inflations for 300 repeated pairs | 600 | 0 |
| Total inflated resource bytes (cold + repeated) | 92,759,772 | 308,172 |
| Repeated-block checksum | 92,483,700 | 92,483,700 |
| Retained resource payload after cold pair | 0 | 308,172 bytes |

## Allocation tradeoffs and limitations

The 4 MiB limit bounds retained byte-array payload, not map/string/array headers or the caller's live arrays. Map metadata is additionally constrained by the existing archive entry limit; no precise total-heap claim is made. A cold admitted resource adds a same-size retained clone. Every hit still allocates/copies the caller's byte array, so the repeated block returns 92,451,600 bytes of payload copies in either API contract. The cache removes ZIP inflation and `readLimited` buffer growth/copy work on hits; allocation counts, GC pauses and Android heap were not profiled. Temporary cold-read buffers and caller-owned arrays are outside the retained cache budget.

A sequential workload larger than the cap, unique requests, or resources over 1 MiB may gain nothing and can pay admission/copy overhead. A scan can evict a previously useful item. Each simultaneous open book can retain its own 4 MiB. Existing archive preflight still inflates every entry on open, so the resource benchmark does not establish faster initial book opening. Cache hits assume the book archive remains stable during its open lifetime, as required for coherent viewing.

Five trials share one desktop JVM per build, with JIT/GC progression, an OS file cache that may already be warm, and other work on the host. Trial 0 includes more class/JIT startup. This is not a device frame-time, font rendering, page layout, cold-storage, battery, or whole-book benchmark. No absolute Android speedup is claimed. The robust result is equivalent public bytes/MIME with 600 repeated ZIP inflations removed in every trial, plus independently exercised cap/lifetime/mutation behavior.
