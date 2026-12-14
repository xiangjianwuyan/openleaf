# OpenLeaf Venera JavaScript isolate

This library embeds the QuickJS core only. No `quickjs-libc.c`, filesystem bindings, std/os, Android objects or module loader are linked. A fresh runtime is created per operation, with a 48 MiB QuickJS heap limit, a 512 KiB stack bound, an 18-second monotonic interpreter deadline, cancellation polling, and host-call and promise-job budgets. The interpreter cannot interrupt Java code while a trusted host callback is executing; the HTTP layer must enforce its own cancellation and I/O deadlines. This is in-process isolation, not a separate OS security boundary.

The vendored core is from `https://bellard.org/quickjs/quickjs-2025-09-13-2.tar.xz`, SHA-256 `996c6b5018fc955ad4d06426d0e9cb713685a00c825aa5c0418bd53f7df8b0b4`. It carries the upstream [MIT license](quickjs/LICENSE). The Venera compatibility layer is an OpenLeaf implementation of the source API; external scripts are not bundled here.

## Rebuilding

Run from the project root with Python 3 and a complete Android NDK 27.0.12077973:

```text
python app/src/main/cpp/venera/build-prebuilt.py <ndk-directory>
```

This produces `prebuilt/<abi>/libopenleafvenera.so` for all four ABIs using API 26 and 16 KiB ELF load alignment. The APK consumes these prebuilts. Windows builds use a temporary ASCII drive alias if the NDK path contains non-ASCII characters. Android.mk documents the independent ndk-build target. The build does not access the network or download SDK components.

## Scope and smoke test

Supported operation outputs are `describe`, `search`, `detail`, `pages`, `imageConfig` and `thumbnailConfig`. `@whole` denotes a work without explicit chapters and is converted to a null chapter ID when invoking a source. Source-side image response, pixel modification and load-failure callbacks are unsupported and reported explicitly. Host operations outside the allowlist fail. HTML selectors are restricted to a non-regex subset. The local test source [SandboxSmoke.java](SandboxSmoke.java) is not packaged in the app; compile it with the production `VeneraSandbox.java` and Android/jsoup classpath, dex those classes and jsoup, then run with the matching library under Android `app_process`. It requires no network or installed app and tests deadlines, cancellation, capability denial, ABI/JNI, and operation results using a deterministic injected host.
