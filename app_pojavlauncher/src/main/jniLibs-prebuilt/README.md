# Evara prebuilt JNI libraries

These arm64-v8a libraries are compiled directly from `src/main/jni` because the
Android NDK's x86-64 host tools cannot run inside Termux on an arm64 device.

Build them with `-Pevara.prebuiltNative`; Gradle then skips `ndkBuild`/prefab
and packages this directory instead. The libraries match the Java native
signatures in this source tree, including the custom CS input hooks.

| Library | Purpose |
| --- | --- |
| `libpojavexec.so` | JVM launch, GL bridge, input bridge, linker hooks |
| `libexithook.so` | Clean game-process exit, `chmod`, SDL hooks |
| `liblinkerhook.so` | Namespace/linker bypass for game libraries |
| `libpojavexec_awt.so` | AWT/Caciocavallo bridge |
| `libawt_headless.so` | Empty AWT linker stub |
| `libawt_xawt.so` | X11-free AWT implementation |

`libbytehook.so` is supplied by the `com.bytedance:bytehook` dependency and is
packaged separately by Gradle.
