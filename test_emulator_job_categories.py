"""Exercise driver job tabs and realtime status reclassification on the Android emulator."""
import json
import os
import re
import subprocess
import time
import urllib.request
import urllib.error
import uuid
import xml.etree.ElementTree as ET

PROJECT = 'project-902f6557-8d22-4197-aa6'
os.environ['CLOUDSDK_CONFIG'] = os.path.join(os.environ['LOCALAPPDATA'], 'UiTMSapu', 'gcloud')
token = subprocess.check_output(['gcloud.cmd', 'auth', 'print-access-token'], text=True).strip()
key = json.load(open('app/google-services.json', encoding='utf8'))['client'][0]['api_key'][0]['current_key']
adb = os.path.join(os.environ['LOCALAPPDATA'], 'Android', 'Sdk', 'platform-tools', 'adb.exe')
headers = {
    'Authorization': 'Bearer ' + token,
    'Content-Type': 'application/json',
    'X-Goog-User-Project': PROJECT,
    'X-Android-Package': 'com.uitmsapu.app',
    'X-Android-Cert': 'C49C145A7C31921BAB4B8968047D30531230CBC2',
}
documents = f'https://firestore.googleapis.com/v1/projects/{PROJECT}/databases/(default)/documents/'


def request(url, payload=None, method='POST'):
    data = None if payload is None else json.dumps(payload).encode()
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as response:
            raw = response.read()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as error:
        detail = error.read().decode(errors='replace')
        raise RuntimeError(f'Firebase HTTP {error.code}: {detail}') from error


def adb_run(*args):
    return subprocess.check_output([adb, *args], text=True, encoding='utf8', stderr=subprocess.DEVNULL)


def screen():
    for attempt in range(4):
        try:
            adb_run('shell', 'uiautomator', 'dump', '/sdcard/sapu-category-test.xml')
            return ET.fromstring(adb_run('shell', 'cat', '/sdcard/sapu-category-test.xml'))
        except Exception:
            if attempt == 3:
                raise
            time.sleep(.7)


def find(root, text):
    return next((item for item in root.iter('node') if item.get('text') == text or item.get('hint') == text), None)


