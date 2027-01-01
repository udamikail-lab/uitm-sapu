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
jobid=None
try:
 email='codex'+uuid.uuid4().hex+'@student.uitm.edu.my';password=uuid.uuid4().hex+'Aa1'
 a=post('https://identitytoolkit.googleapis.com/v1/projects/'+p+'/accounts?key='+key,{'email':email,'password':password,'emailVerified':True,'displayName':'Test Student'});uid=a['localId']

 rooturl='https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/'
 def put(path,fields):
  req=urllib.request.Request(rooturl+path,data=json.dumps({'fields':fields}).encode(),headers=h,method='PATCH')
  return json.load(urllib.request.urlopen(req))
 def st(x):return {'stringValue':x}
 profile={'name':st('Test Student'),'role':st('Student'),'online':{'booleanValue':True},'campus':st('Tapah'),'faculty':st('Computing'),'vehicle':st('Test car'),'plate':st('TEST123'),'photo':st('test')}
 put('users/'+uid,profile)
 jobid='codex-nav-'+uuid.uuid4().hex
 fields={'type':st('ride'),'ownerId':st('test-owner'),'ownerCampus':st('Tapah'),'ownerName':st('Test passenger'),'pickup':st('Pickup test'),'destination':st('Destination test'),'item':st(''),'quantity':{'integerValue':'0'},'passengers':{'integerValue':'1'},'fare':{'integerValue':'500'},'status':st('OPEN'),'driverId':st(''),'participants':{'arrayValue':{'values':[st('test-owner')]}},'pickupPoint':{'geoPointValue':{'latitude':4.1976,'longitude':101.2627}},'destinationPoint':{'geoPointValue':{'latitude':4.203,'longitude':101.259}}}
 put('jobs/'+jobid,fields)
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
 tap(node(root,'Driver jobs'));root=wait('Open pickup in maps')
 assert node(root,'Open drop-off in maps') is not None
 tap(node(root,'Pickup test'))
 time.sleep(3)
 activity=run('shell','dumpsys','activity','activities')
 if 'com.google.android.apps.maps' not in activity: raise RuntimeError('Maps did not open for pickup')
 print('Pickup opens Google Maps on emulator')
 for _ in range(4):
  run('shell','input','keyevent','4');root=state()
  if node(root,'Open drop-off in maps') is not None:break
 if node(root,'Open drop-off in maps') is None:raise RuntimeError('Could not return to job offer')
 tap(node(root,'Destination test'));time.sleep(3)
 activity=run('shell','dumpsys','activity','activities')
 if 'com.google.android.apps.maps' not in activity: raise RuntimeError('Maps did not open for drop-off')
 print('Unaccepted pickup and drop-off addresses open Google Maps')
 for _ in range(4):
  run('shell','input','keyevent','4');root=state()
  if node(root,'Accept job') is not None:break
 if node(root,'Accept job') is None:
  run('shell','input','swipe','500','2000','500','650','300');root=state()
 if node(root,'Accept job') is None:raise RuntimeError('Could not return to offer')
 tap(node(root,'Accept job'));root=wait('Messages')
 run('shell','screencap','-p','/sdcard/sapu-list-check.png');run('pull','/sdcard/sapu-list-check.png',os.path.join(os.environ['TEMP'],'sapu-list-check.png'))
 root=wait('Pickup test → Destination test');tap(node(root,'Pickup test → Destination test'))
 root=wait('Ride chat');assert node(root,'Write a message') is not None and node(root,'Send') is not None
 run('shell','screencap','-p','/sdcard/sapu-chat-check.png');run('pull','/sdcard/sapu-chat-check.png',os.path.join(os.environ['TEMP'],'sapu-chat-check.png'))
 tap(node(root,'Write a message'));run('shell','input','text','Hello%stest');run('shell','input','keyevent','4')
 root=state();tap(node(root,'Send'));root=wait('Hello test')
 print('Chat composer sends and shows message on emulator')
 run('shell','input','keyevent','4')

finally:
 if jobid:
  try:
   collection='https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/jobs/'+jobid+'/messages'
   payload=json.load(urllib.request.urlopen(urllib.request.Request(collection,headers=h)))
   for document in payload.get('documents',[]):
    urllib.request.urlopen(urllib.request.Request('https://firestore.googleapis.com/v1/'+document['name'],headers=h,method='DELETE'))
  except urllib.error.HTTPError:pass
  try:urllib.request.urlopen(urllib.request.Request('https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/jobs/'+jobid,headers=h,method='DELETE'))
  except urllib.error.HTTPError:pass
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
