"""Prepare verified ARM64 module layouts, including the locally patched HMA backend."""
import hashlib, io, json, pathlib, tarfile, zipfile
import shutil
ROOT = pathlib.Path(__file__).resolve().parent
ASSETS = ROOT / 'app/src/main/assets'
sources = []

def digest(data):
    return hashlib.sha256(data).hexdigest()

def archive(name, module, mappings, links=None):
    path = next((ROOT / 'vendor').glob(name))
    with zipfile.ZipFile(path) as z:
        verified = 0
        for n in z.namelist():
            if n.endswith('.sha256'):
                expected = z.read(n).decode().strip().split()[0]
                assert digest(z.read(n[:-7])) == expected, n
                verified += 1
        files = {dst: z.read(src) for src, dst in mappings(z)}
        if module == 'nomount':
            files['metamount.sh']=(ASSETS/'nomount-metamount.sh').read_bytes()
            files['service.sh']=(ASSETS/'nomount-service.sh').read_bytes()
            files['nomount-uids.awk']=(ASSETS/'nomount-uids.awk').read_bytes()
            # /proc/modules shows the embedded struct-module name; nm talks to a
            # separate "nomount" key type that must stay. Patch only the name fields.
            for k in files:
                if k == 'lkm/nomount-android15-6.6.ko':
                    ko = files[k]
                    assert ko[0x87d8:0x87d8+7] == b'nomount'
                    ko = ko[:0x87d8] + b'vivo_io' + ko[0x87d8+7:]
                    files[k] = ko.replace(b'name=nomount', b'name=vivo_io')
                if k == 'common.sh':
                    files[k] = files[k].replace(b'rmmod nomount', b'rmmod vivo_io')
    with tarfile.open(ASSETS / (module + '.tar'), 'w') as t:
        for dst, data in files.items():
            info = tarfile.TarInfo(module + '/' + dst)
            info.size = len(data)
            info.mode = 0o755 if dst.startswith('bin/') or dst in ('daemon','cli') else 0o644
            t.addfile(info, io.BytesIO(data))
        for dst, target in (links or {}).items():
            info = tarfile.TarInfo(module + '/' + dst)
            info.type, info.linkname, info.mode = tarfile.SYMTYPE, target, 0o755
            t.addfile(info)
    sources.append({'file': path.name, 'sha256': digest(path.read_bytes()), 'verified_files': verified})

def zn(z):
    root = ['module.prop','post-fs-data.sh','service.sh','uninstall.sh','mazoku','cleanup.sh','action.sh','emulated-soft-reboot.sh','sepolicy.rule']
    result = [(n,n) for n in root] + [('module.prop','module.prop.orig'),('machikado.arm64','machikado'),('bin/arm64-v8a/zygiskd','bin/zygiskd64')]
    result += [('lib/arm64-v8a/'+n,'lib64/'+n) for n in ['libzygisk.so','libpayload.so','libzn_loader.so']]
    result += [(n,n) for n in z.namelist() if n.startswith('webroot/') and not n.endswith(('/','.sha256'))]
    return result

def vector(z):
    result = [(n,n) for n in ['module.prop','action.sh','service.sh','uninstall.sh','sepolicy.rule','framework/vector.dex','cli','daemon.apk','daemon','manager.apk','system.prop']]
    for abi, bits in [('arm64-v8a','64'),('armeabi-v7a','32')]:
        result += [('lib/'+abi+'/libzygisk.so','zygisk/'+abi+'.so'),('bin/'+abi+'/dex2oat','bin/dex2oat'+bits),('bin/'+abi+'/liboat_hook.so','bin/liboat_hook'+bits+'.so')]
    return result

archive('Zygisk-Next-*.zip','zygisksu',zn,{'bin/zygiskd':'./zygiskd64'})
archive('Vector-*.zip','zygisk_vector',vector)
def compat_archive(filename, expected, module, mapping):
    path=ROOT/'vendor'/filename
    if digest(path.read_bytes()) != expected:
        raise SystemExit('Untrusted compatibility archive: '+filename)
    archive(filename,module,mapping)

def nomount(z):
    files=[('bin/nm-arm64','bin/nm'),('bin/lkmloader-arm64','lkm/lkmloader')]
    files += [(n,n) for n in z.namelist() if n.startswith('lkm/') and n.endswith('.ko')]
    files += [(n,n) for n in ['module.prop','common.sh','metamount.sh','rule-paths.sh','service.sh']]
    return files
def hma(z):
    return [(n,n) for n in ['module.prop','classes.dex','manager.apk','zygisk/arm64-v8a.so','packages/android','hmaoss.sh','update_desc.sh']]+[('module.prop','module.prop.bak')]