def tap(item):
    if item is None:
        raise RuntimeError('Expected control not found in current UI')
    x1, y1, x2, y2 = map(int, re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', item.get('bounds')).groups())
    adb_run('shell', 'input', 'tap', str((x1 + x2) // 2), str((y1 + y2) // 2))


def wait_for(text, seconds=30):
    for _ in range(seconds):
        root = screen()
        if find(root, text) is not None:
            return root
        time.sleep(1)
    raise RuntimeError('UI did not show ' + text)


def string(value):
    return {'stringValue': value}


def put_document(path, fields, update_mask=None):
    url = documents + path
    if update_mask:
        url += '?updateMask.fieldPaths=' + update_mask
    return request(url, {'fields': fields}, 'PATCH')


uid = None
job_id = None
try:
    email = 'codex' + uuid.uuid4().hex + '@student.uitm.edu.my'
    password = uuid.uuid4().hex + 'Aa1'
    account = request(
        f'https://identitytoolkit.googleapis.com/v1/projects/{PROJECT}/accounts?key={key}',
        {'email': email, 'password': password, 'emailVerified': True, 'displayName': 'Category Test Driver'},
    )
    uid = account['localId']
    location = {'geoPointValue': {'latitude': 4.1976, 'longitude': 101.2627}}
    put_document('users/' + uid, {
        'name': string('Category Test Driver'), 'role': string('Student'), 'online': {'booleanValue': True},
        'campus': string('Tapah'), 'faculty': string('Computing'), 'vehicle': string('Test car'),
        'vehicleType': string('car'), 'plate': string('TEST123'), 'photo': string('test'),
    })

    job_id = 'codex-category-' + uuid.uuid4().hex
    pickup = 'Category-' + uuid.uuid4().hex[:8]
    put_document('jobs/' + job_id, {
        'type': string('ride'), 'ownerId': string('category-test-owner'), 'ownerName': string('Test Passenger'),
        'pickup': string(pickup), 'destination': string('Tapah Campus'), 'item': string(''),
        'quantity': {'integerValue': '0'}, 'passengers': {'integerValue': '1'}, 'fare': {'integerValue': '500'},
        'status': string('ACCEPTED'), 'driverId': string(uid), 'driverName': string('Category Test Driver'),
        'driverVehicleType': string('car'), 'requiredVehicle': string('car'),
        'participants': {'arrayValue': {'values': [string('category-test-owner'), string(uid)]}},
        'pickupPoint': location,
        'destinationPoint': {'geoPointValue': {'latitude': 4.203, 'longitude': 101.259}},
    })

    adb_run('shell', 'am', 'force-stop', 'com.uitmsapu.app')
    adb_run('shell', 'am', 'start', '-n', 'com.uitmsapu.app/.MainActivity')
    root = screen()
    if find(root, 'Profile') is not None:
        tap(find(root, 'Profile'))
        root = wait_for('Account and availability')
        for _ in range(5):
            if find(root, 'Sign out') is not None:
                tap(find(root, 'Sign out'))
                break
            adb_run('shell', 'input', 'swipe', '500', '2000', '500', '650', '300')
            root = screen()
    tap(find(wait_for('Get started'), 'Get started'))
    root = wait_for('Welcome back')
    tap(find(root, 'name@student.uitm.edu.my'))
    adb_run('shell', 'input', 'text', email)
    tap(find(screen(), 'Your password'))
    adb_run('shell', 'input', 'text', password)
    adb_run('shell', 'input', 'keyevent', '4')
    tap(find(screen(), 'Sign in'))
    root = wait_for('What do you need?')
    tap(find(root, 'Driver jobs'))
    root = wait_for('Accepted Job')
    for tab in ['Accepted Job', 'Available Job', 'Completed Job']:
        if find(root, tab) is None:
            raise RuntimeError('Missing category tab: ' + tab)
    tap(find(root, 'Accepted Job'))
    root = wait_for(pickup)
    print('All driver job tabs are visible; accepted job appears in Accepted Job.', flush=True)

    put_document(f'jobs/{job_id}', {'status': string('COMPLETED')}, 'status')
    for _ in range(20):
        root = screen()
        if find(root, pickup) is None:
            break
        time.sleep(.5)
    if find(root, pickup) is not None:
        raise RuntimeError('Completed job remained in Accepted Job after Firestore update')

    tap(find(root, 'Completed Job'))
    root = wait_for(pickup)
    tap(find(root, 'Accepted Job'))
    root = screen()
    if find(root, pickup) is not None:
        raise RuntimeError('Completed job still appears under Accepted Job')
    print('Realtime Firestore update moved the job to Completed Job and removed it from Accepted Job.', flush=True)
finally:
    try:
        root = screen()
        if find(root, 'Profile') is None:
            back = next((item for item in root.iter('node') if (item.get('text') or '').startswith('‹')), None)
            if back is not None:
                tap(back)
                root = screen()
        if find(root, 'Profile') is not None:
            tap(find(root, 'Profile'))
            root = wait_for('Account and availability')
            for _ in range(5):
                if find(root, 'Sign out') is not None:
                    tap(find(root, 'Sign out'))
                    break
                adb_run('shell', 'input', 'swipe', '500', '2000', '500', '650', '300')
                root = screen()
    except Exception:
        pass
    if job_id:
        for suffix in ['/tracking/current']:
            try:
                request(documents + f'jobs/{job_id}{suffix}', method='DELETE')
            except (urllib.error.HTTPError, RuntimeError):
                pass
        try:
            request(documents + 'jobs/' + job_id, method='DELETE')
        except (urllib.error.HTTPError, RuntimeError):
            pass
    if uid:
        try:
            request(f'https://identitytoolkit.googleapis.com/v1/projects/{PROJECT}/accounts:delete', {'localId': uid})
        finally:
            try:
                request(documents + f'users/{uid}/devices/' + adb_run('shell', 'settings', 'get', 'secure', 'android_id').strip(), method='DELETE')
            except (urllib.error.HTTPError, RuntimeError):
                pass
            try:
                request(documents + 'users/' + uid, method='DELETE')
            except (urllib.error.HTTPError, RuntimeError):
                pass
    print('Temporary category-test data cleaned.', flush=True)
