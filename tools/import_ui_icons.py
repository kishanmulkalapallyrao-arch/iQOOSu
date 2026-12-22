"""Import pinned Lucide SVG geometry as Android VectorDrawable assets."""
from pathlib import Path
from urllib.request import urlopen
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor

ROOT = Path(__file__).resolve().parents[1]
BASE = 'https://raw.githubusercontent.com/lucide-icons/lucide/0.468.0/'
ICONS = {'root': 'square-terminal', 'certificate': 'file-badge',
         'repair': 'wrench', 'edit': 'square-pen', 'settings': 'settings',
         'tools': 'panels-top-left', 'power': 'power', 'refresh': 'rotate-cw',
         'home': 'house', 'layers': 'layers', 'phone': 'smartphone',
         'shield': 'shield', 'chip': 'cpu', 'filter': 'list-filter',
         'terminal': 'square-terminal', 'fingerprint': 'fingerprint', 'info': 'info',
         'back': 'arrow-left', 'run': 'play', 'stop': 'square',
         'history': 'history', 'more': 'ellipsis-vertical'}

def path_for(node):
    a = node.attrib
    kind = node.tag.split('}')[-1]
    if kind == 'path': return a['d']
    if kind == 'line': return f"M{a['x1']},{a['y1']} L{a['x2']},{a['y2']}"
    if kind in ('polyline', 'polygon'):
        return 'M' + a['points'] + (' Z' if kind == 'polygon' else '')
    if kind == 'circle':
        x,y,r = (float(a[k]) for k in ('cx','cy','r'))
        return f'M{x-r},{y} a{r},{r} 0 1,0 {r*2},0 a{r},{r} 0 1,0 {-r*2},0'
    if kind == 'rect':
        x,y,w,h = (float(a.get(k,0)) for k in ('x','y','width','height'))
        r = float(a.get('rx',0))
        return (f'M{x+r},{y} H{x+w-r} Q{x+w},{y} {x+w},{y+r} V{y+h-r} '
                f'Q{x+w},{y+h} {x+w-r},{y+h} H{x+r} Q{x},{y+h} {x},{y+h-r} '
                f'V{y+r} Q{x},{y} {x+r},{y} Z')
    raise ValueError(kind)

def vector(paths):
    head = '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n'
    return head + ''.join('    <path android:fillColor="@android:color/transparent" android:strokeColor="#FFFFFFFF" android:strokeWidth="1.8" android:strokeLineCap="round" android:strokeLineJoin="round" android:pathData="'+p+'"/>\n' for p in paths) + '</vector>\n'

def fetch(item):
    kind, name = item
    data = urlopen(BASE+'icons/'+name+'.svg', timeout=30).read()
    (ROOT/'vendor/ui-icons'/f'{kind}.svg').write_bytes(data)
    paths = [path_for(n) for n in ET.fromstring(data)]
    (ROOT/'app/src/main/res/drawable'/f'ic_ui_{kind}.xml').write_text(vector(paths))

if __name__ == '__main__':
    (ROOT/'vendor/ui-icons').mkdir(exist_ok=True)
    with ThreadPoolExecutor(max_workers=6) as pool: list(pool.map(fetch, ICONS.items()))
    shield = [path_for(n) for n in ET.parse(ROOT/'vendor/ui-icons/shield.svg').getroot()]
    for mode, letter in {'e':'M14,8 H10 V16 H14 M10,12 H13', 'p':'M10,16 V8 H12.5 Q15,8 15,10.5 Q15,13 12.5,13 H10', 'unknown':'M10,9 Q10,7 12,7 Q15,7 15,10 Q15,11 12,12 V13 M12,16 h0.01'}.items():
        (ROOT/'app/src/main/res/drawable'/f'ic_ui_selinux_{mode}.xml').write_text(vector(shield+[letter]))
    license_text = urlopen(BASE+'LICENSE', timeout=30).read()
    (ROOT/'app/src/main/assets/licenses/Lucide-LICENSE.txt').write_bytes(license_text)
    print('Imported', len(ICONS)+3, 'vector icons from Lucide 0.468.0')
