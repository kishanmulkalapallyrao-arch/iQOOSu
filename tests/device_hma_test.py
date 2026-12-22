"""Scoped HMA Settings test. Only changes the disposable probe's HMA scope.
Restores the previous scope and restarts the framework in finally.
"""
import json, sys, time, pathlib, shlex
R=pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0,str(R/'tools'));sys.path.insert(0,str(R/'tests'))
from app_root_phone import adb,root
from device_privacy_test import probe as raw_probe
sys.stdout.reconfigure(encoding='utf-8')
out=R/'build/evidence/hma-patched/scoped-tests';out.mkdir(parents=True,exist_ok=True)
def rt(cmd):
 from import_hma_config import rt as checked_root
 return checked_root(cmd)
def probe():
 for attempt in range(45):
  try: return raw_probe()
  except RuntimeError as e:
   if 'does not exist' not in str(e) or attempt==44: raise
   time.sleep(1)
def actual():
 return {k:adb('shell','settings','get','global',k).stdout.strip() for k in ('adb_enabled','adb_wifi_enabled','development_settings_enabled')}
def restart():
 from import_hma_config import restart as restart_hma
 restart_hma()
path=rt('echo /data/misc/hide_my_applist_*/config.json')
assert path.startswith('/data/misc/hide_my_applist_') and '*' not in path
original=rt('cat '+shlex.quote(path));cfg=json.loads(original)
(out/'original-config.json').write_text(original,encoding='utf-8')
old=cfg['scope'].get('dev.iqoosu.probe')
def write_config(c):
 local=out/'test-config.json';local.write_text(json.dumps(c,separators=(',',':')),encoding='utf-8')
 remote='/data/local/tmp/iqoosu-hma-test-config.json'
 p=adb('push',str(local),remote);assert p.returncode==0,p.stderr
 rt('cat '+remote+' > '+shlex.quote(path))
checks=[]
def check(n,a,e):
 checks.append({'name':n,'actual':a,'expected':e,'passed':a==e})
 if a!=e: print('FAIL',n,repr(a),'expected',repr(e),flush=True)
before=actual()
try:
 assert adb('shell','getprop','persist.sys.iqoosu.hooks').stdout.strip()=='0','Vector privacy hooks must be off'
 base=probe();(out/'baseline.json').write_text(json.dumps(base,indent=2))
 cfg['scope']['dev.iqoosu.probe']={'applySettingsPresets':['dev_options'],'extraAppList':['dev.iqoosu.manager']}
 write_config(cfg);restart();print('Scoped HMA initialized',flush=True)
 data=probe();(out/'scoped.json').write_text(json.dumps(data,indent=2))
 for key in before:
  for suffix in ('','_string','_direct','_cursor','_selected','_bundleQuery','_reversed','_duplicate','_nullProjection'):
   check(key+suffix,data.get(key+suffix),0 if suffix=='' else '0')
  check(key+'_nameOnly',data.get(key+'_nameOnly'),key)
  for suffix in ('_nameOnly_columns','_reversed_columns','_duplicate_columns'):
   check(key+suffix,data.get(key+suffix),base.get(key+suffix))
 for name,passed in data['cursorChecks'].items(): check('cursor '+name,passed,True)
 check('empty query remains empty',data.get('emptyQuery'),0)
 check('invalid projection behavior preserved',data.get('invalidProjection'),base.get('invalidProjection'))
 check('64 concurrent selected queries',data.get('concurrentQueries'),['0']*64)
 check('real settings unchanged',actual(),before)
 check('root intact',rt('id -u'),'0')
 check('Vector privacy remains off',adb('shell','getprop','persist.sys.iqoosu.hooks').stdout.strip(),'0')
 print('Scoped checks complete',flush=True)
finally:
 latest=json.loads(rt('cat '+shlex.quote(path)))
 if old is None: latest['scope'].pop('dev.iqoosu.probe',None)
 else: latest['scope']['dev.iqoosu.probe']=old
 write_config(latest);restart();print('Original HMA scope restored',flush=True)
 if 'base' in locals():
  restored=probe()
  for key in before: check('unscoped restored '+key,restored.get(key),base.get(key))
  check('unscoped selected query restored',restored.get('concurrentQueries'),base.get('concurrentQueries'))
  expected_scopes={k:v for k,v in cfg['scope'].items() if k!='dev.iqoosu.probe'}
  if old is not None: expected_scopes['dev.iqoosu.probe']=old
  check('imported scopes preserved',json.loads(rt('cat '+shlex.quote(path)))['scope']==expected_scopes,True)
 (out/'results.json').write_text(json.dumps(checks,indent=2))
 print(f'{sum(c["passed"] for c in checks)}/{len(checks)} HMA assertions passed',flush=True)
assert all(c['passed'] for c in checks)
