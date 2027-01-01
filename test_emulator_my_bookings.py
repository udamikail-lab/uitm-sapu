"""Verify active-only home bookings and the My Booking history tabs on emulator."""
import json
import os
import re
import subprocess
import time
import urllib.request
import urllib.error
import uuid
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone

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


def run(*args):
    return subprocess.check_output([adb, *args], text=True, encoding='utf8', stderr=subprocess.DEVNULL)


def screen():
    for attempt in range(4):
        try:
            run('shell', 'uiautomator', 'dump', '/sdcard/sapu-my-bookings.xml')
            return ET.fromstring(run('shell', 'cat', '/sdcard/sapu-my-bookings.xml'))
        except Exception:
            if attempt == 3:
                raise
            time.sleep(.7)


def find(root, text):
    return next((node for node in root.iter('node') if node.get('text') == text or node.get('hint') == text), None)


def find_containing(root, text):
    return next((node for node in root.iter('node') if text in (node.get('text') or '') or text in (node.get('content-desc') or '')), None)


def top(node):
    return int(re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds')).group(2))


def tap(node):
    if node is None:
        raise RuntimeError('Expected control not found')
    x1, y1, x2, y2 = map(int, re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds')).groups())
    run('shell', 'input', 'tap', str((x1 + x2) // 2), str((y1 + y2) // 2))


def wait(text, seconds=30):
    for _ in range(seconds):
        root = screen()
        if find(root, text) is not None:
            return root
        time.sleep(1)
    raise RuntimeError('UI did not show ' + text)


def wait_containing(text, seconds=30):
    for _ in range(seconds):
        root = screen()
        if find_containing(root, text) is not None:
            return root
        time.sleep(1)
    raise RuntimeError('UI did not show text containing ' + text)

def st(value):
    return {'stringValue': value}


def write_job(job_id, uid, status, pickup, assigned=False, closed_at=None):
    driver = 'booking-test-driver' if assigned else ''
    participants = [st(uid), st(driver)] if assigned else [st(uid)]
    fields = {
        'type': st('ride'), 'ownerId': st(uid), 'ownerName': st('Booking Test Student'),
        'pickup': st(pickup), 'destination': st('Tapah Campus'), 'item': st(''),
        'quantity': {'integerValue': '0'}, 'passengers': {'integerValue': '1'},
        'fare': {'integerValue': '500'}, 'status': st(status), 'driverId': st(driver),
        'driverName': st('Booking Test Driver'),
        'participants': {'arrayValue': {'values': participants}},
    }
    if closed_at is not None:
        fields['closedAt'] = {'timestampValue': closed_at.isoformat(timespec='milliseconds').replace('+00:00', 'Z')}
    request(documents + 'jobs/' + job_id, {'fields': fields}, 'PATCH')


def write_message(job_id, message_id, sender, text, created_at):
    timestamp = created_at.isoformat(timespec='milliseconds').replace('+00:00', 'Z')
    request(documents + f'jobs/{job_id}/messages/{message_id}', {'fields': {
        'senderId': st(sender), 'body': st(text), 'createdAt': {'timestampValue': timestamp},
    }}, 'PATCH')


uid = None
job_ids = []
device = None
message_bodies = {}
try:
    email = 'codex' + uuid.uuid4().hex + '@student.uitm.edu.my'
    password = uuid.uuid4().hex + 'Aa1'
    account = request(
        f'https://identitytoolkit.googleapis.com/v1/projects/{PROJECT}/accounts?key={key}',
        {'email': email, 'password': password, 'emailVerified': True, 'displayName': 'Booking Test Student'},
    )
    uid = account['localId']
    request(documents + 'users/' + uid, {'fields': {
        'name': st('Booking Test Student'), 'role': st('Student'), 'online': {'booleanValue': False},
    }}, 'PATCH')

    marker = uuid.uuid4().hex[:9]
    active = 'Active-' + marker
    canceled = 'Canceled-' + marker
    canceled_unaccepted = 'Canceled-before-accept-' + marker
    completed = 'Completed-' + marker
    accepted = 'Accepted-' + marker
    expired = 'Expired-' + marker
    now = datetime.now(timezone.utc)
    jobs = []
    definitions = [
        ('OPEN', active, False, None),
        ('CANCELLED', canceled, True, now - timedelta(minutes=2)),
        ('CANCELLED', canceled_unaccepted, False, now - timedelta(minutes=1)),
        ('COMPLETED', completed, True, now - timedelta(minutes=1)),
        ('ACCEPTED', accepted, True, None),
        ('COMPLETED', expired, True, now - timedelta(hours=3)),
    ]
    for status, pickup, assigned, closed_at in definitions:
        job_id = 'codex-booking-' + uuid.uuid4().hex
        job_ids.append(job_id)
        write_job(job_id, uid, status, pickup, assigned, closed_at)
        jobs.append((job_id, status, pickup))

    for job_id, status, pickup in jobs:
        if status == 'OPEN' or pickup == canceled_unaccepted:
            continue
        body = 'Latest ' + pickup
        message_bodies[status] = body
        age = 1 if pickup == completed else 2 if status == 'CANCELLED' else 3 if status == 'ACCEPTED' else 180
        write_message(job_id, 'last', 'booking-test-driver', body, now - timedelta(minutes=age))

    run('shell', 'am', 'force-stop', 'com.uitmsapu.app')
    run('shell', 'am', 'start', '-n', 'com.uitmsapu.app/.MainActivity')
    root = screen()
    if find(root, 'Profile') is not None:
        tap(find(root, 'Profile'))
        root = wait('Account and availability')
        for _ in range(5):
            if find(root, 'Sign out') is not None:
                tap(find(root, 'Sign out'))
                break
            run('shell', 'input', 'swipe', '500', '2000', '500', '650', '300')
            root = screen()
    tap(find(wait('Get started'), 'Get started'))
    root = wait('Welcome back')
    tap(find(root, 'name@student.uitm.edu.my'))
    run('shell', 'input', 'text', email)
    tap(find(screen(), 'Your password'))
    run('shell', 'input', 'text', password)
    run('shell', 'input', 'keyevent', '4')
    tap(find(screen(), 'Sign in'))
    root = wait('Active booking')
    if find_containing(root, active) is None or find_containing(root, accepted) is None or find_containing(root, canceled) is not None or find_containing(root, completed) is not None:
        raise RuntimeError('Home must show active bookings only')
    print('Home shows active booking and hides canceled/completed history.', flush=True)

    tap(find(root, 'My Booking'))
    root = wait_containing(active)
    for tab in ['Active', 'Canceled', 'Completed']:
        if find(root, tab) is None:
            raise RuntimeError('Missing My Booking tab: ' + tab)
    if find_containing(root, canceled) is not None or find_containing(root, completed) is not None:
        raise RuntimeError('My Booking should open on Active only')
    print('My Booking opens on Active with all three status tabs.', flush=True)

    tap(find(root, 'Canceled'))
    root = wait_containing(canceled)
    if find_containing(root, active) is not None or find_containing(root, completed) is not None:
        raise RuntimeError('Canceled tab contains a booking from another status')
    print('Canceled bookings appear only under Canceled.', flush=True)

    tap(find(root, 'Completed'))
    root = wait_containing(completed)
    if find_containing(root, active) is not None or find_containing(root, canceled) is not None:
        raise RuntimeError('Completed tab contains a booking from another status')
    if find_containing(root, expired) is None:
        raise RuntimeError('Completed history should retain jobs older than two hours')
    print('Completed bookings appear only under Completed.', flush=True)

    expired_chat = find_containing(root, 'View chat for ' + expired)
    tap(expired_chat)
    root = wait('Latest ' + expired)
    print('A completed booking chat remains available from history after two hours.', flush=True)

    back = next((node for node in root.iter('node') if (node.get('text') or '').startswith('<  My Booking')), None)
    tap(back)
    root = wait_containing(completed)
    tap(next((node for node in root.iter('node') if node.get('text') == '‹  Back'), None))
    root = wait('Active booking')

    tap(find(root, 'Chat'))
    root = wait_containing(completed)
    chat_cards = [node for node in root.iter('node') if (node.get('content-desc') or '').startswith('Open ride conversation,')]
    chat_order = [next(p for p in [accepted, canceled, completed] if p in node.get('content-desc', ''))
                  for node in sorted(chat_cards, key=top)]
    if chat_order != [completed, canceled, accepted]:
        raise RuntimeError('Messages must sort by most recent message first: ' + repr(chat_order))
    if find_containing(root, expired) is not None:
        raise RuntimeError('A completed job older than two hours must be hidden from Messages.')
    if find_containing(root, canceled_unaccepted) is not None:
        raise RuntimeError('A canceled job without an accepted driver must be hidden from Messages.')
    print('Messages menu sorts chats by their latest message, newest first.', flush=True)

    tap(find(root, '‹  Back'))
    root = wait('Active booking')
    tap(find(root, 'My Booking'))
    root = wait_containing(active)
    tap(find(root, 'Canceled'))
    root = wait_containing(canceled)
    tap(find(root, 'View chat'))
    root = wait(message_bodies['CANCELLED'])
    if find(root, 'Booking canceled · chat history is read-only.') is None:
        raise RuntimeError('Canceled booking chat must be read-only')
    print('Canceled booking chat history remains readable from My Booking.', flush=True)

    back = next((node for node in root.iter('node') if (node.get('text') or '').startswith('<  My Booking')), None)
    tap(back)
    root = wait_containing(canceled)
    tap(find(root, 'Active'))
    root = wait_containing(active)
    if find_containing(root, canceled) is not None or find_containing(root, completed) is not None:
        raise RuntimeError('Active tab contains a booking from another status')
    print('Active tab remains isolated from canceled/completed history.', flush=True)
finally:
    try:
        root = screen()
        if find(root, 'Profile') is None:
            back = next((node for node in root.iter('node') if (node.get('text') or '').startswith('‹')), None)
            if back is not None:
                tap(back)
                root = screen()
        if find(root, 'Profile') is not None:
            tap(find(root, 'Profile'))
            root = wait('Account and availability')
            for _ in range(5):
                if find(root, 'Sign out') is not None:
                    tap(find(root, 'Sign out'))
                    break
                run('shell', 'input', 'swipe', '500', '2000', '500', '650', '300')
                root = screen()
    except Exception:
        pass
    for job_id in job_ids:
        try:
            request(documents + 'jobs/' + job_id, method='DELETE')
        except RuntimeError:
            pass
    if uid:
        device = run('shell', 'settings', 'get', 'secure', 'android_id').strip()
        try:
            request(f'https://identitytoolkit.googleapis.com/v1/projects/{PROJECT}/accounts:delete', {'localId': uid})
        finally:
            for path in [f'users/{uid}/devices/{device}', f'users/{uid}']:
                try:
                    request(documents + path, method='DELETE')
                except RuntimeError:
                    pass
    print('Temporary My Booking account and jobs cleaned.', flush=True)
