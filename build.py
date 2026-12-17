#!/usr/bin/env python3
"""Build a universal Forge mod with pinned upstream jars. No Gradle cache or game installation."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
from io import BytesIO
import lzma
import zlib
import subprocess
import tempfile
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parent
CACHE, BUILD = ROOT / ".cache", Path(os.environ.get("PACKETPRESS_BUILD_DIR", ROOT / "build")).resolve()
DEPS = {
    "forge": ("https://maven.minecraftforge.net/net/minecraftforge/forge/1.7.10-10.13.4.1614-1.7.10/"
              "forge-1.7.10-10.13.4.1614-1.7.10-universal.jar",
              "00d1ca02192c7efb87da95552ebf247021f1e1d642f86d0a03076314def11529"),
    "netty": ("https://libraries.minecraft.net/io/netty/netty-all/4.0.10.Final/netty-all-4.0.10.Final.jar",
              "96eaa32232b5a5b0f9afc121a0e1b2416e3dca50657b31e5431c0a04ae650552"),
    "guava": ("https://libraries.minecraft.net/com/google/guava/guava/17.0/guava-17.0.jar",
              "8c36a80ea613d0b6b8040a17cf837c5bbe3677bc1b06a058a6c174fdb787ebbc"),
    "server": ("https://launcher.mojang.com/v1/objects/952438ac4e01b4d115c5fc38f891710c4941df29/server.jar",
               "c70870f00c4024d829e154f7e5f4e885b02dd87991726a3308d81f513972f3fc"),
    "zstd": ("https://repo.maven.apache.org/maven2/com/github/luben/zstd-jni/1.5.7-6/zstd-jni-1.5.7-6.jar",
             "8d6feb1da335f3ab13c584c613e23c7b3c61b392e37956872057baf8f0ca1d6f"),
}


CLIENT = ("https://launcher.mojang.com/v1/objects/e80d9b3bf5085002218d4be59e668bac718abbc6/client.jar",
          "a4fc2284657544e0f4bcc964f927c2fda3e3a205178ed1d5d58883aaf9780cce")
FORGE_TEST = {
    "wrapper": ("net/minecraft/launchwrapper/1.12/launchwrapper-1.12.jar",
                "57f402b626d16cc2705bf2a37add7adbb074f0ca3b3102fa6e23aa303dae682f"),
    "asm": ("org/ow2/asm/asm-all/5.0.3/asm-all-5.0.3.jar",
            "09d44e6adddaab9fd89ea3164c439f71c755769fa8d3a940352ab3d2003b98ff"),
    "opts": ("net/sf/jopt-simple/jopt-simple/4.5/jopt-simple-4.5.jar",
             "64335a48be6b142a7d0c13ec5c82a707857aa58c0234e6eda3eaca0e96eea51b"),
    "lang": ("org/apache/commons/commons-lang3/3.3.2/commons-lang3-3.3.2.jar",
             "6b81d10754dadf184d386011486e6509c2cc0c3d33565ced4fb4402b9413d47d")
}


def digest(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def dependency(name, offline):
    url, expected = DEPS[name]
    jar = CACHE / (name + ".jar")
    if not jar.exists():
        if offline:
            raise SystemExit("Missing cached " + name + ".jar. Retry without --offline.")
        print("Downloading", name, flush=True)
        request = urllib.request.Request(url, headers={"User-Agent": "PacketPress-build/0.1 (+https://github.com/Leafyezi233/mc-packetpress)"})
        with urllib.request.urlopen(request, timeout=90) as conn:
            data = conn.read(12 * 1024 * 1024)
        if hashlib.sha256(data).hexdigest() != expected:
            raise SystemExit("Unexpected download for " + name + "; refusing to run.")
        jar.write_bytes(data)
    if digest(jar) != expected:
        raise SystemExit("SHA-256 mismatch: " + str(jar))
    return jar


def run(*args):
    subprocess.run([str(a) for a in args], check=True, cwd=BUILD)


def java_tools():
    compiler = [shutil.which("javac")] if shutil.which("javac") else [
        "java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]
    version = subprocess.check_output(compiler + ["-version"], stderr=subprocess.STDOUT).decode()
    java8 = os.environ.get("JAVA8_HOME")
    runtime = "java"
    if "javac 1.8." in version:
        options = ["-source", "8", "-target", "8"]
    elif java8:
        # Allows a modular compiler without ct.sym, using an external JRE 8.
        home = Path(java8).resolve()
        rt = home / "lib/rt.jar"
        if not rt.exists():
            rt = home / "jre/lib/rt.jar"
        if not rt.exists():
            raise SystemExit("Expected a JDK or JRE 8 under JAVA8_HOME")
        runtime = home / ("bin/java.exe" if os.name == "nt" else "bin/java")
        options = ["-source", "8", "-target", "8", "-bootclasspath", os.pathsep.join(map(str, [rt, rt.with_name("jce.jar")]))]
    else:
        options = ["--release", "8"]
    return compiler + options + ["-encoding", "UTF-8", "-proc:none", "-Xlint:-options"], runtime


def compile_sources(compiler, source, classes, classpath):
    classes.mkdir()
    sources = sorted((ROOT / "src" / source / "java").rglob("*.java"))
    run(*compiler, "-cp", os.pathsep.join(map(str, classpath)), "-d", classes, *sources)


def assemble(classes, zstd, jar):
    with zipfile.ZipFile(jar, "w") as output:
        def add(path, data):
            if path.endswith(".class") and int.from_bytes(data[6:8], "big") > 52:
                raise SystemExit("Not a Java 8 class: " + path)
            info = zipfile.ZipInfo(path, (2020, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            output.writestr(info, data)

        add("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\r\nFMLCorePlugin: io.github.leafyezi233.packetpress.lan.LanLoading\r\nFMLCorePluginContainsFMLMod: true\r\n\r\n")
        for root in [classes, ROOT / "src/main/resources"]:
            for file in sorted(root.rglob("*")):
                if file.is_file():
                    add(file.relative_to(root).as_posix(), file.read_bytes())
        # No relocation: JNI has fixed binary names. Omit Java 9 module metadata
        # (unsupported by legacy FML's ASM scanner) and upstream manifest.
        with zipfile.ZipFile(zstd) as native:
            for path in sorted(native.namelist()):
                if path.endswith("/") or path.startswith("META-INF/") or path == "module-info.class":
                    continue
                add(path, native.read(path))


def forge_manager(stage, jars, java):
    """Use Forge's official NetworkManager patch locally. No game classes enter the output jar."""
    with zipfile.ZipFile(jars["forge"]) as forge, zipfile.ZipFile(jars["server"]) as server:
        pack = stage / "patches.pack"
        pack.write_bytes(lzma.decompress(forge.read("binpatches.pack.lzma")))
        original = server.read("ej.class")
    tool = "unpack200.exe" if os.name == "nt" else "unpack200"
    unpack = java.with_name(tool) if isinstance(java, Path) else tool
    if not shutil.which(str(unpack)):
        raise SystemExit("--forge-check requires Java 8 unpack200. Set JAVA8_HOME or use JDK 8.")
    run(unpack, pack, stage / "patches.jar")
    with zipfile.ZipFile(stage / "patches.jar") as patches:
        patch = BytesIO(patches.read("binpatch/server/net.minecraft.network.NetworkManager.binpatch"))

    def number(count):
        return int.from_bytes(patch.read(count), "big")

    names = [patch.read(number(2)) for _ in range(3)]
    if names[1] != b"ej" or number(1) != 1 or number(4) != zlib.adler32(original):
        raise SystemExit("Forge NetworkManager patch did not match the server jar")
    delta = patch.read(number(4))
    (stage / "original.bin").write_bytes(original)
    (stage / "delta.bin").write_bytes(delta)
    run(java, "-cp", jars["forge"], "cpw.mods.fml.repackage.com.nothome.delta.GDiffPatcher",
        stage / "original.bin", stage / "delta.bin", stage / "ej.class")
    if not (stage / "ej.class").is_file():
        raise SystemExit("Missing patched NetworkManager")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--offline", action="store_true", help="require a populated .cache")
    parser.add_argument("--bench", action="store_true", help="time a synthetic packet corpus")
    parser.add_argument("--forge-check", action="store_true",
                        help="use Forge-patched NetworkManager (requires Java 8 unpack200)")
    args = parser.parse_args()
    CACHE.mkdir(exist_ok=True)
    BUILD.mkdir(exist_ok=True)
    compiler, java = java_tools()
    jars = {key: dependency(key, args.offline) for key in DEPS}
    for key in ("wrapper", "asm"):
        DEPS[key] = ("https://libraries.minecraft.net/" + FORGE_TEST[key][0], FORGE_TEST[key][1])
        jars[key] = dependency(key, args.offline)
    version = json.loads((ROOT / "src/main/resources/mcmod.info").read_text(encoding="utf8"))[0]["version"]
    target = BUILD / ("packetpress-1.7.10-" + version + ".jar")
    with tempfile.TemporaryDirectory(prefix="check-", dir=BUILD) as stage:
        stage = Path(stage)
        main_classes, test_classes, candidate = stage / "main", stage / "test", stage / target.name
        compile_sources(compiler, "main", main_classes, jars.values())
        assemble(main_classes, jars["zstd"], candidate)
        # Run against the assembled artifact, without a separate zstd-jni on the classpath.
        cp = [candidate] + [v for k, v in jars.items() if k != "zstd"]
        if args.forge_check:
            for key, (path, sha) in FORGE_TEST.items():
                DEPS[key] = ("https://libraries.minecraft.net/" + path, sha)
                cp.append(dependency(key, args.offline))
            bootstrap = stage / "bootstrap"
            compile_sources(compiler, "forgeTest", bootstrap, cp)
            cp.insert(0, bootstrap)
        compile_sources(compiler, "test", test_classes, cp)
        runner = [java, "-ea", "-Xmx256m", "-Dio.netty.eventLoopThreads=2", "-cp",
                  os.pathsep.join(map(str, [test_classes] + cp))]
        run(*runner, "io.github.leafyezi233.packetpress.FrameTests")
        if args.forge_check:
            # The dedicated server strips client-side C17 construction and S3F
            # accessors. Use only those two official client packet classes in
            # the temporary embedded-pair fixture, never in the mod artifact.
            DEPS["client"] = CLIENT
            with zipfile.ZipFile(dependency("client", args.offline)) as client:
                (stage / "iz.class").write_bytes(client.read("iz.class"))
                (stage / "gr.class").write_bytes(client.read("gr.class"))
            forge_manager(stage, jars, java)
            runner[-1] = str(stage) + os.pathsep + runner[-1]
            runner.insert(1, "-Dpacketpress.test.patched=true")
        if args.forge_check:
            run(*runner, "LanTransformerTest", dependency("client", args.offline))
        run(*runner, "ForgeBootstrap" if args.forge_check else "ForgeWireTest", version)
        if args.bench:
            run(*runner, "io.github.leafyezi233.packetpress.Benchmark")
        candidate.replace(target)
    print(target.name, "SHA-256:", digest(target))


if __name__ == "__main__":
    main()
