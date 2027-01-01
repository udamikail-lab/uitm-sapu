import json
import os
from pathlib import Path
import subprocess
import sys
import urllib.request

project = 'project-902f6557-8d22-4197-aa6'
os.environ['CLOUDSDK_CONFIG'] = os.path.join(os.environ['LOCALAPPDATA'], 'UiTMSapu', 'gcloud')
account = subprocess.check_output(['gcloud.cmd', 'config', 'get-value', 'account'], text=True, stderr=subprocess.DEVNULL).strip()
if account.lower() != 'unitedmojoishandsome@gmail.com': raise SystemExit('Wrong gcloud account')
token = subprocess.check_output(['gcloud.cmd', 'auth', 'print-access-token'], text=True).strip()
root = 'https://firebaserules.googleapis.com/v1/'
state = Path(os.environ['LOCALAPPDATA']) / 'UiTMSapu' / 'rules-deployment.json'
names = {'firestore':f'projects/{project}/releases/cloud.firestore', 'storage':f'projects/{project}/releases/firebase.storage/{project}.firebasestorage.app'}
def request(path, data=None, method=None):
    req=urllib.request.Request(root+path, data=json.dumps(data).encode() if data is not None else None, method=method,
        headers={'Authorization':'Bearer '+token,'X-Goog-User-Project':project,'Content-Type':'application/json'})
    with urllib.request.urlopen(req, timeout=60) as response: return json.load(response)
action=sys.argv[1] if len(sys.argv)>1 else ''
if action == 'prepare':
    result={}
    for kind in names:
        previous=request(names[kind])['rulesetName']
        content=Path(kind+'.rules').read_text(encoding='utf-8-sig')
        new=request(f'projects/{project}/rulesets',{'source':{'files':[{'name':kind+'.rules','content':content}]}})['name']
        result[kind]={'old':previous,'new':new}
        print(kind, 'ruleset prepared')
    state.write_text(json.dumps(result,indent=2),encoding='utf8')
elif action in ('activate','rollback'):
    kind=sys.argv[2]
    if kind not in names: raise SystemExit('Unknown rules service')
    selected=json.loads(state.read_text(encoding='utf8'))[kind]['new' if action=='activate' else 'old']
    release=names[kind]
    request(release,{'release':{'name':release,'rulesetName':selected},'updateMask':'rulesetName'},'PATCH')
    if request(release)['rulesetName'] != selected: raise RuntimeError('Rules release verification failed')
    print(kind, action, 'verified')
else: raise SystemExit('Use prepare, activate SERVICE, or rollback SERVICE')
