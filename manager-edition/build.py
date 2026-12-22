"""Build the standalone IQOOSu module library without legacy assets or services."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

edition = Path(__file__).resolve().parent
project = edition.parent
sdk = Path(os.environ.get("ANDROID_HOME") or Path.home() / "scoop/apps/android-clt/current")
tools = sdk / "build-tools/37.0.0"
android = sdk / "platforms/android-37.0/android.jar"
out = project / "build" / "manager-edition"
out.mkdir(parents=True, exist_ok=True)
apk = out / "IQOOSu-Modules.apk"


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


with tempfile.TemporaryDirectory(prefix="build-", dir=out) as temp:
    work = Path(temp)
    classes = work / "classes"
    classes.mkdir()
    sources = []
    for source in sorted((edition / "src").glob("*.java")):
        clean = work / source.name
        clean.write_text(source.read_text(encoding="utf-8-sig"), encoding="utf-8")
        sources.append(clean)

    resources = work / "resources.zip"
    run(tools / "aapt2.exe", "compile", "--dir", project / "app/src/main/res", "-o", resources)
    base = work / "base.apk"
    run(tools / "aapt2.exe", "link", "-o", base, "--manifest", edition / "AndroidManifest.xml",
        "-I", android, resources)
    run("javac", "-encoding", "UTF-8", "--release", "11", "-classpath", android,
        "-d", classes, *sources)
    jar = work / "classes.jar"
    with zipfile.ZipFile(jar, "w") as archive:
        for item in classes.rglob("*.class"):
            archive.write(item, item.relative_to(classes).as_posix())
    dex = work / "dex"
    dex.mkdir()
    run(tools / "d8.bat", "--lib", android, "--min-api", "28", "--output", dex, jar)
    packed = work / "packed.apk"
    with zipfile.ZipFile(base) as source, zipfile.ZipFile(packed, "w") as dest:
        for item in source.infolist():
            dest.writestr(item, source.read(item))
        dest.write(dex / "classes.dex", "classes.dex")
    aligned = work / "aligned.apk"
    run(tools / "zipalign.exe", "-f", "4", packed, aligned)
    signed = work / apk.name
    run(tools / "apksigner.bat", "sign", "--ks", project / "local-signing.p12",
        "--ks-key-alias", "iqoosu", "--ks-pass", "pass:android",
        "--key-pass", "pass:android", "--out", signed, aligned)
    run(tools / "apksigner.bat", "verify", "--verbose", signed)
    run(tools / "zipalign.exe", "-c", "4", signed)
    with zipfile.ZipFile(signed) as archive:
        assert archive.testzip() is None
        assert not any(name.startswith(("assets/", "lib/")) for name in archive.namelist())
    signed.replace(apk)
    (out / (apk.name + ".sha256")).write_text(
        hashlib.sha256(apk.read_bytes()).hexdigest() + "  " + apk.name + "\n", encoding="ascii"
    )
print(apk)
