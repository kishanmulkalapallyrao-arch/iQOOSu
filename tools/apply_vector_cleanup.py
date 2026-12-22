"""Deploy the tested controller and clean only exact Vector wrapper mounts."""
import pathlib,sys,json,hashlib
sys.path.insert(0,str(pathlib.Path(__file__).resolve().parent))
from app_root_phone import adb
from import_hma_config import rt,CONFIG
R=pathlib.Path(__file__).resolve().parents[1];O=R/'build/evidence/duck';O.mkdir(parents=True,exist_ok=True)
source=(R/'app/src/main/assets/control.sh').read_text()
function=source[source.index('unmount_vector_wrapper() {'):source.index('\nstop_vector()')]
cleanup=O/'cleanup.sh';cleanup.write_text('BB=/data/adb/iqoosu/busybox\nfail() { echo "$*"; exit 1; }\n'+function+'\nunmount_vector_wrapper\n',encoding='utf-8',newline='\n')
before=rt('pidof zygote64 system_server vectord zygote_next')
config=rt('cat '+CONFIG)
for src,dst in [(R/'app/src/main/assets/control.sh','/data/local/tmp/iqoosu-control-tested'),(cleanup,'/data/local/tmp/iqoosu-cleanup-tested')]:
    p=adb('push',str(src),dst);assert p.returncode==0,p.stderr
rt('sh -n /data/local/tmp/iqoosu-control-tested && sh -n /data/local/tmp/iqoosu-cleanup-tested')
original=rt('cat /data/adb/iqoosu/control.sh');(O/'control-before.sh').write_text(original,encoding='utf-8')
rt('sh /data/local/tmp/iqoosu-cleanup-tested')
remaining=rt(r'''awk '$4 ~ /^\/adb\/modules\/zygisk_vector\/bin\/dex2oat(32|64)$/ && $5 ~ /^\/apex\/com\.android\.art\/bin\/dex2oat(32|64)$/ {print FILENAME, $0}' /proc/[0-9]*/mountinfo 2>/dev/null; true''')
assert not remaining,remaining
rt('cp -p /data/adb/iqoosu/control.sh /data/adb/iqoosu/control.sh.before-duck && cp -p /data/adb/iqoosu/control.sh /data/adb/iqoosu/control.sh.new && cat /data/local/tmp/iqoosu-control-tested > /data/adb/iqoosu/control.sh.new && mv /data/adb/iqoosu/control.sh.new /data/adb/iqoosu/control.sh')
after=rt('pidof zygote64 system_server vectord zygote_next');assert before==after,(before,after)
assert rt('cat '+CONFIG)==config
assert rt('id -u')=='0'
rt('sh /data/local/tmp/iqoosu-cleanup-tested')
data=dict(pidsBefore=before,pidsAfter=after,noWrapperMounts=True,configUnchanged=True,rootUID=0,repeatSucceeded=True,status=rt('sh /data/adb/iqoosu/compat.sh status'))
(O/'vector-cleanup-result.json').write_text(json.dumps(data,indent=2))
rt('rm -f /data/local/tmp/iqoosu-control-tested /data/local/tmp/iqoosu-cleanup-tested')
print(json.dumps(data,indent=2))
