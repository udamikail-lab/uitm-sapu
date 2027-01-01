import os,subprocess,json,urllib.request,urllib.error,urllib.parse,uuid,base64
os.environ['CLOUDSDK_CONFIG']=os.path.join(os.environ['LOCALAPPDATA'],'UiTMSapu','gcloud');p='project-902f6557-8d22-4197-aa6';admin=subprocess.check_output(['gcloud.cmd','auth','print-access-token'],text=True).strip();key=json.load(open('app/google-services.json',encoding='utf8'))['client'][0]['api_key'][0]['current_key'];auth='https://identitytoolkit.googleapis.com/v1/';base='https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents';bucket=p+'.firebasestorage.app'
h={'Authorization':'Bearer '+admin,'Content-Type':'application/json','X-Goog-User-Project':p,'X-Android-Package':'com.uitmsapu.app','X-Android-Cert':'C49C145A7C31921BAB4B8968047D30531230CBC2'}
def call(url,data=None,headers=None,method='POST'):
 try:
  r=urllib.request.urlopen(urllib.request.Request(url,data=data,headers=headers or h,method=method),timeout=45);return r.status,r.read()
 except urllib.error.HTTPError as e:return e.code,e.read()
def obj(x):return json.dumps(x).encode()
def require(actual,expected,label):
 if actual!=expected:raise RuntimeError(f'{label}: got {actual} expected {expected}')
 print(label+': passed')
uids=[];job='codex-photo-'+uuid.uuid4().hex;path=None;msg=None
try:
 accounts=[]
 for i in range(3):
  email='codex'+uuid.uuid4().hex+'@student.uitm.edu.my';pwd=uuid.uuid4().hex+'Aa1';status,b=call(auth+'projects/'+p+'/accounts?key='+key,obj({'email':email,'password':pwd,'emailVerified':True,'displayName':'Test User'}));require(status,200,'Create isolated account');uid=json.loads(b)['localId'];uids.append(uid)
  status,b=call(auth+'accounts:signInWithPassword?key='+key,obj({'email':email,'password':pwd,'returnSecureToken':True}));require(status,200,'Sign in account');accounts.append((uid,json.loads(b)['idToken']))
 owner,driver,other=accounts
 fields={'status':{'stringValue':'ACCEPTED'},'ownerId':{'stringValue':owner[0]},'driverId':{'stringValue':driver[0]},'participants':{'arrayValue':{'values':[{'stringValue':owner[0]},{'stringValue':driver[0]}]}}}
 status,b=call(base+'/jobs/'+job,obj({'fields':fields}),method='PATCH');require(status,200,'Create test conversation')
 msg=uuid.uuid4().hex;path='jobs/'+job+'/images/'+driver[0]+'/'+msg
 upload='https://firebasestorage.googleapis.com/v0/b/'+bucket+'/o?uploadType=media&name='+urllib.parse.quote(path,safe='')
 reader='https://firebasestorage.googleapis.com/v0/b/'+bucket+'/o/'+urllib.parse.quote(path,safe='')+'?alt=media'
 # Minimal JPEG marker stream is sufficient to test backend metadata and byte delivery.
 image=bytes.fromhex('ffd8ffd9')
 def headers(token,ctype=None):
  values={'Authorization':'Bearer '+token,'X-Android-Package':'com.uitmsapu.app','X-Android-Cert':'C49C145A7C31921BAB4B8968047D30531230CBC2'}
  if ctype:values['Content-Type']=ctype
  return values
 status,b=call(upload,image,headers(driver[1],'image/jpeg'));require(status,200,'Driver uploads image')
 status,b=call(reader,None,headers(owner[1]),'GET');
 if status != 200: print('Read error:', b.decode(errors='replace')[:500])
 require(status,200,'Customer downloads image');assert b==image
 status,b=call(reader,None,headers(other[1]),'GET');require(status,403,'Third party blocked from image')
 status,b=call(upload,image,headers(other[1],'image/jpeg'));require(status,403,'Third party blocked from upload')
 status,b=call(upload,image,headers(driver[1],'image/jpeg'));require(status,403,'Overwrite blocked')
 f={'senderId':{'stringValue':driver[0]},'imagePath':{'stringValue':path}}
 name='projects/'+p+'/databases/(default)/documents/jobs/'+job+'/messages/'+msg
 status,b=call(base+':commit',obj({'writes':[{'update':{'name':name,'fields':f},'updateTransforms':[{'fieldPath':'createdAt','setToServerValue':'REQUEST_TIME'}]}]}),dict(h,Authorization='Bearer '+driver[1]));require(status,200,'Image message created')
 status,b=call(base+'/jobs/'+job+'/messages/'+msg,None,dict(h,Authorization='Bearer '+owner[1]),'GET');require(status,200,'Customer reads image message')
 status,b=call(base+'/jobs/'+job+'/messages/'+msg,None,dict(h,Authorization='Bearer '+other[1]),'GET');require(status,403,'Third party blocked from message')
 close={'writes':[{'update':{'name':'projects/'+p+'/databases/(default)/documents/jobs/'+job,'fields':{'status':{'stringValue':'CANCELLED'}}},'updateMask':{'fieldPaths':['status']},'updateTransforms':[{'fieldPath':'closedAt','setToServerValue':'REQUEST_TIME'}]}]}
 status,b=call(base+':commit',obj(close),dict(h,Authorization='Bearer '+owner[1]));require(status,200,'Owner cancels accepted booking')
 status,b=call(base+'/jobs/'+job+'/messages/'+msg,None,dict(h,Authorization='Bearer '+owner[1]),'GET');require(status,200,'Customer reads canceled chat history')
 status,b=call(reader,None,headers(owner[1]),'GET')
 if status != 200: print('Canceled image read error:', b.decode(errors='replace')[:700])
 require(status,200,'Customer reads canceled chat photo');assert b==image
finally:
 if path:
  call('https://storage.googleapis.com/storage/v1/b/'+bucket+'/o/'+urllib.parse.quote(path,safe=''),None,h,'DELETE')
 if msg:call(base+'/jobs/'+job+'/messages/'+msg,None,h,'DELETE')
 call(base+'/jobs/'+job,None,h,'DELETE')
 for uid in uids:call(auth+'projects/'+p+'/accounts:delete',obj({'localId':uid}))
 print('Temporary test accounts, messages and image cleaned')
