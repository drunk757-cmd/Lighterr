# Lighter Server Engine (Leaf 1.21.11 Fork)

High-throughput Minecraft 1.21.11 server engine engineered for **300+ concurrent players inside a strict 4GB total RAM budget** (`-Xmx3100M` heap + ~512MB off-heap + JVM/Netty overhead) while preserving 100% Bukkit/Spigot/Paper plugin API compatibility.

## Directory Layout (Paperweight / Leaf Fork)

```text
Lighter/
├── build.gradle.kts
├── gradle.properties
├── lighter-api/                          # Paper/Leaf API + LighterConfig API surface (if exposed)
├── lighter-server/
│   ├── build.gradle.kts                  # Dependencies: zstd-jni, fastutil, --enable-preview
│   ├── minecraft-patches/
│   │   └── features/
│   │       ├── 0001-Off-heap-chunk-palettes-shared-packet-cache-and-CoW-.patch
│   │       ├── 0002-Linear-region-format-and-async-chunk-IO.patch
│   │       ├── 0003-Zero-allocation-Netty-and-O1-spatial-entity-tracking.patch
│   │       ├── 0004-Bukkit-safe-hybrid-multi-threading.patch
│   │       ├── 0005-Engine-physics-tick-loop-and-light-optimizations.patch
│   │       └── 0006-Built-in-headless-and-full-stack-bot-benchmark.patch
│   └── src/
│       └── main/
│           └── java/
│               └── org/
│                   └── lighter/
│                       ├── LighterConfig.java
│                       └── memory/
│                           ├── OffHeapArenaManager.java
│                           ├── OffHeapBitStorage.java
│                           └── OffHeapDataLayer.java
```

## `lighter-server/build.gradle.kts` Additions

Add the following dependencies and Java 21 Foreign Function & Memory (`--enable-preview`) compiler/runtime flags:

```kotlin
dependencies {
    // Native Zstandard compression for shared chunk packet cache & .linear v2 regions
    implementation("com.github.luben:zstd-jni:1.5.6-6")

    // FastUtil primitive collections (already bundled in Paper/Leaf, pinned explicitly)
    implementation("it.unimi.dsi:fastutil:8.5.15")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.compilerArgs.addAll(listOf(
        "--enable-preview"
    ))
}

tasks.withType<Test>().configureEach {
    jvmArgs(
        "--enable-preview",
        "--enable-native-access=ALL-UNNAMED"
    )
}
```

## Recommended 4GB RAM JVM Startup Flags

### Option A: Generational ZGC (Recommended for 300+ Players / Sub-Millisecond Pauses)
```bash
java -Xms3100M -Xmx3100M \
  --enable-preview \
  --enable-native-access=ALL-UNNAMED \
  -XX:+UseZGC -XX:+ZGenerational \
  -XX:SoftMaxHeapSize=2800M \
  -XX:ConcGCThreads=2 -XX:ParallelGCThreads=4 \
  -XX:MaxDirectMemorySize=512M \
  -XX:+AlwaysPreTouch \
  -XX:+PerfDisableSharedMem \
  -Dusing.aikars.flags=https://mcflags.emc.gs \
  -jar lighter-1.21.11.jar --nogui
```

### Option B: Tuned G1GC (Aikar-Derived, Strict 4GB Cap)
```bash
java -Xms3100M -Xmx3100M \
  --enable-preview \
  --enable-native-access=ALL-UNNAMED \
  -XX:+UseG1GC \
  -XX:+ParallelRefProcEnabled \
  -XX:MaxGCPauseMillis=50 \
  -XX:+UnlockExperimentalVMOptions \
  -XX:+DisableExplicitGC \
  -XX:+AlwaysPreTouch \
  -XX:G1NewSizePercent=30 \
  -XX:G1MaxNewSizePercent=40 \
  -XX:G1HeapRegionSize=8M \
  -XX:G1ReservePercent=15 \
  -XX:G1HeapWastePercent=5 \
  -XX:G1MixedGCCountTarget=4 \
  -XX:InitiatingHeapOccupancyPercent=20 \
  -XX:MaxDirectMemorySize=512M \
  -jar lighter-1.21.11.jar --nogui
```
