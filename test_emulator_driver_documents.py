"""Exercise driver documents on the isolated QA AVD with disposable data."""
from pathlib import Path
prefix = Path('test_emulator_account_feedback.py').read_text(encoding='utf8').split("if not run('emu', 'avd', 'name')")[0]
exec(compile(prefix, 'test_emulator_account_feedback.py', 'exec'))
if not run('emu', 'avd', 'name').startswith('UiTMSapuQA_'):
    raise RuntimeError('Requires isolated QA emulator')
uid = None
remote_photo = None
try:
    email = 'codex-' + uuid.uuid4().hex + '@student.uitm.edu.my'
    password = uuid.uuid4().hex + 'Aa1!'
    account = checked(req(auth + f'projects/{PROJECT}/accounts?key=' + key,
        {'email': email, 'password': password, 'emailVerified': True, 'displayName': 'Sapu QA'}, admin), 'Create test account')
    uid = account['localId']
    seed('users/' + uid, name='Sapu QA', role='Student', online=False, campus='Tapah',
         faculty='Computer and Mathematical Sciences', vehicle='Test car', plate='QA1234', vehicleType='car', photo='test')
    docpath = 'users/' + uid + '/private/driver'
    paths.append(docpath)
    checked(req(base + '/' + docpath, {'fields': {
        'licenseNumber': {'stringValue': 'TEST123'},
        'licenseExpiry': {'timestampValue': '2099-01-01T15:59:59Z'},
        'stickerPhoto': {'stringValue': 'dGVzdA=='}}}, admin, 'PATCH'), 'Seed documents')
    run('shell', 'pm', 'clear', 'com.uitmsapu.app')
    run('shell', 'pm', 'grant', 'com.uitmsapu.app', 'android.permission.POST_NOTIFICATIONS')
    run('shell', 'am', 'start', '-W', '-S', '-f', '0x10008000', '-n', 'com.uitmsapu.app/.MainActivity')
    login(email, password)
    click('Profile')
    click('Driver licence and UiTM sticker', True)
    wait_for('Driver documents')
    wait_for('TEST123', True)
    print('Private licence details loaded in profile.', flush=True)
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
    click('Choose sticker photo', True)
    tap(wait_for(photo_name, timeout=30))
    wait_for('Sticker photo selected. Save your documents.', True)
    click('Save driver documents', True)
    end = time.monotonic() + 30
    while time.monotonic() < end:
        saved = checked(req(base + '/' + docpath, token=admin, method='GET'), 'Read saved documents')
        if saved['fields']['stickerPhoto']['stringValue'] != 'dGVzdA==': break
        time.sleep(1)
    else: raise RuntimeError('Sticker was not saved')
    print('Sticker selected, previewed and saved through Android.', flush=True)
    run('shell', 'input', 'keyevent', '4')
    wait_for('What do you need?')
    click('Driver')
    click('Go online', True)
    wait_for('Go offline', timeout=30)
    saved_profile = checked(req(base + '/users/' + uid, token=admin, method='GET'), 'Read driver availability')
    assert saved_profile['fields']['online']['booleanValue'] is True
    print('Driver went online with the saved documents.', flush=True)
finally:
    run('shell', 'am', 'force-stop', 'com.uitmsapu.app')
    if remote_photo: run('shell', 'rm', '-f', remote_photo)
    if uid:
        for collection in ['users/' + uid + '/devices']:
            code, result = req(base + '/' + collection, token=admin, method='GET')
            if code == 200:
                for document in result.get('documents', []): paths.append(document['name'].split('/documents/', 1)[1])
        for path in reversed(paths): req(base + '/' + path, token=admin, method='DELETE')
        req(auth + f'projects/{PROJECT}/accounts:delete', {'localId': uid}, admin)
    print('QA fixtures cleaned.', flush=True)
