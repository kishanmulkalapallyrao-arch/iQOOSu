"""Production adapters with a mock kernel CLI in an isolated phone sandbox."""
import base64,json,pathlib,shlex,sys,time,tarfile,io
R=pathlib.Path(__file__).resolve().parents[1];sys.path.insert(0,str(R/'tools'))
from app_root_phone import adb,root
sys.stdout.reconfigure(encoding='utf-8')
B='/data/local/tmp/iqoosu-nm-tests-'+str(int(time.time()))
BB='/data/adb/iqoosu/busybox';out=R/'build/evidence/nomount';out.mkdir(parents=True,exist_ok=True)
checks=[]
def rt(c):
 p=root(c);assert p.returncode==0,p.stdout+p.stderr
 return p.stdout
def run(c):
 s=rt(c+'; echo TEST_RC=$?');return int(s.rsplit('TEST_RC=',1)[1].strip()),s
def check(name,ok):
 checks.append({'name':name,'passed':bool(ok)})
 if not ok: raise AssertionError(name)
def put(path,data):
 local=out/'push';local.write_bytes(data.encode() if isinstance(data,str) else data)
 p=adb('push',str(local),B+'-push');assert p.returncode==0,p.stderr
 rt('mkdir -p '+shlex.quote(str(pathlib.PurePosixPath(path).parent))+'; cp '+B+'-push '+shlex.quote(path))
def log():
 text=rt('cat '+B+'/log 2>/dev/null')
 return [base64.b64decode(x).decode().rstrip('\0').split('\0') for x in text.splitlines() if x]
def reset():
 rt('rm -f '+B+'/data/disable '+B+'/modules/nomount/disable '+B+'/fail '+B+'/log')
def scanner(args=''): return run(BB+' sh '+B+'/modules/nomount/metamount.sh '+args)
def service(): return run(BB+' sh '+B+'/modules/nomount/service.sh')
rt('mkdir -p '+B+'/modules/nomount/bin '+B+'/base/state '+B+'/data; ln -s '+BB+' '+B+'/base/busybox')
for src,dest in [('nomount-metamount.sh','metamount.sh'),('nomount-service.sh','service.sh'),('nomount-uids.awk','nomount-uids.awk')]:
 s=(R/'app/src/main/assets'/src).read_text().replace('/data/adb/iqoosu',B+'/base').replace('/data/adb/nomount',B+'/data').replace('/data/adb/modules',B+'/modules')
 put(B+'/modules/nomount/'+dest,s)
