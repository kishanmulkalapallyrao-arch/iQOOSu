"""Run the production compatibility lifecycle in an isolated phone sandbox."""
import hashlib, io, json, pathlib, shlex, sys, tarfile, time
R=pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0,str(R/'tools'))
from app_root_phone import adb, root
sys.stdout.reconfigure(encoding='utf-8')
B='/data/local/tmp/iqoosu-compat-tests-'+str(time.time_ns())
BB='/data/adb/iqoosu/busybox'
out=R/'build/evidence/compat'; out.mkdir(parents=True,exist_ok=True)
checks=[]
def rt(c):
 p=root(c); assert p.returncode==0,p.stderr
 return p.stdout
def run(c):
 s=rt(c+'; echo TEST_RC=$?')
 return int(s.rsplit('TEST_RC=',1)[1].strip()),s
def put(path,data):
 f=out/'push'; f.write_bytes(data.encode() if isinstance(data,str) else data)
 p=adb('push',str(f),B+'-push'); assert p.returncode==0,p.stderr
 rt('mkdir -p '+shlex.quote(str(pathlib.PurePosixPath(path).parent))+'; cp '+B+'-push '+shlex.quote(path))
def check(n,v):
 checks.append(dict(name=n,passed=bool(v)))
 assert v,n
def call(action): return run(BB+' sh '+B+'/base/compat.sh '+action)
def state():
 rc,s=call('status'); assert rc==0,s
 return dict(l.split('=',1) for l in s.splitlines() if '=' in l)
