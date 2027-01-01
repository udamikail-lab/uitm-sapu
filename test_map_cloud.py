import os,subprocess,json,urllib.request,urllib.error,uuid,urllib.parse
os.environ['CLOUDSDK_CONFIG']=os.path.join(os.environ['LOCALAPPDATA'],'UiTMSapu','gcloud');p='project-902f6557-8d22-4197-aa6';token=subprocess.check_output(['gcloud.cmd','auth','print-access-token'],text=True).strip();key=json.load(open('app/google-services.json',encoding='utf8'))['client'][0]['api_key'][0]['current_key'];uid=None
admin={'Authorization':'Bearer '+token,'Content-Type':'application/json','X-Goog-User-Project':p,'X-Android-Package':'com.uitmsapu.app','X-Android-Cert':'C49C145A7C31921BAB4B8968047D30531230CBC2'}
def post(url,data,h):
 try:
  r=urllib.request.urlopen(urllib.request.Request(url,data=json.dumps(data).encode(),headers=h),timeout=60);return r.status,json.load(r)
 except urllib.error.HTTPError as e:return e.code,json.loads(e.read().decode())
try:
 email='codex'+uuid.uuid4().hex+'@student.uitm.edu.my';pwd=uuid.uuid4().hex
 status,a=post('https://identitytoolkit.googleapis.com/v1/projects/'+p+'/accounts?key='+key,{'email':email,'password':pwd,'emailVerified':True},admin)
 if status!=200:raise RuntimeError('create failed '+str(status))
 uid=a['localId'];status,a=post('https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key='+key,{'email':email,'password':pwd,'returnSecureToken':True},admin)
 if status!=200:raise RuntimeError('sign in failed '+str(status))
 h={'Content-Type':'application/json','X-Firebase-Token':'Bearer '+a['idToken']}
 url='https://asia-southeast1-'+p+'.cloudfunctions.net/sapu-maps/api/map/route'
 status,result=post(url,{'coordinates':[[101.2627,4.1976],[101.259,4.203]]},h)
 print('Authenticated Maps route HTTP:',status,'features:',len(result.get('features',[])),'error:',result.get('error','none'))
 if status != 200 or not result.get('features'): raise RuntimeError('Authenticated route failed')
 summary=result['features'][0]['properties']['summary'];assert summary['distance']>0 and summary['duration']>0
 print('Road distance and traffic-aware duration returned')
 search='https://asia-southeast1-'+p+'.cloudfunctions.net/sapu-maps/api/map/search?q='+urllib.parse.quote('UiTM Tapah')
 with urllib.request.urlopen(urllib.request.Request(search,headers=h),timeout=60) as r: found=json.load(r)
 if not found.get('features'):raise RuntimeError('Place search returned no results')
 print('Authenticated place search passed')
 status,_=post(url,{'coordinates':[[101.2627,4.1976],[101.259,4.203]]},{'Content-Type':'application/json'})
 print('Unauthenticated Maps route HTTP:',status)
 if status != 401: raise RuntimeError('Unauthenticated request was not rejected')
finally:
 if uid:
  post('https://identitytoolkit.googleapis.com/v1/projects/'+p+'/accounts:delete',{'localId':uid},admin)
  u='https://firestore.googleapis.com/v1/projects/'+p+'/databases/(default)/documents/mapLimits/'+uid
  try:urllib.request.urlopen(urllib.request.Request(u,headers=admin,method='DELETE'))
  except urllib.error.HTTPError:pass
  print('Temporary user and quota record removed')
