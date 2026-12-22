"""Exercise the production cleanup against fake namespaces on the phone."""
import pathlib, sys, shlex, json, time
R=pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0,str(R/'tools'))
from app_root_phone import adb
from import_hma_config import rt
B='/data/local/tmp/iqoosu-vector-test-'+str(time.time_ns())
OUT=R/'build/evidence/duck/vector-test';OUT.mkdir(parents=True,exist_ok=True)
checks=[]
def put(path, data):
    f=OUT/'push';f.write_text(data,encoding='utf-8',newline='\n')
    p=adb('push',str(f),B+'-push');assert p.returncode==0,p.stderr
    rt('mkdir -p '+shlex.quote(str(pathlib.PurePosixPath(path).parent))+' && cp '+B+'-push '+shlex.quote(path))
def check(name, value):
    checks.append(dict(name=name,passed=bool(value)));assert value,name
source=(R/'app/src/main/assets/control.sh').read_text()
func=source[source.index('unmount_vector_wrapper() {'):source.index('\nstop_vector()')].replace('/proc/',B+'/proc/')
put(B+'/test.sh','#!/system/bin/sh\nBB='+B+'/mock\nfail() { echo "$*"; exit 1; }\n'+func+'\nunmount_vector_wrapper\n')
put(B+'/mock',f'''#!/system/bin/sh
p=$3; target=$6
echo "$p $target" >> {B}/calls
if [ -f {B}/failure ]; then exit 1; fi
if [ -f {B}/vanish ]; then rm {B}/proc/$p/ns/mnt; exit 1; fi
ns=$(readlink {B}/proc/$p/ns/mnt)
for info in {B}/proc/*/mountinfo; do
 d=${{info%/mountinfo}}
 [ "$(readlink "$d/ns/mnt")" = "$ns" ] || continue
 awk -v target="$target" '$5 != target' "$info" > "$info.new"
 mv "$info.new" "$info"
done
''')
rt('chmod 755 '+B+'/mock')
owned='1 0 1:1 /adb/modules/zygisk_vector/bin/dex2oat64 /apex/com.android.art/bin/dex2oat64 ro - f2fs x rw\n'
other='2 0 1:1 /adb/iqoosu/sux-bridge/x/bin /apex/com.android.virt/bin ro - f2fs x rw\n'
decoy='3 0 1:1 /adb/modules/zygisk_vector/bin/dex2oat64.evil /apex/com.android.art/bin/dex2oat32 ro - f2fs x rw\n'
def setup():
    rt('rm -f '+B+'/failure '+B+'/vanish '+B+'/calls')
    for p,ns in [(1,1),(2,1),(3,2)]:
        put(B+f'/proc/{p}/mountinfo',owned+other+decoy)
        rt(f'mkdir -p {B}/proc/{p}/ns && ln -sf '+shlex.quote('mnt:['+str(ns)+']')+f' {B}/proc/{p}/ns/mnt')
def run():
    from app_root_phone import root
    p=root('sh '+B+'/test.sh; echo TEST_RC=$?')
    return int(p.stdout.rsplit('TEST_RC=',1)[1].strip())
try:
    setup();check('cleanup succeeds',run()==0)
    calls=rt('cat '+B+'/calls').splitlines();check('shared namespace cleaned once',len(calls)==2)
    for p in (1,2,3):check('preserves root and lookalike mounts '+str(p),rt(f'cat {B}/proc/{p}/mountinfo')==(other+decoy).strip())
    check('idempotent',run()==0 and rt('cat '+B+'/calls').splitlines()==calls)
    setup();rt('touch '+B+'/failure');check('surviving mount failure surfaces',run()!=0)
    setup();rt('touch '+B+'/vanish');check('exiting process tolerated',run()==0)
    setup();put(B+'/proc/1/mountinfo',owned+decoy.replace('bin/dex2oat32','bin/dex2oat64'))
    check('foreign stacked mount rejected',run()!=0)
    check('stacked mount left untouched',rt('test ! -f '+B+'/calls && echo safe')=='safe')
    print(f'{len(checks)} Vector mount assertions passed')
finally:
    (OUT/'results.json').write_text(json.dumps(checks,indent=2))
    rt('rm -rf '+B+' '+B+'-push')
