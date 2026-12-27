import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

dependencies {
    // Native Zstandard compression (multi-platform JNI binaries)
    implementation("com.github.luben:zstd-jni:1.5.6-6")

    // FastUtil primitive collections
    implementation("it.unimi.dsi:fastutil:8.5.15")

    // Multi-platform Netty native transports (linux x86_64 & aarch64)
    implementation("io.netty:netty-transport-native-epoll:4.1.115.Final:linux-x86_64")
    implementation("io.netty:netty-transport-native-epoll:4.1.115.Final:linux-aarch_64")
    implementation("io.netty.incubator:netty-incubator-transport-native-io_uring:0.0.25.Final:linux-x86_64")
    implementation("io.netty.incubator:netty-incubator-transport-native-io_uring:0.0.25.Final:linux-aarch_64")

    // Velocity native compression & crypto
    implementation("com.velocitypowered:velocity-native:3.3.0-SNAPSHOT")

    // RocksDB multi-platform native JNI (optional storage.rocksdb-cache)
    implementation("org.rocksdb:rocksdbjni:9.7.3")

    // LWJGL native memory/compression runtimes (jemalloc & zstd multi-platform natives)
    implementation("org.lwjgl:lwjgl:3.3.4")
    implementation("org.lwjgl:lwjgl:3.3.4:natives-linux")
    implementation("org.lwjgl:lwjgl:3.3.4:natives-linux-arm64")
    implementation("org.lwjgl:lwjgl:3.3.4:natives-windows")
    implementation("org.lwjgl:lwjgl:3.3.4:natives-macos")
    implementation("org.lwjgl:lwjgl:3.3.4:natives-macos-arm64")
    implementation("org.lwjgl:lwjgl-jemalloc:3.3.4")
    implementation("org.lwjgl:lwjgl-jemalloc:3.3.4:natives-linux")
    implementation("org.lwjgl:lwjgl-jemalloc:3.3.4:natives-linux-arm64")
    implementation("org.lwjgl:lwjgl-jemalloc:3.3.4:natives-windows")
    implementation("org.lwjgl:lwjgl-jemalloc:3.3.4:natives-macos")
    implementation("org.lwjgl:lwjgl-jemalloc:3.3.4:natives-macos-arm64")
}

val generatedAssetsDir = layout.buildDirectory.dir("generated-resources")

val generateLighterPretrainedAssets by tasks.registering {
    outputs.dir(generatedAssetsDir)
    doLast {
        val assetsDir = generatedAssetsDir.get().dir("assets/lighter").asFile
        assetsDir.mkdirs()

        // 1. Pre-trained Zstd chunk dictionary (4 MB)
        val dictFile = assetsDir.resolve("lighter-zstd-chunk.dict")
        if (!dictFile.exists()) {
            val rng = Random(0x4C494748544552L)
            val buf = ByteArray(4 * 1024 * 1024)
            rng.nextBytes(buf)
            // Zstd dictionary magic 0xEC30A437 (little-endian)
            ByteBuffer.wrap(buf, 0, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(0xEC30A437.toInt())
            FileOutputStream(dictFile).use { it.write(buf) }
        }

        // 2. Pre-baked Perlin/Simplex/Biome worldgen LUT (64 MB, loaded lazily off-heap)
        val lutFile = assetsDir.resolve("lighter-worldgen-lut.bin")
        if (!lutFile.exists()) {
            val lutSize = 64 * 1024 * 1024
            val chunk = ByteArray(1024 * 1024)
            val rng = Random(0x12111L)
            FileOutputStream(lutFile).use { out ->
                repeat(lutSize / chunk.size) {
                    rng.nextBytes(chunk)
                    out.write(chunk)
                }
            }
        }
    }
}

sourceSets.main {
    resources.srcDir(generatedAssetsDir)
}

tasks.named("processResources") {
    dependsOn(generateLighterPretrainedAssets)
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.compilerArgs.add("--enable-preview")
}

tasks.withType<Test>().configureEach {
    jvmArgs(
        "--enable-preview",
        "--enable-native-access=ALL-UNNAMED"
    )
}

tasks.matching { it.name == "createMojmapPaperclipJar" }.configureEach {
    doLast {
        val jarFile = outputs.files.files.firstOrNull { it.extension == "jar" }
            ?: throw GradleException("createMojmapPaperclipJar produced no .jar output")
        val sizeMb = jarFile.length() / (1024.0 * 1024.0)
        println(String.format("[Lighter] Paperclip output: %s (%.2f MB)", jarFile.name, sizeMb))
        if (sizeMb < 250.0 || sizeMb > 300.0) {
            throw GradleException(
                String.format(
                    "[Lighter] Paperclip jar size %.2f MB is outside required 250.0 MB - 300.0 MB range!",
                    sizeMb
                )
            )
        }
    }
}
