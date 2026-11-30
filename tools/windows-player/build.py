"""Build the self-contained Windows bootstrap EXE from project-owned sources."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent


def build(jdk, m2, output):
    csc = Path(os.environ["WINDIR"]) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"
    lock = json.loads((HERE / "runtime-lock.json").read_text(encoding="utf-8"))
    jars = []
    for pin in lock["jars"]:
        source = m2 / pin["url"].split("/maven2/", 1)[1]
        with source.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != pin["sha256"]:
                raise ValueError("Unexpected compiler dependency: " + source.name)
        jars.append(str(source))
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as temporary:
        stage = Path(temporary)
        classes = stage / "classes"
        classes.mkdir()
        sources = sorted((ROOT / "native-host/src/main/java").rglob("*.java"))
        listing = stage / "sources.txt"
        listing.write_text("\n".join('"' + p.as_posix() + '"' for p in sources), encoding="utf-8")
        subprocess.run([jdk / "bin/javac.exe", "-proc:none", "--release", "17", "-encoding", "UTF-8",
                        "-classpath", os.pathsep.join(jars), "-d", classes, "@" + str(listing)], check=True)
        app = stage / "host.jar"
        with ZipFile(app, "w", ZIP_DEFLATED) as jar:
            for item in sorted(classes.rglob("*.class")):
                jar.write(item, item.relative_to(classes).as_posix())
        exe = stage / "MonsterLife-Windows-x64.exe"
        subprocess.run([csc, "/nologo", "/platform:x64", "/target:exe", "/optimize+", "/debug-",
                        "/reference:System.Windows.Forms.dll", "/reference:System.Web.Extensions.dll",
                        "/reference:System.IO.Compression.dll", "/reference:System.IO.Compression.FileSystem.dll",
                        "/resource:" + str(app) + ",host.jar", "/resource:" + str(HERE / "runtime-lock.json") + ",runtime-lock.json",
                        "/out:" + str(exe), str(HERE / "Player.cs")], check=True)
        exe.replace(output)
    print(output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jdk", type=Path, default=ROOT / "runtime/toolchains/ghidra/jdk-25.0.5.1+2")
    parser.add_argument("--m2", type=Path, default=ROOT / "runtime/toolchains/m2")
    parser.add_argument("--output", type=Path, default=ROOT / "build/windows-player/MonsterLife-Windows-x64.exe")
    args = parser.parse_args()
    build(args.jdk.resolve(), args.m2.resolve(), args.output.resolve())

