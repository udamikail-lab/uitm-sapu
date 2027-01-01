import os,subprocess,json,urllib.request,urllib.error,uuid,time,xml.etree.ElementTree as ET,re
os.environ['CLOUDSDK_CONFIG']=os.path.join(os.environ['LOCALAPPDATA'],'UiTMSapu','gcloud');p='project-902f6557-8d22-4197-aa6';auth=subprocess.check_output(['gcloud.cmd','auth','print-access-token'],text=True).strip();key=json.load(open('app/google-services.json',encoding='utf8'))['client'][0]['api_key'][0]['current_key'];adb=os.path.join(os.environ['LOCALAPPDATA'],'Android','Sdk','platform-tools','adb.exe')
h={'Authorization':'Bearer '+auth,'Content-Type':'application/json','X-Goog-User-Project':p,'X-Android-Package':'com.uitmsapu.app','X-Android-Cert':'C49C145A7C31921BAB4B8968047D30531230CBC2'}
def post(url,data):return json.load(urllib.request.urlopen(urllib.request.Request(url,data=json.dumps(data).encode(),headers=h),timeout=30))
def run(*a):return subprocess.check_output([adb,*a],text=True,encoding='utf8',stderr=subprocess.DEVNULL)
def state():
 last=None
 for _ in range(4):
  try:
   run('shell','uiautomator','dump','/sdcard/sapu-test.xml');return ET.fromstring(run('shell','cat','/sdcard/sapu-test.xml'))
  except Exception as error: last=error;time.sleep(.7)
 raise last
def node(root,text):return next((e for e in root.iter('node') if e.get('text')==text or e.get('hint')==text),None)
def card_action(root,label,action):
 nodes=list(root.iter('node'));parents={child:parent for parent in nodes for child in parent}
 target=next((e for e in nodes if e.get('text')==label),None)
 while target is not None:
  candidate=next((e for e in target.iter('node') if e.get('text')==action),None)
  if candidate is not None:return candidate
  target=parents.get(target)
 return None
