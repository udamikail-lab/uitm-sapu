import os,subprocess,json,urllib.request,urllib.error,uuid,time,xml.etree.ElementTree as ET,re
os.environ['CLOUDSDK_CONFIG']=os.path.join(os.environ['LOCALAPPDATA'],'UiTMSapu','gcloud');p='project-902f6557-8d22-4197-aa6';auth=subprocess.check_output(['gcloud.cmd','auth','print-access-token'],text=True).strip();key=json.load(open('app/google-services.json',encoding='utf8'))['client'][0]['api_key'][0]['current_key'];adb=os.path.join(os.environ['LOCALAPPDATA'],'Android','Sdk','platform-tools','adb.exe')
h={'Authorization':'Bearer '+auth,'Content-Type':'application/json','X-Goog-User-Project':p,'X-Android-Package':'com.uitmsapu.app','X-Android-Cert':'C49C145A7C31921BAB4B8968047D30531230CBC2'}
def post(url,data):return json.load(urllib.request.urlopen(urllib.request.Request(url,data=json.dumps(data).encode(),headers=h),timeout=30))
def run(*a):return subprocess.check_output([adb,*a],text=True,encoding='utf8',stderr=subprocess.DEVNULL)
def state():
 run('shell','uiautomator','dump','/sdcard/sapu-test.xml');return ET.fromstring(run('shell','cat','/sdcard/sapu-test.xml'))
def node(root,text):return next((e for e in root.iter('node') if e.get('text')==text or e.get('hint')==text),None)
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

 rooturl='https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/'
 def st(x):return {'stringValue':x}
 fields={'name':st('Test Student'),'role':st('Student'),'online':{'booleanValue':False},'campus':st('Tapah'),'faculty':st('Computing, Informatics and Mathematics'),'vehicle':st('Test vehicle'),'plate':st('TEST1'),'vehicleType':st('car'),'photo':st('')}
 req=urllib.request.Request(rooturl+'users/'+uid,data=json.dumps({'fields':fields}).encode(),headers=h,method='PATCH');urllib.request.urlopen(req)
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
 root=state();tap(node(root,'Sign in'));root=wait('What do you need?');print('Student sign-in on emulator passed')
 run('shell','am','force-stop','com.uitmsapu.app');run('shell','am','start','-n','com.uitmsapu.app/.MainActivity');root=wait('What do you need?');print('Session restored after app restart')
 tap(node(root,'Profile'));root=wait('Account and availability')
 for _ in range(5):
  root=state()
  if node(root,'Choose profile photo') is not None:break
  run('shell','input','swipe','500','1900','500','650','300')
 if node(root,'Choose profile photo') is None:raise RuntimeError('Profile picker control missing')
 tap(node(root,'Choose profile photo'))
 for _ in range(15):
  root=state();photos=[e for e in root.iter('node') if (e.get('content-desc') or '').startswith('Photo taken on')]
  if photos:break
  time.sleep(1)
 if not photos:raise RuntimeError('Photo picker empty')
 tap(photos[0]);root=wait('Done');tap(node(root,'Done'))
 root=wait('Face photo added.')
 for _ in range(5):
  if node(root,'Save profile') is not None:break
  run('shell','input','swipe','500','1900','500','650','300');root=state()
 if node(root,'Save profile') is None:raise RuntimeError('Save profile missing')
 tap(node(root,'Save profile'))
 for _ in range(12):
  time.sleep(1);req=urllib.request.Request(rooturl+'users/'+uid,headers=h)
  data=json.load(urllib.request.urlopen(req))['fields']
  if len(data.get('photo',{}).get('stringValue',''))>100:break
 else:raise RuntimeError('Profile photo was not saved')
 print('Gallery profile photo saved to participant profile')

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
