set -eu
adb install -g --no-incremental app.apk
adb shell am start -W -n ua.entaytion.entinygram/org.telegram.messenger.DefaultIcon
python3 -u <<'PY'
import subprocess as sp,re,time,xml.etree.ElementTree as ET,secrets
def shell(*a):
 return sp.check_output(['adb','shell',*map(str,a)],timeout=25)
def screen(wait=2):
 time.sleep(wait)
 for _ in range(4):
  try:
   shell('uiautomator','dump','/sdcard/page.xml')
   root=ET.fromstring(shell('cat','/sdcard/page.xml'))
   break
  except Exception:time.sleep(1)
 else:raise RuntimeError('dump')
 global nodes
 nodes=[]
 for n in root.iter('node'):
  d=n.attrib
  x,y,r,b=map(int,re.findall(r'\d+',d['bounds']))
  label=(d['text'] or d['content-desc']).strip()
  nodes.append((label,(x+r)//2,(y+b)//2,d['class'],d['checked']))
 print('PROBE',[(re.sub(r'\d','*',s)[:36],x,y,c.split('.')[-1],v) for s,x,y,c,v in nodes if s or 'EditText' in c][-20:] if not private else [s for s,*_ in nodes if re.fullmatch('(?i)gift market|send a gift|settings|.*test server.*|.*phone number.*|.*your name.*|invalid country code|enter code|.*code via.*|.*sent.*code.*|.*phone.*invalid.*|.*too many.*|.*network.*|.*banned.*|.*error.*|.*password.*|.*terms of service.*|.*Telegram.*|.*Next.*|.*continue.*|.*confirm.*|.*profile.*|.*contacts.*|.*chats.*|.*allow.*|.*messages.*|.*start messaging.*|.*log in.*|.*wrong.*|.*connecting.*|.*updating.*|.*register.*|.*sign up.*|.*agree.*',s) and not re.search(r'\d',s)])
def find(p):
 return next((n for n in nodes if re.search(p,n[0],re.I)),None)
def tap(n):
 assert n
 shell('input','tap',n[1],n[2])
def click(p):tap(find(p))
private=False
screen(6)
if find('start messaging|start chatting'):
 click('start messaging|start chatting')
 screen()
for _ in range(7):
 if find("don.t allow|deny|not now|continue|while using"):click("don.t allow|deny|not now|continue|while using");screen()
 else:break

assert find("test backend")
backend=find("test backend")
if backend[4]!='true':tap(backend)
screen()
assert find('test backend')[4]=='true'
edits=[n for n in nodes if 'EditText' in n[3]]
assert len(edits)>=2
private=True
tap(edits[0])
shell('input','keyevent','KEYCODE_MOVE_END',*(['KEYCODE_DEL']*5))
shell('input','text','999')
time.sleep(1)
tap(edits[1])
shell('input','text','662%04d'%secrets.randbelow(10000))
def nextpage():
 if find('^next$|^done$'):click('^next$|^done$')
 else:shell('input','keyevent',66)
nextpage()
screen()
for _ in range(7):
 n=find('^yes$|^correct$|^continue$|^allow$|^ok$|^confirm$')
 if not n:break
 tap(n);screen(4)
screen(7)
if not find('invalid country') and (find('code|sms|enter the|check your') or len([n for n in nodes if 'EditText' in n[3]])>=4):
 shell('input','text','22222')
 screen(9)
if find('your name|first name'):
 shell('input','text','VisualTest')
 nextpage()
 screen(5)
for _ in range(5):
 if find("don.t allow|deny|not now|continue|while using|^skip$"):click("don.t allow|deny|not now|continue|while using|^skip$");screen()
 else:break

def scroll(p):
 for i in range(7):
  if find(p):return find(p)
  shell('input','swipe',width//2,int(height*.78),width//2,int(height*.32),450)
  screen(1)
width,height=map(int,re.findall(rb'\d+',shell('wm','size'))[-2:])
if not find('^settings$') and find('navigation menu|open menu'):click('navigation menu|open menu');screen()
if find('^settings$'):click('^settings$');screen()
def market(expected,phase):
 send=scroll('send a gift')
 assert send, 'no adjacent row'
 gift=find('gift market')
 print('PROBE',phase,'visible',bool(gift),'send',bool(send))
 assert bool(gift)==expected
 assert 'ua.entaytion.entinygram' in shell('dumpsys','window').decode()
 if gift or not expected:
  import io,base64
  from PIL import Image
  im=Image.open(io.BytesIO(sp.check_output(['adb','exec-out','screencap','-p'])))
  y=send[2]
  out=io.BytesIO()
  im.crop((0,max(0,y-76),width,y+21)).convert('RGB').save(out,'JPEG',quality=78)
  print('ROWIMG',base64.b64encode(out.getvalue()).decode())
market(True,'before')
for label,visible in [('hidden',False),('restored',True)]:
 shell('am','start','-a','android.intent.action.VIEW','-d','tg://entinySettings/profile-settings-rows-order','ua.entaytion.entinygram')
 screen(3)
 row=scroll('gift market')
 assert row
 shell('input','tap',width-35,row[2])
 screen()
 shell('input','keyevent',4)
 screen()
 market(visible,label)
PY