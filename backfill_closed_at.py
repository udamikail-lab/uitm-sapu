"""Backfill terminal-job timestamps from Firestore updateTime; dry-run unless --apply."""
import json
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

PROJECT = 'project-902f6557-8d22-4197-aa6'
os.environ['CLOUDSDK_CONFIG'] = os.path.join(os.environ['LOCALAPPDATA'], 'UiTMSapu', 'gcloud')
account = subprocess.check_output(
    ['gcloud.cmd', 'auth', 'list', '--filter=status:ACTIVE', '--format=value(account)'], text=True,
).strip()
if account != 'unitedmojoishandsome@gmail.com':
    raise SystemExit('Wrong active Google account; expected the UiTM Sapu release account.')
token = subprocess.check_output(['gcloud.cmd', 'auth', 'print-access-token'], text=True).strip()
base = f'https://firestore.googleapis.com/v1/projects/{PROJECT}/databases/(default)/documents'
headers = {'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json'}


def request(url, payload=None, method='GET'):
    data = None if payload is None else json.dumps(payload).encode()
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as response:
            raw = response.read()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as error:
        raise RuntimeError(f'Firestore HTTP {error.code}: {error.read().decode(errors="replace")}') from error


pending = []
page_token = None
while True:
    query = {'pageSize': '100'}
    if page_token:
        query['pageToken'] = page_token
    page = request(base + '/jobs?' + urllib.parse.urlencode(query))
    for document in page.get('documents', []):
        fields = document.get('fields', {})
        status = fields.get('status', {}).get('stringValue')
        if status not in ('COMPLETED', 'CANCELLED') or 'closedAt' in fields:
            continue
        update_time = document.get('updateTime')
        if update_time:
            pending.append((document['name'], update_time))
    page_token = page.get('nextPageToken')
    if not page_token:
        break

if '--apply' not in sys.argv:
    print(f'Dry run: {len(pending)} terminal jobs need closedAt. Run with --apply to backfill.')
    raise SystemExit(0)

updated = 0
for name, update_time in pending:
    params = urllib.parse.urlencode([
        ('updateMask.fieldPaths', 'closedAt'),
        ('currentDocument.updateTime', update_time),
    ])
    request('https://firestore.googleapis.com/v1/' + name + '?' + params,
            {'fields': {'closedAt': {'timestampValue': update_time}}}, 'PATCH')
    updated += 1
print(f'Backfilled closedAt on {updated} terminal jobs; no jobs or messages were deleted.')
