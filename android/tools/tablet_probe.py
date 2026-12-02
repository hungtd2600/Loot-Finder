"""Development-only ADB evidence/provisioning; never required by the APK."""
import base64, hashlib, json, pathlib, re, struct, subprocess, sys, xml.etree.ElementTree as ET, zlib
sys.stdout.reconfigure(encoding='utf-8')

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / '.toolchain' / 'script-test'
OUT.mkdir(parents=True, exist_ok=True)
ADB = pathlib.Path.home() / 'AppData/Local/Android/Sdk/platform-tools/adb.exe'
SERIAL = 'R5GL623XH1W'
def adb(*args, data=None):
    return subprocess.run([str(ADB), '-s', SERIAL, *args], input=data, stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True).stdout
def private(path): return adb('exec-out', 'run-as', 'io.github.lootfinder', 'cat', path)
def prefs(name):
    return {e.attrib['name']: e.text if e.tag=='string' else e.attrib.get('value') for e in ET.fromstring(private('shared_prefs/'+name+'.xml'))}
def put_private(path, data):
    stage='/data/local/tmp/loot-script-import'
    local=OUT/'import.bin';local.write_bytes(data)
    adb('push',str(local),stage)
    adb('shell','run-as','io.github.lootfinder','cp',stage,path)
def snapshot(name):
    data=adb('exec-out','screencap','-p');(OUT/(name+'.png')).write_bytes(data)
    print(OUT/(name+'.png'))
def ui_nodes():
    adb('shell','uiautomator','dump','/sdcard/Download/loot-script-ui.xml')
    return list(ET.fromstring(adb('exec-out','cat','/sdcard/Download/loot-script-ui.xml')).iter('node'))
def tap_text(text, field=False):
    candidates=[n for n in ui_nodes() if n.get('text','').casefold()==text.casefold()
        and (not field or n.get('class')=='android.widget.EditText')]
    candidates.sort(key=lambda n:n.get('clickable')!='true')
    for n in candidates:
        x,y,r,b=map(int,re.findall(r'\d+',n.get('bounds','')))
        if r>x and b>y:
            adb('shell','input','tap',str((x+r)//2),str((y+b)//2));return
    raise RuntimeError('No visible control: '+text)
def read_png(data):
    pos=8; payload=b''
    while pos<len(data):
        n=struct.unpack_from('>I',data,pos)[0];tag=data[pos+4:pos+8];chunk=data[pos+8:pos+8+n];pos+=n+12
        if tag==b'IHDR': w,h,depth,color,_,_,interlace=struct.unpack('>IIBBBBB',chunk)
        if tag==b'IDAT':payload+=chunk
    assert depth==8 and color in (2,6) and interlace==0
    bpp=4 if color==6 else 3;raw=zlib.decompress(payload);stride=w*bpp;rows=[];prior=bytearray(stride);p=0
    for _ in range(h):
        kind=raw[p];p+=1;row=bytearray(raw[p:p+stride]);p+=stride
        for i in range(stride):
            a=row[i-bpp] if i>=bpp else 0;b=prior[i];c=prior[i-bpp] if i>=bpp else 0
            if kind==1:v=a
            elif kind==2:v=b
            elif kind==3:v=(a+b)//2
            elif kind==4:
                q=a+b-c;pa,pb,pc=abs(q-a),abs(q-b),abs(q-c);v=a if pa<=pb and pa<=pc else b if pb<=pc else c
            else:v=0
            row[i]=(row[i]+v)&255
        rows.append(row);prior=row
    return w,h,bpp,rows
def signature(path, rect):
    data=path.read_bytes();w,h,bpp,rows=read_png(data);x,y,r,b=rect;out=[]
    for gy in range(12):
        for gx in range(24):
            sums=[0,0,0]
            for dy in (1,3,5,7):
                for dx in (1,3,5,7):
                    xx=x+(8*gx+dx)*(r-x)//192;yy=y+(8*gy+dy)*(b-y)//96
                    for i in range(3):sums[i]+=rows[yy][xx*bpp+i]
            out.extend(v//16 for v in sums)
    return base64.b64encode(bytes(out)).decode()
def dataset():
    id=private('files/active-dataset').decode().strip()
    return id,json.loads(private('files/datasets/'+id+'/data.json'))

if __name__=='__main__':
    action=sys.argv[1]
    if action=='snapshot':snapshot(sys.argv[2])
    elif action=='tap':tap_text(sys.argv[2])
    elif action=='inspect':
        id,data=dataset();print('dataset',id)
        print(json.dumps(data['sections']['profiles'],ensure_ascii=False))
        print(json.dumps(data['sections']['runs'],ensure_ascii=False))
    elif action=='backup':
        with (OUT/'before-script.tar').open('wb') as output:
            subprocess.run([str(ADB),'-s',SERIAL,'exec-out','run-as','io.github.lootfinder','tar','-cf','-','files','shared_prefs'],stdout=output,check=True)
    elif action=='delay-gesture':put_private('files/gesture-delay.once',b'15000')
    elif action=='replay-popup':
        _,data=dataset();rows=json.loads(data['sections']['popups']['2304x1440'])
        a=next(a for a in rows if a['key']=='POPUP_WELCOME')
        put_private('files/popup-replay.request',json.dumps({'image':a['region'].split(':')[0],'x':a['point'][0],'y':a['point'][1]}).encode())
    else:raise SystemExit('Supported: snapshot, tap, inspect, backup, replay-popup, delay-gesture')