compat_archive('NoMount-v2.2.0-release-605.zip','d40277cb8f495b78711fb72e5f19a79ab2627eba2f0eb2aec60b5fc8019fae83','nomount',nomount)
hma_release=json.loads((ROOT/'vendor/hma-iqoosu-release.json').read_text())
compat_archive(hma_release['file'],hma_release['sha256'],'hma_oss_zygisk',hma)
web=ASSETS/'nomount_web';web.mkdir(exist_ok=True)
with zipfile.ZipFile(ROOT/'vendor/NoMount-v2.2.0-release-605.zip') as z:
    for name in z.namelist():
        if name.startswith('webroot/') and not name.endswith('/'):
            rel=pathlib.PurePosixPath(name).relative_to('webroot')
            if '..' in rel.parts: raise SystemExit('Invalid WebUI asset path')
            dest=web/rel;dest.parent.mkdir(parents=True,exist_ok=True);dest.write_bytes(z.read(name))
# Use the readable source at the pinned release commit so adaptations are checked.
source=(ROOT/'vendor/nomount/module/webroot/index.js').read_bytes()
if digest(source) != '386c928ecbe6b4d6d42f023b07c440942b20b69e02f8a330ddd878d70e38df2d': raise SystemExit('NoMount WebUI source differs from pinned release')
js=source.decode('utf-8')
assert 'try { await exec(script); } catch (e) { throw e; }' in js
assert 'swSafe.onchange = e =>' in js
js=js.replace('try { await exec(script); } catch (e) { throw e; }','const result = await exec(script); if (result.errno) throw new Error(result.stderr || result.stdout || "NoMount operation failed");')
js=js.replace("swSafe.onchange = e => exec(e.target.checked ? `touch ${FILES.disable}` : `rm ${FILES.disable}`);", "swSafe.onchange = async e => { const result = await exec('/system/bin/sh /data/adb/iqoosu/compat.sh nomount-' + (e.target.checked ? 'off' : 'on') + ' locked'); if(result.errno) { showToast(result.stderr || result.stdout); e.target.checked = !e.target.checked; } };")
# Fail closed on module IDs before interpolating them into shell commands.
js=js.replace('const modPath = `${MOD_DIR}/${modId}`;', 'if (!/^[A-Za-z0-9_.-]+$/.test(modId) || modId === "." || modId === "..") throw new Error("Invalid module ID");\n    const modPath = `${MOD_DIR}/${modId}`;')
js=__import__('nomount_web_patch').adapt(js)
(web/'index.js').write_text(js,encoding='utf-8',newline='\n')
html=(web/'index.html').read_text(encoding='utf-8').replace('<head>','<head>\n<meta http-equiv="Content-Security-Policy" content="default-src \'none\'; script-src \'self\'; style-src \'self\' \'unsafe-inline\'; img-src \'self\' data: ksu:; connect-src \'self\'; font-src \'self\'; frame-src \'none\'; object-src \'none\'; base-uri \'none\'">')
html=html.replace('maximum-scale=1.0, user-scalable=no, ','')
html=html.replace('</head>','<link rel="stylesheet" href="iqoosu.css"></head>')
shutil.copy2(ROOT/'ports/nomount/iqoosu.css',web/'iqoosu.css')
shutil.copy2(ASSETS/'fonts/Poppins-Regular.ttf',web/'Poppins-Regular.ttf')
shutil.copy2(ASSETS/'fonts/Poppins-SemiBold.ttf',web/'Poppins-SemiBold.ttf')
(web/'index.html').write_text(html,encoding='utf-8',newline='\n')
for src,name in [('vendor/nomount/LICENSE','NoMount-GPL3.txt'),('vendor/nomount/kernel/LICENSE','NoMount-kernel-GPL2.txt'),('vendor/hma-oss/LICENSE.md','HMA-OSS-LICENSE.md')]:
    shutil.copy2(ROOT/src,ASSETS/'licenses'/name)
(ASSETS/'compat.sha256').write_text(''.join(digest((ASSETS/n).read_bytes())+'  '+n+'\n' for n in ['nomount.tar','hma_oss_zygisk.tar','iqoosu_root_view.tar','iqoosu_file_overlays.tar','iqoosu_shield.tar']),encoding='utf-8',newline='\n')
(ASSETS / 'payloads.sha256').write_text(''.join(digest(p.read_bytes())+'  '+p.name+'\n' for p in [ASSETS/'zygisksu.tar',ASSETS/'zygisk_vector.tar',ASSETS/'busybox']), encoding='utf-8', newline='\n')
(ROOT / 'vendor/releases.json').write_text(json.dumps(sources,indent=2)+'\n', encoding='utf-8')
print(json.dumps(sources,indent=2))