rt('mkdir -p '+B+'/base/state '+B+'/data '+B+'/modules/nomount/bin; ln -s '+BB+' '+B+'/base/busybox')
s=(R/'app/src/main/assets/compat.sh').read_text(encoding='utf-8')
s=s.replace('/data/adb/iqoosu',B+'/base').replace('/data/adb/modules',B+'/modules').replace('/data/adb/nomount',B+'/data').replace('/data/misc/hide_my_applist_',B+'/misc/hide_my_applist_').replace('/proc/stat',B+'/proc/stat').replace('/proc/$s/stat',B+'/proc/$s/stat')
s=s.replace('umask 077','pidof() { echo 123; }\ngetconf() { echo 100; }\numask 077')
put(B+'/base/compat.sh',s)
put(B+'/proc/stat','btime 1000\n')
put(B+'/proc/123/stat',' '.join(['123','(system_server)','S']+['0']*19)+'\n')
put(B+'/modules/nomount/bin/nm','#!/system/bin/sh\nexit 1\n')
rt('chmod 755 '+B+'/modules/nomount/bin/nm')
try:
 check('shell syntax',run(BB+' sh -n '+B+'/base/compat.sh')[0]==0)
 check('missing status unavailable',state()['HMA_LOADED']=='0')
 status=B+'/misc/hide_my_applist_test/status.json'
 for mode in range(1,5):
  put(status,json.dumps({'workMode':mode}))
  rt(BB+' touch -d @1001 '+status)
  v=state()
  check('fresh mode '+str(mode),v['HMA_LOADED']=='1' and v['HMA_MODE']==str(mode) and v['HMA_RUNNING']==('1' if mode==1 else '0'))
 for stamp in [999,1000]:
  rt(BB+' touch -d @'+str(stamp)+' '+status)
  check('stale/equal timestamp '+str(stamp),state()['HMA_LOADED']=='0')
 for value in ['0','5','20','1.5','-1','null','"1"','1e2']:
  put(status,'{"workMode":'+value+'}')
  rt(BB+' touch -d @1001 '+status)
  check('invalid mode '+value,state()['HMA_LOADED']=='0')
 put(B+'/base/state/hma','1')
 check('missing desired module pending',state().get('COMPAT_PENDING')=='1')
 put(B+'/modules/nomount/.iqoosu-oss173-nm605','')
 put(B+'/modules/nomount/disable','')
 put(B+'/modules/nomount/remove','')
 put(B+'/data/.exclusion_list.json','[{"uid":12345}]')
 payload={}
 for source,target in [('nomount-metamount.sh','metamount.sh'),('nomount-service.sh','service.sh'),('nomount-uids.awk','nomount-uids.awk')]:
  payload[target]=(R/'app/src/main/assets'/source).read_bytes()
 archive=io.BytesIO()
 with tarfile.open(fileobj=archive,mode='w') as t:
  for name,data in payload.items():
   info=tarfile.TarInfo('nomount/'+name);info.size=len(data);t.addfile(info,io.BytesIO(data))
 data=archive.getvalue(); digest=hashlib.sha256(data).hexdigest()
 put(B+'/base/nomount.tar',data)
 put(B+'/base/compat.sha256',digest+'  nomount.tar\n')
 for name in payload: put(B+'/modules/nomount/'+name,'old')
 cmd=BB+' flock -n '+B+'/data/.inject.lock '+BB+' sh '+B+'/base/compat.sh nomount-install'
 check('upgrade lock contention rejected',run(cmd)[0]!=0)
 check('busy update preserves old scripts',rt('cat '+B+'/modules/nomount/service.sh').strip()=='old')
 check('owned upgrade succeeds',call('nomount-install')[0]==0)
 for name,data in payload.items():
  actual=rt(BB+' sha256sum '+B+'/modules/nomount/'+name).split()[0]
  check('updated '+name,actual==hashlib.sha256(data).hexdigest())
 check('upgrade marker',rt('cat '+B+'/modules/nomount/.iqoosu-adapter-sha256').strip()==digest)
 check('disable preserved',run('test -f '+B+'/modules/nomount/disable')[0]==0)
 check('remove preserved',run('test -f '+B+'/modules/nomount/remove')[0]==0)
 check('exclusions preserved',rt('cat '+B+'/data/.exclusion_list.json').strip()=='[{"uid":12345}]')
 check('repeat upgrade succeeds',call('nomount-install')[0]==0)
 put(B+'/base/compat.sha256','0'*64+'  nomount.tar\n')
 check('corrupt payload rejected',call('nomount-install')[0]!=0)
 check('corrupt payload preserves marker',rt('cat '+B+'/modules/nomount/.iqoosu-adapter-sha256').strip()==digest)
 rt('rm '+B+'/modules/nomount/.iqoosu-oss173-nm605')
 check('foreign module rejected',call('nomount-install')[0]!=0)
 check('unknown action rejected',call('bogus')[0]!=0)
 # HMA upgrades preserve flags and external configuration, with an idempotent hash marker.
 archive=io.BytesIO()
 with tarfile.open(fileobj=archive,mode='w') as t:
  for name in ['classes.dex','manager.apk','zygisk/arm64-v8a.so','module.prop']:
   data=('updated '+name).encode();info=tarfile.TarInfo('hma_oss_zygisk/'+name);info.size=len(data);t.addfile(info,io.BytesIO(data))
 data=archive.getvalue();hma_digest=hashlib.sha256(data).hexdigest()
 rv_data=(R/'app/src/main/assets/iqoosu_root_view.tar').read_bytes()
 rv_digest=hashlib.sha256(rv_data).hexdigest()
 put(B+'/base/iqoosu_root_view.tar',rv_data)
 put(B+'/base/hma_oss_zygisk.tar',data)
 put(B+'/base/compat.sha256',hma_digest+'  hma_oss_zygisk.tar\n'+rv_digest+'  iqoosu_root_view.tar\n')
 hma=B+'/modules/hma_oss_zygisk'
 put(hma+'/.iqoosu-oss173-nm605','');put(hma+'/classes.dex','old');put(hma+'/disable','');put(hma+'/remove','')
 config=B+'/misc/hide_my_applist_test/config.json';put(config,'{"scope":{"kept":{}}}')
 check('HMA upgrade succeeds',call('hma-install')[0]==0)
 check('HMA updated payload',rt('cat '+hma+'/classes.dex').strip()=='updated classes.dex')
 check('HMA marker',rt('cat '+hma+'/.iqoosu-payload-sha256').strip()==hma_digest)
 check('HMA disable preserved',run('test -f '+hma+'/disable')[0]==0)
 check('HMA remove preserved',run('test -f '+hma+'/remove')[0]==0)
 check('HMA config preserved',rt('cat '+config).strip()=='{"scope":{"kept":{}}}')
 check('HMA restart marked',rt('cat '+B+'/base/state/pending-zygote').strip()=='123')
 check('HMA rollback retained',rt('cat '+B+'/base/backups/hma-before-*/classes.dex').strip()=='old')
 rt('rm '+B+'/base/state/pending-zygote')
 check('HMA repeat upgrade succeeds',call('hma-install')[0]==0)
 check('HMA repeat does not require restart',run('test ! -e '+B+'/base/state/pending-zygote')[0]==0)
 put(B+'/base/compat.sha256','0'*64+'  hma_oss_zygisk.tar\n')
 check('HMA corrupt payload rejected',call('hma-install')[0]!=0)
 check('HMA corruption preserves current payload',rt('cat '+hma+'/classes.dex').strip()=='updated classes.dex')
 rt('rm '+hma+'/.iqoosu-oss173-nm605')
 check('HMA foreign ownership rejected',call('hma-install')[0]!=0)
 put(B+'/base/compat.sha256',rv_digest+'  iqoosu_root_view.tar\n')
 rv=B+'/modules/iqoosu_root_view'
 check('root view initially disabled with HMA',run('test -f '+rv+'/disable')[0]==0)
 rt('rm '+hma+'/disable '+hma+'/remove')
 check('root view enables for active HMA',call('root-view-install')[0]==0 and run('test ! -e '+rv+'/disable')[0]==0)
 put(rv+'/canary','dev.test');put(rv+'/disable','');put(rv+'/remove','')
 put(rv+'/.iqoosu-payload-sha256','old');put(rv+'/module.prop','old')
 check('root view owned upgrade succeeds',call('root-view-install')[0]==0)
 check('root view upgrade retains canary',rt('cat '+rv+'/canary').strip()=='dev.test')
 check('root view upgrade retains remove',run('test -f '+rv+'/remove')[0]==0)
 check('removed root view not re-enabled',run('test -f '+rv+'/disable')[0]==0)
 check('root view rollback retained',rt('cat '+B+'/base/backups/root-view-before-*/module.prop').strip()=='old')
 rt('rm '+rv+'/.iqoosu-oss173-nm605')
 check('root view foreign ownership rejected',call('root-view-install')[0]!=0)
 print(str(len(checks))+' compatibility lifecycle assertions PASS')
finally:
 (out/'results.json').write_text(json.dumps(checks,indent=2),encoding='utf-8')
 (out/'sandbox.txt').write_text(B,encoding='utf-8')
