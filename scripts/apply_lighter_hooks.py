#!/usr/bin/env python3
"""
Applies Lighter 1.21.11 engine hooks (Patches 0001-0006) directly onto
Leaf's post-applyAllPatches Minecraft & API source trees.
"""
import os
import re
import sys
from pathlib import Path

ROOT = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("leaf-upstream")

def find_file(filename: str) -> Path:
    matches = list(ROOT.rglob(filename))
    # Prefer src/minecraft/java or src/main/java over build/work
    for m in matches:
        s = str(m)
        if "src/minecraft/java" in s or "src/main/java" in s:
            return m
    if matches:
        return matches[0]
    raise FileNotFoundError(f"Could not find {filename} under {ROOT}")

def patch_file(filename: str, marker: str, pattern: str, replacement: str, required: bool = False) -> bool:
    try:
        path = find_file(filename)
    except FileNotFoundError as e:
        print(f"[WARN] {e}")
        if required:
            sys.exit(1)
        return False

    text = path.read_text(encoding="utf-8")
    if marker in text:
        print(f"[SKIP] {filename}: already contains {marker}")
        return True

    new_text, count = re.subn(pattern, replacement, text, count=1, flags=re.MULTILINE | re.DOTALL)
    if count == 0:
        print(f"[WARN] {filename}: pattern not matched for {marker} (skipping)")
        return False

    path.write_text(new_text, encoding="utf-8")
    print(f"[OK]   {filename}: injected {marker}")
    return True

def main():
    print(f"Applying Lighter 0001-0006 source hooks under {ROOT}...")

    # --- PATCH 0001: Config, Off-Heap Palettes, Shared Packet Cache, CoW Player, Distance Governor ---
    patch_file(
        "DedicatedServer.java",
        "org.lighter.LighterConfig.init",
        r"((?:public|protected)\s+boolean\s+initServer\s*\([^)]*\)[^{]*\{)",
        r"\1\n        org.lighter.LighterConfig.init(new java.io.File(\".\")); // Lighter",
    )

    patch_file(
        "PalettedContainer.java",
        "lighter$releaseOffHeap",
        r"(public class PalettedContainer<T>.*?\{)",
        r"\1\n    public void lighter$releaseOffHeap() { if (this.data != null && this.data.storage() instanceof org.lighter.memory.OffHeapBitStorage oh) oh.close(); }",
    )
    patch_file(
        "PalettedContainer.java",
        "OffHeapBitStorage.createOrFallback(bits, this.size(), null)",
        r"new SimpleBitStorage\(bits,\s*this\.size\(\)\)",
        r"org.lighter.memory.OffHeapBitStorage.createOrFallback(bits, this.size(), null)",
    )
    patch_file(
        "PalettedContainer.java",
        "OffHeapBitStorage.createOrFallback(bits, this.size(), data)",
        r"new SimpleBitStorage\(bits,\s*this\.size\(\),\s*data\)",
        r"org.lighter.memory.OffHeapBitStorage.createOrFallback(bits, this.size(), data)",
    )

    patch_file(
        "LevelChunkSection.java",
        "lighter$releaseOffHeap",
        r"(public class LevelChunkSection\s*\{)",
        r"\1\n    public void lighter$releaseOffHeap() { this.states.lighter$releaseOffHeap(); if (this.biomes instanceof PalettedContainer<?> b) b.lighter$releaseOffHeap(); }",
    )

    patch_file(
        "LevelChunk.java",
        "lighter$packetCache",
        r"(public class LevelChunk\b.*?\{)",
        r"\1\n    private final org.lighter.network.SharedChunkPacketCache lighter$packetCache = new org.lighter.network.SharedChunkPacketCache();\n    public org.lighter.network.SharedChunkPacketCache lighter$getPacketCache() { return this.lighter$packetCache; }",
    )
    patch_file(
        "LevelChunk.java",
        "this.lighter$packetCache.markDirty()",
        r"(public BlockState setBlockState\(.*?\n\s*if \(blockState == state\) \{\s*return null;\s*\} else \{)",
        r"\1\n                this.lighter$packetCache.markDirty(); // Lighter",
    )
    patch_file(
        "LevelChunk.java",
        "this.lighter$packetCache.release()",
        r"(public void unloadCallback\(\)\s*\{)",
        r"\1\n        this.lighter$packetCache.release();\n        for (LevelChunkSection s : this.sections) { if (s != null) s.lighter$releaseOffHeap(); }",
    )

    patch_file(
        "ChunkMap.java",
        "DynamicDistanceGovernor.computeEffectiveViewDistance",
        r"(this\.poiManager\.tick\(hasTimeLeft\);)",
        r"\1\n        if ((this.level.getGameTime() & 31L) == 0L && org.lighter.LighterConfig.dynamicDistanceGovernor) {\n            int players = this.level.getServer().getPlayerCount();\n            int tv = org.lighter.chunk.DynamicDistanceGovernor.computeEffectiveViewDistance(this.serverViewDistance, players);\n            if (tv != this.serverViewDistance) this.setServerViewDistance(tv);\n        }",
    )

    # --- PATCH 0002: Linear Region Format & Async Virtual Thread Chunk I/O ---
    patch_file(
        "MinecraftServer.java",
        "AsyncChunkIOExecutor.shutdown()",
        r"(this\.saveAllChunks\(false,\s*true,\s*false\);)",
        r"\1\n        org.lighter.storage.AsyncChunkIOExecutor.shutdown(); // Lighter",
    )

    # --- PATCH 0003: Spatial Grid, Netty Coalescing, Event Short-Circuit ---
    patch_file(
        "Connection.java",
        "PacketCoalescingManager.shouldCoalesce",
        r"(private void sendPacket\(Packet<\?> packet,\s*@Nullable PacketSendListener sendListener,\s*boolean flush\)\s*\{)",
        r"\1\n        if (flush && org.lighter.network.PacketCoalescingManager.shouldCoalesce(this, packet)) { flush = false; org.lighter.network.PacketCoalescingManager.markDirty(this); }",
    )
    patch_file(
        "MinecraftServer.java",
        "PacketCoalescingManager.flushAll()",
        r"(this\.playerList\.tick\(\);)",
        r"\1\n        org.lighter.benchmark.LighterBotManager.tickBots();\n        org.lighter.network.PacketCoalescingManager.flushAll();",
    )

    # --- PATCH 0004: Hybrid Multi-Threading ---
    patch_file(
        "MinecraftServer.java",
        "LighterComputePool.shutdown()",
        r"(AsyncChunkIOExecutor\.shutdown\(\);[^\n]*)",
        r"\1\n        org.lighter.threading.LighterComputePool.shutdown(); // Lighter",
    )

    # --- PATCH 0006: /lighter command & bot cleanup ---
    patch_file(
        "Commands.java",
        "LighterCommand.register",
        r"(PublishCommand\.register\(this\.dispatcher\);\s*\})",
        r"\1\n        org.lighter.command.LighterCommand.register(this.dispatcher); // Lighter",
    )
    patch_file(
        "MinecraftServer.java",
        "LighterBotManager.clearBots",
        r"(this\.getConnection\(\)\.stop\(\);)",
        r"\1\n        org.lighter.benchmark.LighterBotManager.clearBots(this); // Lighter",
    )

    print("Lighter source hook injection complete.")

if __name__ == "__main__":
    main()
