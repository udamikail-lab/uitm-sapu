import os,subprocess,json,urllib.request,urllib.error,uuid,time,xml.etree.ElementTree as ET,re,sys
os.environ['CLOUDSDK_CONFIG']=os.path.join(os.environ['LOCALAPPDATA'],'UiTMSapu','gcloud');p='project-902f6557-8d22-4197-aa6';auth=subprocess.check_output(['gcloud.cmd','auth','print-access-token'],text=True).strip();key=json.load(open('app/google-services.json',encoding='utf8'))['client'][0]['api_key'][0]['current_key'];adb=os.path.join(os.environ['LOCALAPPDATA'],'Android','Sdk','platform-tools','adb.exe')
h={'Authorization':'Bearer '+auth,'Content-Type':'application/json','X-Goog-User-Project':p,'X-Android-Package':'com.uitmsapu.app','X-Android-Cert':'C49C145A7C31921BAB4B8968047D30531230CBC2'}
def post(url,data):return json.load(urllib.request.urlopen(urllib.request.Request(url,data=json.dumps(data).encode(),headers=h),timeout=30))
def run(*a):return subprocess.check_output([adb,*a],text=True,stderr=subprocess.DEVNULL)
def state():
 for attempt in range(3):
  try:
   run('shell','uiautomator','dump','/sdcard/sapu-test.xml');return ET.fromstring(run('shell','cat','/sdcard/sapu-test.xml'))
  except subprocess.CalledProcessError:
   if attempt==2:raise
   time.sleep(1)
def node(root,text):return next((e for e in root.iter('node') if (e.get('text') or '').casefold()==text.casefold() or (e.get('hint') or '').casefold()==text.casefold()),None)
def nodes(root,text):return [e for e in root.iter('node') if (e.get('text') or '').casefold()==text.casefold() or (e.get('hint') or '').casefold()==text.casefold()]
def top(e):return int(re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]',e.get('bounds')).group(2))
def tap(e):
 m=re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]',e.get('bounds'));x1,y1,x2,y2=map(int,m.groups());run('shell','input','tap',str((x1+x2)//2),str((y1+y2)//2))
def wait(text):
 for _ in range(30):
  root=state();found=node(root,text)
  if found is not None:return root
  time.sleep(1)
 raise RuntimeError('Screen did not show '+text)
uid=None
jobid=None
other_campus_jobid=None
shopperid=None
shopperitempaths=[]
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
 fields={'type':st('ride'),'ownerId':st('test-owner'),'ownerCampus':st('Tapah'),'ownerName':st('Test passenger'),'pickup':st('Dengkil pickup'),'destination':st('Dengkil, Selangor'),'item':st(''),'quantity':{'integerValue':'0'},'passengers':{'integerValue':'1'},'fare':{'integerValue':'500'},'status':st('OPEN'),'driverId':st(''),'participants':{'arrayValue':{'values':[st('test-owner')]}},'pickupPoint':{'geoPointValue':{'latitude':2.8833,'longitude':101.7054}},'destinationPoint':{'geoPointValue':{'latitude':2.8833,'longitude':101.7054}}}
 put('jobs/'+jobid,fields)
 other_campus_jobid='codex-other-campus-'+uuid.uuid4().hex
 other_campus_fields=dict(fields);other_campus_fields['ownerCampus']=st('Shah Alam');other_campus_fields['pickup']=st('Other campus pickup')
 put('jobs/'+other_campus_jobid,other_campus_fields)
 shopperid='codex-price-'+uuid.uuid4().hex
 shopperfields={'type':st('shopper'),'ownerId':st('test-owner'),'ownerCampus':st('Tapah'),'ownerName':st('Test passenger'),'pickup':st('Campus shop'),'destination':st('Hostel'),'item':st('Tea × 2, Bread × 1'),'quantity':{'integerValue':'3'},'itemCount':{'integerValue':'2'},'itemsTotalSen':{'integerValue':'-1'},'passengers':{'integerValue':'0'},'fare':{'integerValue':'500'},'status':st('ACCEPTED'),'driverId':st(uid),'driverName':st('Test Student'),'driverVehicleType':st('car'),'requiredVehicle':st('car'),'participants':{'arrayValue':{'values':[st('test-owner'),st(uid)]}}}
 put('jobs/'+shopperid,shopperfields)
 for position,name,quantity in [(0,'Tea',2),(1,'Bread',1)]:
  itempath='jobs/'+shopperid+'/items/item_'+str(position);shopperitempaths.append(itempath)
  put(itempath,{'name':st(name),'quantity':{'integerValue':str(quantity)},'position':{'integerValue':str(position)}})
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
 assert top(node(root,'Hi, Test.')) > top(node(root,'AROUND CAMPUS'))
 assert top(node(root,'Home')) > top(node(root,'Personal shopper'))
 assert top(node(root,'Driver jobs')) > top(node(root,'Book a ride'))
 assert len(nodes(root,'Profile')) == 1
 print('Home greeting, two-option menu placement and top-right profile passed')
 run('shell','am','force-stop','com.uitmsapu.app');run('shell','am','start','-n','com.uitmsapu.app/.MainActivity');root=wait('What do you need?');print('Session restored after app restart')
 run('shell','input','swipe','800','2100','800','1100','300');root=state()
 tap(node(root,'Driver jobs'));root=wait('Available Job')
 root=wait('Dengkil pickup')
 if node(state(),'Other campus pickup') is not None:raise RuntimeError('Available jobs displayed a request from another campus')
 print('Tapah driver sees the Dengkil job and the other-campus job stays hidden')
 if '--campus-only' in sys.argv: raise SystemExit(0)
 for tab in ['Accepted Job','Available Job','Completed Job']:
  if node(root,tab) is None:raise RuntimeError('Missing driver job category: '+tab)
 tap(node(root,'Accepted Job'));root=wait('Accepted Job')
 if node(root,'Home') is not None:raise RuntimeError('Home navigation is duplicated on Driver jobs')
 for _ in range(10):
  root=state()
  if node(root,'Enter total item cost') is not None:break
  run('shell','input','swipe','800','2050','800','760','300');time.sleep(0.5)
 if node(root,'Enter total item cost') is None:raise RuntimeError('Accepted shopper order or separate item total action is missing')
 tap(node(root,'Enter total item cost'));root=wait('Total item cost (RM)')
 tap(node(root,'Total item cost (RM)'));run('shell','input','text','12.50');run('shell','input','keyevent','4')
 root=wait('Save total');tap(node(root,'Save total'));root=wait('Update total item cost')
 price_doc=json.load(urllib.request.urlopen(urllib.request.Request(rooturl+'jobs/'+shopperid,headers=h),timeout=30))
 if int(price_doc['fields']['itemsTotalSen']['integerValue']) != 1250:raise RuntimeError('Driver total did not save as 1250 sen')
 print('Driver can save the combined item total separately from the job fee')

finally:
 for path in reversed(shopperitempaths):
  try:urllib.request.urlopen(urllib.request.Request(rooturl+path,headers=h,method='DELETE'))
  except urllib.error.HTTPError:pass
 if shopperid:
  try:urllib.request.urlopen(urllib.request.Request(rooturl+'jobs/'+shopperid,headers=h,method='DELETE'))
  except urllib.error.HTTPError:pass
 if jobid:
  try:urllib.request.urlopen(urllib.request.Request('https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/jobs/'+jobid,headers=h,method='DELETE'))
  except urllib.error.HTTPError:pass
 if other_campus_jobid:
  try:urllib.request.urlopen(urllib.request.Request('https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/jobs/'+other_campus_jobid,headers=h,method='DELETE'))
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
