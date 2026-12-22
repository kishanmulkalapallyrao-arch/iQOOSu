"""Build the userspace CLI and independent Zygisk file overlay module."""
import io, os, pathlib, subprocess, tarfile
R=pathlib.Path(__file__).resolve().parent
SDK=pathlib.Path(os.environ.get('ANDROID_HOME',str(pathlib.Path.home()/'scoop/apps/android-clt/current')))
CXX=SDK/'ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android28-clang++.cmd'
OUT=pathlib.Path(os.environ.get('IQOOSU_BUILD_DIR',str(R/'build'))).resolve()
OUT.mkdir(parents=True,exist_ok=True)
flags=['-std=c++17','-O2','-Wall','-Wextra','-Werror','-static-libstdc++']
assets=R/'app/src/main/assets'
subprocess.run([str(CXX),*flags,str(R/'native/file_overlay_cli.cpp'),'-o',str(assets/'file-overlays-cli')],check=True)
subprocess.run([str(CXX),*flags,'-fPIC','-shared',str(R/'native/file_overlay_module.cpp'),'-llog','-o',str(OUT/'file-overlays.so')],check=True)
files={
    'module.prop':b'id=iqoosu_file_overlays\nname=IQOOSu app file overlays\nversion=0.1\nversionCode=1\nauthor=IQOOSu\ndescription=Userspace read-only configuration file replacements in selected app namespaces; requires Zygisk\n',
    'zygisk/arm64-v8a.so':(OUT/'file-overlays.so').read_bytes(),
}
with tarfile.open(assets/'iqoosu_file_overlays.tar','w') as archive:
    for name,data in files.items():
        info=tarfile.TarInfo('iqoosu_file_overlays/'+name);info.size=len(data);info.mode=0o644;archive.addfile(info,io.BytesIO(data))
print('Userspace file overlays built',flush=True)
