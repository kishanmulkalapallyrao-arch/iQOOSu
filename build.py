"""Build locally with the Android SDK + NDK and JDK. No Gradle download needed."""
import os, pathlib, subprocess, zipfile, shutil, hashlib, json
R=pathlib.Path(__file__).resolve().parent
SDK=pathlib.Path(os.environ.get('ANDROID_HOME',str(pathlib.Path.home()/'scoop/apps/android-clt/current')))
BT=SDK/'build-tools/37.0.0'
ANDROID=SDK/'platforms/android-37.0/android.jar'
OUT=pathlib.Path(os.environ.get('IQOOSU_BUILD_DIR',str(R/'build'))).resolve()
OUT.mkdir(parents=True,exist_ok=True)
def run(*args):
    print('>', ' '.join(map(str,args)),flush=True)
    subprocess.run([str(x) for x in args],check=True,cwd=R)

run('python',R/'tools/check_source_encoding.py')
run('python',R/'build_root_view.py')
run('python',R/'build_file_overlays.py')
run('python',R/'build_detector_shield.py')
run('python',R/'prepare_assets.py')
run('python',R/'build_package_studio.py')
shutil.copy2(R/'vendor/liquidglass/LICENSE',R/'app/src/main/assets/licenses/Liquid-Glass-Android-LICENSE.txt')
susfs_deps=json.loads((R/'vendor/susfs4ksu-lkm/dependencies.json').read_text())
for item in susfs_deps['files']:
    src=R/'vendor/susfs4ksu-lkm'/item['file']
    if hashlib.sha256(src.read_bytes()).hexdigest()!=item['sha256']:
        raise SystemExit('susfs4ksu-lkm checksum mismatch: '+item['file'])
    name='susfs_guard_lkm.ko' if item['file'].endswith('.ko') else item['file']
    shutil.copy2(src,R/'app/src/main/assets'/name)
payloads=R/'app/src/main/assets/root-setup'
expected=dict(line.split('=',1) for line in (payloads/'payloads.properties').read_text().splitlines() if '=' in line)
for name in ('timer','su','magiskpolicy'):
    if hashlib.sha256((payloads/name).read_bytes()).hexdigest()!=expected.get(name+'.sha256'):
        raise SystemExit('Root payload checksum mismatch: '+name)
clang=SDK/'ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android28-clang.cmd'
run(clang,'-O2','-Wall','-Wextra','-Werror',R/'native/policy_guard.c','-o',R/'app/src/main/assets/policy-guard')
for name,asset in [('iqoosu-policy-guard','policy-guard'),('iqoosu-busybox','busybox'),('iqoosu-repair-sux.sh','repair-sux.sh')]:
    expected[name+'.sha256']=hashlib.sha256((R/'app/src/main/assets'/asset).read_bytes()).hexdigest()
(payloads/'payloads.properties').write_text(''.join(k+'='+v+'\n' for k,v in expected.items()),encoding='utf-8')
clang=SDK/'ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android28-clang.cmd'
run(clang,'-O2','-Wall','-Wextra','-Werror',R/'native/runner.c','-o',R/'app/src/main/assets/runner')
run(clang,'-O2','-Wall','-Wextra','-Werror','-static',R/'native/app_root.c','-o',R/'app/src/main/assets/app-su')
run(clang,'-O2','-Wall','-Wextra','-Werror',R/'native/app_root.c','-o',R/'app/src/main/assets/app-su-client')
licenses=R/'app/src/main/assets/adb-licenses'
licenses.mkdir(exist_ok=True)
for license in (R/'vendor/adb/licenses').iterdir():
    if license.is_file(): shutil.copy2(license,licenses/license.name)
shutil.copy2(R/'vendor/adb/README.md',licenses/'NOTICE.md')
run(BT/'aapt2.exe','compile','--dir',R/'app/src/main/res','-o',OUT/'resources.zip')
glass=R/'vendor/liquidglass'
for item in json.loads((glass/'dependencies.json').read_text()):
    assert hashlib.sha256((glass/item['file']).read_bytes()).hexdigest()==item['sha256']
run(BT/'aapt2.exe','compile','--dir',glass/'aar/res','-o',OUT/'glass-resources.zip')
resource_java=OUT/'resource-java';resource_java.mkdir(exist_ok=True)
run(BT/'aapt2.exe','link','-o',OUT/'base.apk','--manifest',R/'app/src/main/AndroidManifest.xml','-I',ANDROID,'--auto-add-overlay','--java',resource_java,'--extra-packages','com.example.liquidglass','-A',R/'app/src/main/assets',OUT/'resources.zip',OUT/'glass-resources.zip')
work=OUT/'work'
if work.exists():
    if work.is_symlink() or work.resolve()!=OUT/'work' or OUT==OUT.parent or OUT==R:
        raise SystemExit('Unsafe build work path')
    shutil.rmtree(work)
