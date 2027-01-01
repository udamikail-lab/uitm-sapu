"""Exercise deployed feedback, proof and wallet APIs with disposable test accounts."""
import base64
import io
import json
import os
import subprocess
import urllib.error
import urllib.request
import uuid
from PIL import Image

PROJECT = 'project-902f6557-8d22-4197-aa6'
os.environ['CLOUDSDK_CONFIG'] = os.path.join(os.environ['LOCALAPPDATA'], 'UiTMSapu', 'gcloud')
admin = subprocess.check_output(['gcloud.cmd', 'auth', 'print-access-token'], text=True).strip()
key = json.load(open('app/google-services.json', encoding='utf8'))['client'][0]['api_key'][0]['current_key']
headers = {'Content-Type': 'application/json', 'X-Goog-User-Project': PROJECT,
           'X-Android-Package': 'com.uitmsapu.app', 'X-Android-Cert': 'C49C145A7C31921BAB4B8968047D30531230CBC2'}
auth = 'https://identitytoolkit.googleapis.com/v1/'
base = f'https://firestore.googleapis.com/v1/projects/{PROJECT}/databases/(default)/documents'
api = 'https://sapu-wallet-api-zqwcz6ltiq-as.a.run.app'
accounts = []
paths = []
collections = []

def request(url, payload=None, token=None, method='POST'):
    h = dict(headers)
    if token: h['Authorization'] = 'Bearer ' + token
    req = urllib.request.Request(url, data=json.dumps(payload).encode() if payload is not None else None,
                                 headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=45) as response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as error:
        raw = error.read()
        return error.code, json.loads(raw) if raw else {}

def check(result, expected, label):
    code, data = result
    if code != expected:
        raise RuntimeError(f'{label}: HTTP {code}, expected {expected}: {data.get("error", {})}')
    print(label + ': passed', flush=True)
    return data

def field(value):
    if isinstance(value, bool): return {'booleanValue': value}
    if isinstance(value, int): return {'integerValue': str(value)}
    if isinstance(value, list): return {'arrayValue': {'values': [field(v) for v in value]}}
    return {'stringValue': value}

def seed(path, values):
    paths.append(path)
    check(request(base + '/' + path, {'fields': {k: field(v) for k, v in values.items()}}, admin, 'PATCH'), 200, 'Seed isolated fixture')

def call(token, **payload):
    return request(api, payload, token)

try:
    for _ in range(3):
        email = 'codex-' + uuid.uuid4().hex + '@student.uitm.edu.my'
        password = uuid.uuid4().hex + 'Aa1!'
        account = check(request(auth + f'projects/{PROJECT}/accounts?key=' + key,
            {'email': email, 'password': password, 'emailVerified': True, 'displayName': 'Sapu test'}, admin),
            200, 'Create isolated account')
        uid = account['localId']
        accounts.append((uid, None))
        signed = check(request(auth + 'accounts:signInWithPassword?key=' + key,
            {'email': email, 'password': password, 'returnSecureToken': True}, admin), 200, 'Sign in test account')
        accounts[-1] = (uid, signed['idToken'])
    customer, driver, other = accounts
    job = 'codex-feedback-' + uuid.uuid4().hex
    jobpath = 'jobs/' + job
    seed(jobpath, {'type': 'shopper', 'ownerId': customer[0], 'driverId': driver[0],
        'participants': [customer[0], driver[0]], 'status': 'ARRIVED_DESTINATION',
        'paymentMethod': 'WALLET', 'fare': 1000, 'itemsTotalSen': 2000, 'walletHeldSen': 3000})
    seed('wallets/' + customer[0], {'balanceSen': 500, 'heldSen': 3000})
    seed('wallets/' + driver[0], {'balanceSen': 700, 'heldSen': 0, 'earningsSen': 100})
    collections.extend([jobpath + '/ratings', jobpath + '/proof',
        'wallets/' + customer[0] + '/transactions', 'wallets/' + driver[0] + '/transactions'])
    paths.extend(['driverRatings/' + driver[0], 'reports/' + customer[0] + '_' + job, 'platformFees/' + job])
    check(call(other[1], action='status', jobId=job, next='COMPLETED'), 403, 'Outsider cannot complete')
    check(call(driver[1], action='status', jobId=job, next='COMPLETED'), 200, 'Assigned shopper completes')
    wallet = check(request(base + '/wallets/' + driver[0], token=driver[1], method='GET'), 200, 'Driver reads wallet')
    assert wallet['fields']['balanceSen']['integerValue'] == '700'
    assert wallet['fields']['earningsSen']['integerValue'] == '3050'
    check(call(customer[1], action='rate', jobId=job, stars=4), 200, 'Customer rates completed job')
    check(call(customer[1], action='rate', jobId=job, stars=5), 409, 'Duplicate rating blocked')
    check(call(other[1], action='rate', jobId=job, stars=5), 403, 'Outsider rating blocked')
    rating = check(request(base + '/driverRatings/' + driver[0], token=customer[1], method='GET'), 200, 'Read driver rating')
    assert rating['fields']['sum']['integerValue'] == '4' and rating['fields']['count']['integerValue'] == '1'
    check(call(customer[1], action='report', jobId=job, reason='Test report'), 200, 'Customer reports shopper')
    check(call(other[1], action='report', jobId=job, reason='Test report'), 403, 'Outsider report blocked')
    check(request(base + '/reports/' + customer[0] + '_' + job, token=customer[1], method='GET'), 403, 'Report remains private')
    image = io.BytesIO()
    Image.new('RGB', (16, 16), (91, 45, 130)).save(image, format='JPEG')
    encoded = base64.b64encode(image.getvalue()).decode()
    check(call(customer[1], action='proof', jobId=job, image=encoded), 403, 'Customer cannot upload proof')
    check(call(driver[1], action='proof', jobId=job, image=encoded), 200, 'Shopper uploads proof')
    proof = check(request(base + '/' + jobpath + '/proof/delivery', token=customer[1], method='GET'), 200, 'Customer reads proof')
    assert proof['fields']['image']['stringValue'] == encoded
    check(request(base + '/' + jobpath + '/proof/delivery', token=other[1], method='GET'), 403, 'Outsider cannot read proof')
    print('Deployed feedback, proof and wallet tests passed.', flush=True)
finally:
    for collection in collections:
        code, result = request(base + '/' + collection, token=admin, method='GET')
        if code == 200:
            for doc in result.get('documents', []):
                path = doc['name'].split('/documents/', 1)[1]
                if path.startswith(collection + '/'):
                    paths.append(path)
    for path in reversed(paths):
        code, _ = request(base + '/' + path, token=admin, method='DELETE')
        if code not in (200, 404): print('Cleanup failed for isolated document', path, code)
    for uid, _ in accounts:
        code, _ = request(auth + f'projects/{PROJECT}/accounts:delete', {'localId': uid}, admin)
        if code != 200: print('Cleanup failed for isolated account', uid, code)
    print('Isolated test cleanup complete.', flush=True)

