"""UI smoke test on an isolated Android emulator using disposable Firebase accounts."""
import base64
import io
import json
import os
import re
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import uuid
import xml.etree.ElementTree as ET
from PIL import Image

PROJECT = 'project-902f6557-8d22-4197-aa6'
os.environ['CLOUDSDK_CONFIG'] = os.path.join(os.environ['LOCALAPPDATA'], 'UiTMSapu', 'gcloud')
admin = subprocess.check_output(['gcloud.cmd', 'auth', 'print-access-token'], text=True).strip()
key = json.load(open('app/google-services.json', encoding='utf8'))['client'][0]['api_key'][0]['current_key']
adb = os.path.join(os.environ['LOCALAPPDATA'], 'Android', 'Sdk', 'platform-tools', 'adb.exe')
base = f'https://firestore.googleapis.com/v1/projects/{PROJECT}/databases/(default)/documents'
auth = 'https://identitytoolkit.googleapis.com/v1/'
api = 'https://sapu-wallet-api-zqwcz6ltiq-as.a.run.app'
headers = {'Content-Type': 'application/json', 'X-Goog-User-Project': PROJECT,
           'X-Android-Package': 'com.uitmsapu.app', 'X-Android-Cert': 'C49C145A7C31921BAB4B8968047D30531230CBC2'}
accounts, paths, subcollections = [], [], []
remote_photo = None

def req(url, data=None, token=None, method='POST'):
    h = dict(headers)
    if token: h['Authorization'] = 'Bearer ' + token
    request = urllib.request.Request(url, data=json.dumps(data).encode() if data is not None else None, headers=h, method=method)
    try:
        with urllib.request.urlopen(request, timeout=45) as response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as error:
        raw = error.read()
        return error.code, json.loads(raw) if raw else {}

def checked(result, label):
    code, data = result
    if code != 200: raise RuntimeError(f'{label}: HTTP {code} {data.get("error", {})}')
    return data

def val(x):
    if isinstance(x, bool): return {'booleanValue': x}
    if isinstance(x, int): return {'integerValue': str(x)}
    if isinstance(x, list): return {'arrayValue': {'values': [val(v) for v in x]}}
    return {'stringValue': x}

def seed(path, **fields):
    paths.append(path)
    checked(req(base + '/' + path, {'fields': {k: val(v) for k, v in fields.items()}}, admin, 'PATCH'), 'Seed test document')

def run(*args):
    return subprocess.check_output([adb, *args], encoding='utf-8', errors='replace', stderr=subprocess.DEVNULL, timeout=35).strip()

def tree():
    for attempt in range(4):
        try:
            result = run('shell', 'uiautomator', 'dump', '--compressed', '/sdcard/sapu-qa.xml')
            if 'dumped to:' not in result: raise RuntimeError('UI tree not ready')
            return ET.fromstring(run('shell', 'cat', '/sdcard/sapu-qa.xml'))
        except (subprocess.CalledProcessError, ET.ParseError, RuntimeError):
            if attempt == 3: raise
            time.sleep(2)

def find(root, text):
    target = text.casefold()
    return next((node for node in root.iter('node') if target in
        (node.get('text', '').casefold(), node.get('content-desc', '').casefold())
        or node.get('content-desc', '').casefold().startswith(target + ',')), None)