src,gen,classes,dex=[work/name for name in ('src','gen','classes','dex')]
for folder in (src,gen,classes,dex): folder.mkdir(parents=True,exist_ok=True)
vendor=R/'vendor/adb'
for item in json.loads((vendor/'dependencies.json').read_text(encoding='utf-8')):
    if hashlib.sha256((vendor/item['file']).read_bytes()).hexdigest()!=item['sha256']:
        raise SystemExit('ADB dependency checksum mismatch: '+item['file'])
shutil.copytree(vendor/'libadb-src',src,dirs_exist_ok=True)
shutil.copytree(R/'app/src/main/java',src,dirs_exist_ok=True)
libs=[glass/'renderer.jar',glass/'kotlin-stdlib-2.0.21.jar']
compile_only=[R/'vendor/xposed/api-82.jar']
assert hashlib.sha256(compile_only[0].read_bytes()).hexdigest()=='f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25'
shutil.copytree(resource_java,gen,dirs_exist_ok=True)
native={'lib/arm64-v8a/libnativegauss.so':(glass/'aar/jni/arm64-v8a/libnativegauss.so').read_bytes()}
for name in ('spake2-2.2.1','conscrypt-2.5.3'):
    with zipfile.ZipFile(vendor/(name+'.aar')) as archive:
        jar=work/(name+'.jar');jar.write_bytes(archive.read('classes.jar'));libs.append(jar)
        for entry in archive.namelist():
            if entry.startswith('jni/arm64-v8a/') and entry.endswith('.so'):
                native[entry.replace('jni/','lib/',1)]=archive.read(entry)
libs += [vendor/(name+'-1.81.jar') for name in ('bcprov','bcpkix','bcutil')]
stubs=src/'androidx/annotation';stubs.mkdir(parents=True,exist_ok=True)
annotations={'NonNull':'','Nullable':'','CallSuper':'','WorkerThread':'','VisibleForTesting':'int otherwise() default 2;',
    'RequiresApi':'int value() default 1; int api() default 1;', 'GuardedBy':'String value();',
    'IntDef':'long[] value() default {}; boolean flag() default false;', 'StringDef':'String[] value() default {};'}
for name,body in annotations.items():
    (stubs/(name+'.java')).write_text('package androidx.annotation; import java.lang.annotation.*; @Retention(RetentionPolicy.CLASS) public @interface '+name+' {'+body+'}',encoding='utf-8')
framework=SDK/'platforms/android-37.0/framework.aidl'
for folder in (R/'app/src/main/aidl',):
    for aidl in folder.rglob('*.aidl'):
        run(BT/'aidl.exe','-I'+str(folder),'-I'+str(framework.parent),'-p'+str(framework),'-o'+str(gen),aidl)
sources=work/'sources.txt'
sources.write_text('\n'.join('"'+p.as_posix()+'"' for folder in (src,gen) for p in folder.rglob('*.java')))
run('javac','-encoding','UTF-8','-source','11','-target','11','-classpath',os.pathsep.join(map(str,[ANDROID]+libs+compile_only)),'-d',classes,'@'+str(sources))
classjar=work/'classes.jar'
with zipfile.ZipFile(classjar,'w') as z:
    for p in classes.rglob('*.class'):z.write(p,p.relative_to(classes).as_posix())
run(BT/'d8.bat','--lib',ANDROID,'--classpath',compile_only[0],'--min-api','28','--output',dex,classjar,*libs)
with zipfile.ZipFile(OUT/'base.apk','r') as base, zipfile.ZipFile(OUT/'packed.apk','w',zipfile.ZIP_DEFLATED) as z:
    for entry in base.infolist():
        compression=zipfile.ZIP_STORED if entry.filename in ('AndroidManifest.xml','resources.arsc') else zipfile.ZIP_DEFLATED
        z.writestr(entry.filename,base.read(entry.filename),compress_type=compression)
    for p in dex.glob('*.dex'): z.write(p,p.name)
    for name,data in native.items(): z.writestr(name,data)
run(BT/'zipalign.exe','-f','4',OUT/'packed.apk',OUT/'aligned.apk')
key=R/'local-signing.p12'
if not key.exists():
    run('keytool','-genkeypair','-keystore',key,'-storepass','android','-keypass','android','-alias','iqoosu','-dname','CN=IQOOSu Local Development','-keyalg','RSA','-keysize','3072','-validity','3650')
run(BT/'apksigner.bat','sign','--ks',key,'--ks-key-alias','iqoosu','--ks-pass','pass:android','--key-pass','pass:android','--out',OUT/'IQOOSu.apk',OUT/'aligned.apk')
run(BT/'apksigner.bat','verify','--verbose',OUT/'IQOOSu.apk')
run(BT/'zipalign.exe','-c','4',OUT/'IQOOSu.apk')
with zipfile.ZipFile(OUT/'IQOOSu.apk') as z:
    for name in ('timer','su','magiskpolicy'):
        assert hashlib.sha256(z.read('assets/root-setup/'+name)).hexdigest()==expected[name+'.sha256']
(OUT/'IQOOSu.apk.sha256').write_text(hashlib.sha256((OUT/'IQOOSu.apk').read_bytes()).hexdigest()+'  IQOOSu.apk\n')
print('Built',OUT/'IQOOSu.apk')