def tap(e):
 if e is None: raise RuntimeError('Could not find control on emulator screen: '+str([x.get('text') for x in state().iter('node') if x.get('text')]))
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
 jobid='codex-track-'+uuid.uuid4().hex
 pickup_label='Pickup-'+uuid.uuid4().hex[:8]
 destination_label='Dropoff-'+uuid.uuid4().hex[:8]
 fields={'type':st('ride'),'ownerId':st('test-owner'),'ownerCampus':st('Tapah'),'ownerName':st('Test passenger'),'pickup':st(pickup_label),'destination':st(destination_label),'item':st(''),'quantity':{'integerValue':'0'},'passengers':{'integerValue':'1'},'fare':{'integerValue':'500'},'status':st('OPEN'),'driverId':st(''),'participants':{'arrayValue':{'values':[st('test-owner')]}},'pickupPoint':{'geoPointValue':{'latitude':4.1976,'longitude':101.2627}},'destinationPoint':{'geoPointValue':{'latitude':4.203,'longitude':101.259}}}
 put('jobs/'+jobid,fields)
 job_url='https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/jobs/'+jobid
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
 run('shell','pm','grant','com.uitmsapu.app','android.permission.ACCESS_FINE_LOCATION')
 run('shell','pm','grant','com.uitmsapu.app','android.permission.ACCESS_COARSE_LOCATION')
 tap(node(root,'Driver jobs'));root=wait('Available Job')
 for tab in ['Accepted Job','Available Job','Completed Job']:
  if node(root,tab) is None:raise RuntimeError('Missing driver job category: '+tab)
 tap(node(root,'Available Job'))
 for _ in range(5):
  if card_action(root,pickup_label,'Accept job') is not None: break
  run('shell','input','swipe','500','2000','500','650','300');root=state()
 accept=card_action(root,pickup_label,'Accept job')
 if accept is None: raise RuntimeError('Test job offer was not found')
 tap(accept);root=wait('Messages')
 accepted_data=json.load(urllib.request.urlopen(urllib.request.Request(job_url,headers=h)))
 if accepted_data.get('fields',{}).get('status',{}).get('stringValue')!='ACCEPTED':raise RuntimeError('Accept action did not persist ACCEPTED status')
 back=next((e for e in root.iter('node') if (e.get('text') or '').startswith('‹')),None)
 if back is None:raise RuntimeError('Messages screen back control not found')
 tap(back);root=wait('What do you need?')
 tap(node(root,'Driver jobs'));root=wait('Available Job');tap(node(root,'Accepted Job'))
 start=None
 for attempt in range(15):
  time.sleep(.5);root=state();start=card_action(root,pickup_label,'Start trip')
  if start is not None:break
  if attempt % 2 == 1:run('shell','input','swipe','500','2000','500','650','300')
 if start is None:
  accepted_data=json.load(urllib.request.urlopen(urllib.request.Request(job_url,headers=h)))
  labels=[e.get('text') for e in root.iter('node') if e.get('text')]
  raise RuntimeError('Start trip button not found; job status='+accepted_data.get('fields',{}).get('status',{}).get('stringValue','missing')+'; visible labels='+str(labels))
 print('Tapping test job Start trip control:',start.attrib,flush=True)
 run('logcat','-c');tap(start)
 job_status=''
 for _ in range(20):
  root=state()
  job_data=json.load(urllib.request.urlopen(urllib.request.Request(job_url,headers=h)))
  job_status=job_data.get('fields',{}).get('status',{}).get('stringValue','')
  if job_status=='EN_ROUTE': break
  time.sleep(1)
 if job_status!='EN_ROUTE':
  labels=[e.get('text') for e in root.iter('node') if e.get('text')]
  run('shell','screencap','-p','/sdcard/sapu-tracking-failure.png')
  run('pull','/sdcard/sapu-tracking-failure.png',os.path.join(os.environ['TEMP'],'sapu-tracking-failure.png'))
  logs=run('logcat','-d','-s','SapuTrip:I','SapuTrip:W','SapuTrip:E','SapuTracking:I','SapuTracking:W','SapuTracking:E')
  raise RuntimeError('Test job did not enter active trip state; status='+job_status+'; screen='+str(labels)+'; tracking logs='+logs[-2500:])
 assert node(root,'Resume sharing location') is None
 print('Driver started trip and no resume choice is shown',flush=True)
 run('emu','geo','fix','101.2627','4.1976');run('shell','input','keyevent','3')
 location='https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/jobs/'+jobid+'/tracking/current'
 found=False
 for _ in range(15):
  run('emu','geo','fix','101.2627','4.1976');time.sleep(2)
  try:
   doc=json.load(urllib.request.urlopen(urllib.request.Request(location,headers=h)));found='point' in doc.get('fields',{})
   if found:break
  except urllib.error.HTTPError:pass
 if not found:raise RuntimeError('No background location was written')
 first=json.load(urllib.request.urlopen(urllib.request.Request(location,headers=h)))['fields']['point']['geoPointValue']
 moved=False
 for _ in range(20):
  run('emu','geo','fix','101.2660','4.1988');time.sleep(1)
  updated=json.load(urllib.request.urlopen(urllib.request.Request(location,headers=h)))['fields']['point']['geoPointValue']
  if abs(updated['longitude']-first['longitude'])>0.00005 or abs(updated['latitude']-first['latitude'])>0.00005: moved=True;break
 if not moved:raise RuntimeError('GPS movement did not update the live point')
 print('Live location updated after movement without a timer button',flush=True)
 service=run('shell','dumpsys','activity','services','com.uitmsapu.app')
 if 'DriverTrackingService' not in service or 'isForeground=true' not in service: raise RuntimeError('Location foreground service not active')
 print('Background Android location and foreground service observed',flush=True)
 run('shell','am','start','-n','com.uitmsapu.app/.MainActivity');root=state()
 for _ in range(5):
  if node(root,'Driver jobs') is not None:break
  run('shell','input','keyevent','4');root=state()
 if node(root,'Driver jobs') is not None:
  tap(node(root,'Driver jobs'));root=wait('Available Job');tap(node(root,'Accepted Job'))
 for action in ['Arrived at pickup','Passenger picked up','Arrived at destination','Complete job']:
  for _ in range(8):
   root=state()
   if node(root,action) is not None:break
   run('shell','input','swipe','500','2000','500','650','300');time.sleep(1)
  if node(root,action) is None:raise RuntimeError('Missing status action '+action)
  tap(node(root,action));time.sleep(3)
 print('Driver completed all Android job states',flush=True)
 tap(node(root,'Completed Job'))
 for _ in range(15):
  root=state()
  if node(root,pickup_label) is not None:break
  time.sleep(1)
 if node(root,pickup_label) is None:raise RuntimeError('Finished job did not appear under Completed Job')
 tap(node(root,'Accepted Job'));root=state()
 if node(root,pickup_label) is not None:raise RuntimeError('Finished job remained under Accepted Job')
 print('Completed job moved out of Accepted Job into Completed Job',flush=True)
 try:
  urllib.request.urlopen(urllib.request.Request(location,headers=h));raise RuntimeError('Location still exists after completion')
 except urllib.error.HTTPError as error:
  if error.code!=404:raise
 print('Driver location removed after completion',flush=True)

finally:
 if jobid:
  try: urllib.request.urlopen(urllib.request.Request('https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/jobs/'+jobid+'/tracking/current',headers=h,method='DELETE'))
  except urllib.error.HTTPError: pass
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