def tap(node):
    match = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds'))
    x1, y1, x2, y2 = map(int, match.groups())
    run('shell', 'input', 'tap', str((x1+x2)//2), str((y1+y2)//2))

def wait_for(text, scroll=False, timeout=65):
    end = time.monotonic() + timeout
    attempts = 0
    while time.monotonic() < end:
        root = tree()
        node = find(root, text)
        if node is not None: return node
        if scroll:
            if attempts % 8 in (3, 4, 5, 6): run('shell', 'input', 'swipe', '520', '560', '520', '1960', '350')
            else: run('shell', 'input', 'swipe', '520', '1960', '520', '560', '350')
            attempts += 1
        time.sleep(0.5)
    raise RuntimeError('UI did not show: ' + text)

def click(text, scroll=False):
    tap(wait_for(text, scroll))
    print('UI tapped:', text, flush=True)

def login(email, password):
    click('Get started')
    wait_for('Welcome back')
    click('name@student.uitm.edu.my')
    run('shell', 'input', 'text', email)
    click('Your password')
    run('shell', 'input', 'text', password)
    run('shell', 'input', 'keyevent', '4')
    time.sleep(1)
    click('Sign in')
    wait_for('What do you need?')

def signout():
    click('Profile')
    wait_for('Account and availability')
    click('Sign out', True)
    wait_for('Get started')

def status(job):
    doc = checked(req(base + '/jobs/' + job, token=admin, method='GET'), 'Read test job')
    return doc['fields']['status']['stringValue']

def await_status(job, expected):
    end = time.monotonic() + 30
    while time.monotonic() < end:
        if status(job) == expected: return
        time.sleep(1)
    raise RuntimeError('Job did not reach ' + expected)

if not run('emu', 'avd', 'name').startswith('UiTMSapuQA_'):
    raise RuntimeError('Run only on the isolated UiTMSapuQA emulator')

try:
    for _ in range(3):
        email = 'codex-' + uuid.uuid4().hex + '@student.uitm.edu.my'
        password = uuid.uuid4().hex + 'Aa1!'
        account = checked(req(auth + f'projects/{PROJECT}/accounts?key=' + key,
            {'email': email, 'password': password, 'emailVerified': True, 'displayName': 'Sapu QA'}, admin), 'Create test account')
        uid = account['localId']
        accounts.append((uid, email, password, None))
        signed = checked(req(auth + 'accounts:signInWithPassword?key=' + key,
            {'email': email, 'password': password, 'returnSecureToken': True}, admin), 'Sign in test account')
        accounts[-1] = (uid, email, password, signed['idToken'])
        seed('users/' + uid, name='Sapu QA', role='Student', online=True, campus='Tapah', faculty='Computing, Informatics and Mathematics',
             vehicle='Test car', plate='QA1234', vehicleType='car', photo='test')
        subcollections.append('users/' + uid + '/devices')
    a, b, customer = accounts
    prefix = 'codex-ui-' + uuid.uuid4().hex
    first, second, completed = prefix + '-a', prefix + '-b', prefix + '-done'
    common = dict(type='ride', ownerId=customer[0], ownerName='Sapu QA', ownerCampus='Tapah',
                  pickup='Tapah pickup', destination='Tapah destination', fare=500, requiredVehicle='car')
    seed('jobs/' + first, **common, status='ACCEPTED', driverId=a[0], driverName='Sapu QA',
         participants=[customer[0], a[0]])
    seed('jobs/' + second, **common, status='OPEN', driverId='', participants=[customer[0]])
    seed('jobs/' + completed, type='shopper', ownerId=b[0], ownerName='Sapu QA', ownerCampus='Tapah',
         driverId=a[0], driverName='Sapu QA', participants=[b[0], a[0]], status='ARRIVED_DESTINATION',
         pickup='Shop', destination='Delivery', fare=500, item='Milk', quantity=1, itemsTotalSen=400)
    subcollections.extend(['jobs/' + first + '/tracking', 'jobs/' + second + '/tracking',
        'jobs/' + completed + '/proof', 'jobs/' + completed + '/ratings', 'jobs/' + completed + '/items'])
    paths.extend(['driverRatings/' + a[0], 'reports/' + b[0] + '_' + completed])
    image = io.BytesIO()
    Image.new('RGB', (24, 24), (90, 40, 130)).save(image, format='JPEG')
    run('shell', 'am', 'force-stop', 'com.google.android.documentsui')
    run('shell', 'pm', 'clear', 'com.uitmsapu.app')
    run('shell', 'pm', 'grant', 'com.uitmsapu.app', 'android.permission.POST_NOTIFICATIONS')
    run('shell', 'pm', 'grant', 'com.uitmsapu.app', 'android.permission.ACCESS_FINE_LOCATION')
    run('shell', 'pm', 'grant', 'com.uitmsapu.app', 'android.permission.ACCESS_COARSE_LOCATION')
    run('shell', 'input', 'keyevent', '3')
    run('shell', 'am', 'force-stop', 'com.google.android.documentsui')
    run('shell', 'am', 'start', '-W', '-S', '-f', '0x10008000', '-n', 'com.uitmsapu.app/.MainActivity')
    login(a[1], a[2])
    click('Profile')
    wait_for('Computer and Mathematical Sciences', True)
    click('Tapah', True)
    for _ in range(2):
        run('shell', 'input', 'swipe', '500', '1200', '500', '2200', '500')
    click('Shah Alam')
    click('Select faculty', True)
    click('Academy of Contemporary Islamic Studies')
    click('Shah Alam', True)
    click('Tapah')
    click('Select faculty', True)
    assert find(tree(), 'Academy of Contemporary Islamic Studies') is None, 'Faculty from previous campus leaked'
    click('Accountancy')
    time.sleep(2)
    run('shell', 'input', 'keyevent', '4')
    time.sleep(2)
    if find(tree(), 'What do you need?') is None:
        run('shell', 'input', 'keyevent', '4')
    wait_for('What do you need?')
    print('Campus-specific faculty selection passed.', flush=True)
    click('Driver')
    click('Accepted Job')
    click('Start trip', True)
    await_status(first, 'EN_ROUTE')
    print('Account A started its trip.', flush=True)
    photo = io.BytesIO()
    Image.new('RGB', (48, 48), (220, 140, 30)).save(photo, format='JPEG')
    with tempfile.NamedTemporaryFile(suffix='.jpg', delete=False) as temporary:
        temporary.write(photo.getvalue())
        local_photo = temporary.name
    try:
        photo_name = 'SapuQA-' + uuid.uuid4().hex + '.jpg'
        remote_photo = '/sdcard/Download/' + photo_name
        run('push', local_photo, remote_photo)
        run('shell', 'am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE', '-d', 'file://' + remote_photo)
    finally:
        os.unlink(local_photo)
    click('Accepted Job')
    click('Complete job', True)
    await_status(completed, 'COMPLETED')
    wait_for('Photo for this completed shopper job')
    click('Upload delivery proof', True)
    tap(wait_for(photo_name, timeout=30))
    end = time.monotonic() + 30
    while time.monotonic() < end:
        code, proof = req(base + '/jobs/' + completed + '/proof/delivery', token=admin, method='GET')
        if code == 200 and proof.get('fields', {}).get('image', {}).get('stringValue'): break
        time.sleep(1)
    else: raise RuntimeError('Delivery proof upload did not complete')
    print('Shopper uploaded proof through the Android picker.', flush=True)
    run('shell', 'input', 'keyevent', '4')
    wait_for('Completed Job')
    click('Upload delivery proof', True)
    wait_for('Delivery photo')
    run('shell', 'input', 'keyevent', '4')
    wait_for('Completed Job')
    run('shell', 'input', 'keyevent', '4')
    wait_for('What do you need?')
    signout()
    login(b[1], b[2])
    click('Driver')
    click('Available Job')
    click('Accept job', True)
    await_status(second, 'ACCEPTED')
    click('Start trip', True)
    await_status(second, 'EN_ROUTE')
    print('Account B accepted and started a different trip on the same device.', flush=True)
    run('shell', 'input', 'keyevent', '4')
    wait_for('What do you need?')
    click('Open wallet', True)
    wait_for('Driver / PS earnings · RM 0.00')
    run('shell', 'input', 'keyevent', '4')
    wait_for('What do you need?')
    click('Customer')
    click('My Booking', True)
    click('Completed', True)
    click('Rate driver / shopper', True)
    click('4 stars')
    time.sleep(2)
    rating = checked(req(base + '/driverRatings/' + a[0], token=b[3], method='GET'), 'Read saved rating')
    assert rating['fields']['sum']['integerValue'] == '4'
    click('Delivery proof', True)
    wait_for('Delivery photo')
    run('shell', 'input', 'keyevent', '4')
    wait_for('Completed')
    click('Report driver / shopper', True)
    wait_for('Describe the problem')
    click('Describe the problem')
    run('shell', 'input', 'text', 'QA_report')
    click('Submit report')
    time.sleep(2)
    checked(req(base + '/reports/' + b[0] + '_' + completed, token=admin, method='GET'), 'Read saved report')
    print('Customer rating, report and delivery proof UI passed.', flush=True)
    run('shell', 'input', 'keyevent', '4')
    wait_for('What do you need?')
    signout()
finally:
    run('shell', 'am', 'force-stop', 'com.uitmsapu.app')
    if remote_photo: run('shell', 'rm', '-f', remote_photo)
    for collection in subcollections:
        code, result = req(base + '/' + collection, token=admin, method='GET')
        if code == 200:
            for document in result.get('documents', []):
                path = document['name'].split('/documents/', 1)[1]
                if path.startswith(collection + '/'): paths.append(path)
    for path in reversed(paths):
        code, _ = req(base + '/' + path, token=admin, method='DELETE')
        if code not in (200, 404): print('Cleanup failed for test document', path, code, flush=True)
    for uid, _, _, _ in accounts:
        code, _ = req(auth + f'projects/{PROJECT}/accounts:delete', {'localId': uid}, admin)
        if code != 200: print('Cleanup failed for test account', uid, code, flush=True)
    print('UI test fixture cleanup finished.', flush=True)

