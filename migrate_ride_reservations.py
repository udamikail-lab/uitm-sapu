import argparse
import collections
import json
import os
import subprocess
import urllib.request

PROJECT = 'project-902f6557-8d22-4197-aa6'
BASE = f'https://firestore.googleapis.com/v1/projects/{PROJECT}/databases/(default)/documents'
os.environ['CLOUDSDK_CONFIG'] = os.path.join(os.environ['LOCALAPPDATA'], 'UiTMSapu', 'gcloud')
parser = argparse.ArgumentParser(description='Backfill reservation pointers without changing existing jobs.')
parser.add_argument('--apply', action='store_true', help='Write missing pointers after ride creation has been stopped for old clients')
args = parser.parse_args()
account = subprocess.check_output(['gcloud.cmd', 'config', 'get-value', 'account'], text=True, stderr=subprocess.DEVNULL).strip()
if account.lower() != 'unitedmojoishandsome@gmail.com': raise RuntimeError('Wrong gcloud account')
token = subprocess.check_output(['gcloud.cmd', 'auth', 'print-access-token'], text=True).strip()
headers = {'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json', 'X-Goog-User-Project': PROJECT}
def request(url, data=None):
    req = urllib.request.Request(url, data=json.dumps(data).encode() if data is not None else None, headers=headers)
    with urllib.request.urlopen(req, timeout=60) as response:
        return json.load(response)
query = {'structuredQuery': {'from': [{'collectionId': 'jobs'}], 'where': {'fieldFilter': {'field': {'fieldPath': 'type'}, 'op': 'EQUAL', 'value': {'stringValue': 'ride'}}}}}
owners = collections.defaultdict(list)
for row in request(BASE + ':runQuery', query):
    doc = row.get('document')
    if not doc: continue
    fields = doc.get('fields', {})
    owner = fields.get('ownerId', {}).get('stringValue')
    status = fields.get('status', {}).get('stringValue')
    if not owner or not status: raise ValueError('Ride with missing owner or status; inspect before migration')
    if status not in ('COMPLETED', 'CANCELLED'): owners[owner].append(doc['name'].rsplit('/', 1)[-1])
if any(len(jobs) > 2 for jobs in owners.values()): raise ValueError('An owner has more than two unfinished rides; expand the reservation model first')
print(f'{len(owners)} owners with unfinished rides; maximum per owner: {max(map(len, owners.values()), default=0)}')
if not args.apply:
    print('Dry run only. Existing jobs were not changed.')
else:
    writes = []
    for owner, jobs in owners.items():
        fields = {'jobId': {'stringValue': jobs[0]}}
        if len(jobs) > 1: fields['legacyJobId'] = {'stringValue': jobs[1]}
        writes.append({'update': {'name': f'projects/{PROJECT}/databases/(default)/documents/rideReservations/{owner}', 'fields': fields}, 'currentDocument': {'exists': False}})
    if len(writes) > 450: raise ValueError('Too many records for one atomic migration; implement coordinated batching first')
    if writes: request(BASE + ':commit', {'writes': writes})
    print(f'Created {len(writes)} reservation pointers. Existing jobs were not modified.')