put(B+'/modules/nomount/rule-paths.sh',(R/'vendor/nomount/module/rule-paths.sh').read_text())
put(B+'/modules/nomount/bin/nm',f'''#!/system/bin/sh
printf '%s\\0' "$@" | {BB} base64 -w0 >> {B}/log
echo >> {B}/log
case "$1 $2" in
 'version ') echo "${{NM_TEST_VERSION:-22 (605)}}";;
 'rule add'|'rule del'|'uid add'|'uid clear'|'uid block_isolated')
  [ "$(cat {B}/fail 2>/dev/null)" != "$1 $2" ] || exit 7;;
esac
exit 0
''')
rt('chmod 755 '+B+'/modules/nomount/bin/nm')
try:
 check('scanner syntax',run(BB+' sh -n '+B+'/modules/nomount/metamount.sh')[0]==0)
 check('service syntax',run(BB+' sh -n '+B+'/modules/nomount/service.sh')[0]==0)
 check('empty modules',scanner()[0]==0)
 for arg in ['load ../escape','load .hidden','load bad\\;id','unknown a','load absent','load nomount']:
  check('reject '+arg,scanner(arg)[0]!=0)
 check('API mismatch',run('NM_TEST_VERSION=23 '+BB+' sh '+B+'/modules/nomount/metamount.sh')[0]!=0)
 for mod in ['a','b','disabled','removed','skip']: put(B+'/modules/'+mod+'/system/etc/shared','test')
 for mod,flag in [('disabled','disable'),('removed','remove'),('skip','skip_mount')]: put(B+'/modules/'+mod+'/'+flag,'')
 weird=['with space',"with'quote",'semi;colon','line\nbreak','dollar$(id)']
 for name in weird: put(B+'/modules/a/system/etc/'+name,'x')
 put(B+'/modules/a/system/etc/gone/.remove','')
 put(B+'/modules/a/system/etc/empty/.replace','')
 put(B+'/modules/a/system/etc/full/.replace','')
 put(B+'/modules/a/system/etc/full/child','x')
 reset();check('all modules',scanner()[0]==0);events=log()
 pairs=[a for e in events if e[:2]==['rule','add'] for a in e[2:]]
 for name in weird:check('literal filename '+repr(name),'/system/etc/'+name in pairs)
 for mod in ['disabled','removed','skip']:check('honor '+mod,not any(B+'/modules/'+mod+'/' in a for a in pairs))
 check('whiteout marker',any(e[:3]==['rule','add','--whiteout'] and '/system/etc/gone' in e for e in events))
 check('opaque marker',any(e[:3]==['rule','add','--opaque'] and '/system/etc/full' in e for e in events))
 reset();check('unload overlap',scanner('unload b')[0]==0);events=log()
 check('lower module restored',any(B+'/modules/a/system/etc/shared' in e for e in events))
 check('unloaded module absent',not any(B+'/modules/b/system/etc/shared' in e for e in events if e[:2]==['rule','add']))
 put(B+'/data/rules-orphan.nul',b'/system/orphan\0');reset();check('orphan ledger',scanner()[0]==0)
 check('orphan deleted',any(e[:2]==['rule','del'] and '/system/orphan' in e for e in log()))
 archive=out/'batch.tar'
 with tarfile.open(archive,'w') as t:
  for n in range(450):
   info=tarfile.TarInfo(f'a/system/batch/file{n}');info.size=1;t.addfile(info,io.BytesIO(b'x'))
 adb('push',str(archive),B+'-batch.tar');rt(BB+' tar -xf '+B+'-batch.tar -C '+B+'/modules')
 reset();check('large batches',scanner()[0]==0)
 check('bounded CLI batches',all(len(e)<=203 for e in log() if e[:2] in [['rule','add'],['rule','del']]))
 reset();put(B+'/fail','rule add');check('rule failure surfaced',scanner()[0]!=0)
 check('failure clears partial rules',any(e==['clear','all'] for e in log()))
 check('failure disables',run('test -f '+B+'/data/disable')[0]==0)
 reset();rt('ln -s loop '+B+'/modules/a/system/loop')
 check('symlink cycle fails',scanner()[0]!=0);rt('rm '+B+'/modules/a/system/loop');reset()
 put(B+'/data/.exclusion_list.json',json.dumps([{'uid':10001,'label':'quote" and \\ and \n'},{'uid':'2147483647'}]))
 check('UID restoration',service()[0]==0);events=log()
 check('clear stale UIDs',any(e==['uid','clear'] for e in events))
 check('UID boundaries',any(e==['uid','add','10001','2147483647'] for e in events))
 for i,bad in enumerate(['', '{}','[null]','[{"uid":-1}]','[{"uid":2147483648}]','[{"uid":"1;id"}]','[{"uid":1},]','[{"uid":1,"uid":2}]','[{"uid":1}]junk','[{"uid":1e2}]','[{"x":{"uid":1}}]','[{"uid":01}]','[{"uid":1,"x":"\\z"}]']):
  reset();put(B+'/data/.exclusion_list.json',bad);check('invalid JSON/UID '+str(i),service()[0]!=0)
  check('invalid list leaves kernel untouched '+str(i),not log())
 reset();put(B+'/data/.exclusion_list.json','[]');put(B+'/data/.block_isolated_uids','')
 check('empty list and isolated on',service()[0]==0)
 check('isolated flag applied',any(e==['uid','block_isolated','on'] for e in log()))
 put(B+'/fail','uid clear');check('UID kernel failure surfaced',service()[0]!=0)
 reset();check('lock contention',run(BB+' flock -n '+B+'/data/.inject.lock '+BB+' sh -c '+shlex.quote(BB+' sh '+B+'/modules/nomount/metamount.sh'))[0]!=0)
 print(f'{len(checks)} NoMount adapter assertions PASS',flush=True)
finally:
 (out/'results.json').write_text(json.dumps(checks,indent=2))
 (out/'sandbox.txt').write_text(B)
