import os,subprocess,json,urllib.request,urllib.error,uuid,time,xml.etree.ElementTree as ET,re

os.environ['CLOUDSDK_CONFIG']=os.path.join(os.environ['LOCALAPPDATA'],'UiTMSapu','gcloud');p='project-902f6557-8d22-4197-aa6';auth=subprocess.check_output(['gcloud.cmd','auth','print-access-token'],text=True).strip();key=json.load(open('app/google-services.json',encoding='utf8'))['client'][0]['api_key'][0]['current_key'];adb=os.path.join(os.environ['LOCALAPPDATA'],'Android','Sdk','platform-tools','adb.exe')

h={'Authorization':'Bearer '+auth,'Content-Type':'application/json','X-Goog-User-Project':p,'X-Android-Package':'com.uitmsapu.app','X-Android-Cert':'C49C145A7C31921BAB4B8968047D30531230CBC2'}

def post(url,data):return json.load(urllib.request.urlopen(urllib.request.Request(url,data=json.dumps(data).encode(),headers=h),timeout=30))

def run(*a):return subprocess.check_output([adb,*a],text=True,stderr=subprocess.DEVNULL)

def state():

 run('shell','uiautomator','dump','/sdcard/sapu-test.xml');return ET.fromstring(run('shell','cat','/sdcard/sapu-test.xml'))

def node(root,text):return next((e for e in root.iter('node') if e.get('text')==text or e.get('hint')==text),None)
def nodes(root,text):return [e for e in root.iter('node') if e.get('text')==text or e.get('hint')==text or e.get('content-desc')==text]

def tap(e):

 m=re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]',e.get('bounds'));x1,y1,x2,y2=map(int,m.groups());run('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))

def wait(text):

 for _ in range(15):

  root=state();found=node(root,text)

  if found is not None:return root

  time.sleep(1)

 raise RuntimeError('Screen did not show '+text)

uid=None

try:

 email='codex'+uuid.uuid4().hex+'@student.uitm.edu.my';password=uuid.uuid4().hex+'Aa1'

 a=post('https://identitytoolkit.googleapis.com/v1/projects/'+p+'/accounts?key='+key,{'email':email,'password':password,'emailVerified':True,'displayName':'Test Student'});uid=a['localId']

 run('shell','am','force-stop','com.uitmsapu.app');run('shell','am','start','-n','com.uitmsapu.app/.MainActivity')

 root=state()

 if node(root,'Profile') is not None:

  tap(node(root,'Profile')); root=wait('Account and availability')

  for _ in range(4):

   run('shell','input','swipe','500','2000','500','650','300'); root=state()

   if node(root,'Sign out') is not None: tap(node(root,'Sign out')); break

 root=wait('Get started');tap(node(root,'Get started'));root=wait('Welcome back')

 tap(node(root,'name@student.uitm.edu.my'));run('shell','input','text',email)

 root=state();tap(node(root,'Your password'));run('shell','input','text',password);run('shell','input','keyevent','4')

 root=wait('Sign in');tap(node(root,'Sign in'));root=wait('What do you need?');print('Student sign-in on emulator passed')

 run('shell','am','force-stop','com.uitmsapu.app');run('shell','am','start','-n','com.uitmsapu.app/.MainActivity');root=wait('What do you need?');print('Session restored after app restart')

 tap(node(root,'Book a ride'));root=wait('Use my location for pickup')

 assert any(e.get('content-desc') == 'Show my current location on the map' for e in root.iter('node'))

 run('emu','geo','fix','101.2627','4.1976')

 tap(node(root,'Use my location for pickup'))

 run('emu','geo','fix','101.2627','4.1976')

 root=wait('Pickup pinned. Search or tap for destination.')

 print('Map current-location pickup placed on emulator')
 run('shell','screencap','-p','/sdcard/sapu-map-check.png');run('pull','/sdcard/sapu-map-check.png',os.path.join(os.environ['TEMP'],'sapu-map-check.png'))

 run('shell','input','keyevent','4');root=wait('What do you need?')

 tap(node(root,'Personal shopper'));root=wait('Use my location for delivery')
 assert len(nodes(root,'Item name')) == 1, 'Shopper must start with one required item row'
 tap(node(root,'+ Add another item'));root=state()
 assert len(nodes(root,'Item name')) == 2, 'Add another item did not create a second row'
 remove_buttons=nodes(root,'Remove item');assert len(remove_buttons) == 2, 'Expected one remove action for each item row'
 tap(remove_buttons[-1]);root=state()
 assert len(nodes(root,'Item name')) == 1, 'Removing an item must keep the required first row'
 print('Shopper list starts with one item, supports adding and removing extra rows')

 run('emu','geo','fix','101.2627','4.1976')

 tap(node(root,'Use my location for delivery'))

 run('emu','geo','fix','101.2627','4.1976')

 root=wait('Delivery pinned. Search or tap for shop.')

 print('Shopper current-location delivery placed on emulator')

 run('shell','input','keyevent','4')



finally:

 try:

  root=state()

  if node(root,'Sign out') is None and node(root,'Profile') is not None:

   tap(node(root,'Profile'));root=state()

  for _ in range(5):

   if node(root,'Sign out') is not None:

    tap(node(root,'Sign out'));break

   run('shell','input','swipe','500','2000','500','650','300');root=state()

 except Exception: pass

 if uid:

  # Delete only the isolated account and profile created by this test.

  try:post('https://identitytoolkit.googleapis.com/v1/projects/'+p+'/accounts:delete',{'localId':uid})

  finally:

   device=run('shell','settings','get','secure','android_id').strip()

   device_req=urllib.request.Request('https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/users/'+uid+'/devices/'+device,headers=h,method='DELETE')

   try: urllib.request.urlopen(device_req)

   except urllib.error.HTTPError: pass

   req=urllib.request.Request('https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/users/'+uid,headers=h,method='DELETE')

   try:urllib.request.urlopen(req)

   except urllib.error.HTTPError:pass

 print('Temporary emulator test identity removed')

