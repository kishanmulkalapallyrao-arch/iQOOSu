"""ADB UI helpers. Only invokes visible UI controls; no exported root command endpoint."""
import pathlib, re, subprocess, sys, time, xml.etree.ElementTree as ET
sys.stdout.reconfigure(encoding='utf-8')
ROOT=pathlib.Path(__file__).resolve().parent
OUT=ROOT/'build/evidence';OUT.mkdir(parents=True,exist_ok=True)
def adb(*args):
    return subprocess.check_output(['adb',*args],timeout=30).decode(errors='replace').strip()
def dump():
    adb('shell','uiautomator','dump','/sdcard/iqoosu-ui.xml')
    xml=adb('shell','cat','/sdcard/iqoosu-ui.xml')
    (OUT/'latest-ui.xml').write_text(xml,encoding='utf-8')
    return ET.fromstring(xml)
def tap(label):
    tree=dump()
    for n in tree.iter('node'):
        a=n.attrib
        if label in (a.get('text'),a.get('content-desc')) and a.get('enabled')=='true':
            x1,y1,x2,y2=map(int,re.findall(r'\d+',a['bounds']))
            print('TAP',label,a['bounds']);adb('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2));return
    raise AssertionError('No enabled clickable control: '+label)
def texts():
    for n in dump().iter('node'):
        a=n.attrib
        if a.get('text') or a.get('content-desc'): print(a.get('text') or '['+a['content-desc']+']',a['bounds'],a.get('enabled'))
def shot(name):
    time.sleep(1) # Let activity/dialog transitions settle before recording evidence.
    (OUT/(name+'.png')).write_bytes(subprocess.check_output(['adb','exec-out','screencap','-p']))
    print(OUT/(name+'.png'))
if __name__=='__main__':
    mode=sys.argv[1]
    if mode=='tap':tap(sys.argv[2])
    elif mode=='text':texts()
    elif mode=='shot':shot(sys.argv[2])
    elif mode=='status':print(adb('shell',"sux -c '/data/adb/iqoosu/runner foreground /dev/null /system/bin/sh /data/adb/iqoosu/control.sh status'"))
