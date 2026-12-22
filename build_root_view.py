"""Build and package the ARM64 IQOOSu root mount view module."""
import io
import os
import pathlib
import subprocess
import tarfile

R = pathlib.Path(__file__).resolve().parent
SDK = pathlib.Path(os.environ.get('ANDROID_HOME', str(pathlib.Path.home() / 'scoop/apps/android-clt/current')))
CXX = SDK / 'ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android28-clang++.cmd'
OUT = pathlib.Path(os.environ.get('IQOOSU_BUILD_DIR', str(R / 'build'))).resolve()
OUT.mkdir(parents=True, exist_ok=True)
subprocess.run([str(CXX), '-std=c++17', '-O2', '-Wall', '-Wextra', '-Werror', '-Wno-unused-function',
                '-fPIC', '-shared', '-static-libstdc++', str(R / 'native/root_mount_module.cpp'),
                '-llog', '-o', str(OUT / 'root-mount-view.so')], check=True)
files = {
    'module.prop': b'id=iqoosu_root_view\nname=IQOOSu private root mount view\nversion=0.7\nversionCode=7\nauthor=IQOOSu\ndescription=HMA-scoped app, app-zygote and isolated-service mount isolation; authorized root apps retain access\n',
    'zygisk/arm64-v8a.so': (OUT / 'root-mount-view.so').read_bytes(),
}
with tarfile.open(R / 'app/src/main/assets/iqoosu_root_view.tar', 'w') as archive:
    for name, data in files.items():
        info = tarfile.TarInfo('iqoosu_root_view/' + name)
        info.size, info.mode = len(data), 0o644
        archive.addfile(info, io.BytesIO(data))
print('Root view module built and packaged', flush=True)
