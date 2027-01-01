import gzip,hashlib,json,os,subprocess,sys,re,time,urllib.request,urllib.error
from pathlib import Path
site='project-902f6557-8d22-4197-aa6'
os.environ['CLOUDSDK_CONFIG']=os.path.join(os.environ['LOCALAPPDATA'],'UiTMSapu','gcloud')
account=subprocess.check_output(['gcloud.cmd','auth','list','--filter=status:ACTIVE','--format=value(account)'],text=True).strip()
if account!='unitedmojoishandsome@gmail.com': raise SystemExit('Wrong active Google account')
token=subprocess.check_output(['gcloud.cmd','auth','print-access-token'],text=True).strip()
root='https://firebasehosting.googleapis.com/v1beta1/'
def request(url, data=None, method='POST', content_type='application/json'):
 h={'Authorization':'Bearer '+token,'X-Goog-User-Project':site,'Content-Type':content_type}
 if data is not None and not isinstance(data,bytes): data=json.dumps(data).encode()
 try:
  r=urllib.request.urlopen(urllib.request.Request(url,data=data,headers=h,method=method),timeout=180); body=r.read(); return json.loads(body) if body else {}
 except urllib.error.HTTPError as e: raise RuntimeError(f'Hosting HTTP {e.code}: {e.read().decode()}') from e
apk=Path('app/build/outputs/apk/release/app-release.apk')
if not apk.is_file(): raise SystemExit('Run build-release.ps1 first.')
compressed=gzip.compress(apk.read_bytes(),mtime=0); sha=hashlib.sha256(compressed).hexdigest()
version=request(root+f'sites/{site}/versions',{'config':{'headers':[{'glob':'**/*.apk','headers':{'Cache-Control':'no-store','Content-Type':'application/vnd.android.package-archive','Content-Disposition':'attachment; filename="UiTMSapu-latest.apk"'}}]}})['name']
result=request(root+version+':populateFiles',{'files':{'/app-release.apk':sha}})
if sha in result.get('uploadRequiredHashes',[]): request(result['uploadUrl']+'/'+sha,compressed,content_type='application/octet-stream')
request(root+version+'?updateMask=status',{'status':'FINALIZED'},method='PATCH')
request(root+f'sites/{site}/releases?versionName='+version,{'message':'UiTM Sapu testing APK'})
print('Test APK published: https://'+site+'.web.app/app-release.apk')

# Verify the public artifact before raising the minimum supported version.
url='https://'+site+'.web.app/app-release.apk'
expected=hashlib.sha256(apk.read_bytes()).digest()
for attempt in range(6):
    with urllib.request.urlopen(urllib.request.Request(url,headers={'Accept-Encoding':'identity','Cache-Control':'no-cache'}),timeout=180) as response:
        public_bytes=response.read()
    if hashlib.sha256(public_bytes).digest() == expected: break
    if attempt < 5: time.sleep(2)
else:
    raise SystemExit('Published APK verification failed; minimum version unchanged')
print('Published APK hash verified.')
if '--require-update' in sys.argv:
    gradle=Path('app/build.gradle').read_text(encoding='utf8')
    match=re.search(r'versionCode\s+(\d+)',gradle)
    if not match: raise SystemExit('Could not read versionCode')
    version_code=int(match.group(1))
    config_url='https://firebaseremoteconfig.googleapis.com/v1/projects/'+site+'/remoteConfig'
    headers={'Authorization':'Bearer '+token,'X-Goog-User-Project':site,'Accept-Encoding':'gzip'}
    with urllib.request.urlopen(urllib.request.Request(config_url,headers=headers)) as response:
        etag=response.headers.get('ETag'); content=response.read()
        if response.headers.get('Content-Encoding')=='gzip': content=gzip.decompress(content)
    if not etag: raise SystemExit('Missing Remote Config ETag; minimum version unchanged')
    config=json.loads(content); params=config.setdefault('parameters',{})
    params['minimum_version_code']={'defaultValue':{'value':str(version_code)},'valueType':'NUMBER'}
    params['update_url']={'defaultValue':{'value':url},'valueType':'STRING'}
    headers.update({'If-Match':etag,'Content-Type':'application/json'})
    with urllib.request.urlopen(urllib.request.Request(config_url,data=json.dumps(config).encode(),headers=headers,method='PUT')) as response:
        if response.status != 200: raise SystemExit('Could not publish minimum version')
    print('Minimum required version code:',version_code)
