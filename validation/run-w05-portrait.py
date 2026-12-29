from pathlib import Path
import hashlib
import os
import re
import subprocess

root = Path.cwd()
source = root / '.work/openleaf-0.71.0-epub-optimized/source'
sdk = root / '.tools/android-sdk'
adb_path = sdk / 'platform-tools/adb.exe'
aapt = next(sdk.glob('build-tools/*/aapt.exe'))
temp = root / '.work/openleaf-adb-temp'
env = dict(os.environ, TMP=str(temp), TEMP=str(temp))
qa = 'org.openleaf.reader.localreaderqa'
base = root / 'deliverables/openleaf-0.71.0-m2-w05-sidebar-qa.apk'
assert hashlib.sha256(base.read_bytes()).hexdigest() == '8fc4a75e5a9ce7d43396d72d3f0546fdfa94396218208f5aa2e95dcf6419b109'
test_apk = source / 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'


def adb(*args, timeout=60):
    return subprocess.check_output([str(adb_path), '-s', '74e7d510', *args], timeout=timeout, stderr=subprocess.STDOUT, env=env)


def config():
    return tuple(adb('shell', 'settings', 'get', 'system', key).strip()
                 for key in ('accelerometer_rotation', 'user_rotation', 'font_scale'))


assert adb('get-state').strip() == b'device'
initial = config()
for apk, pkg in ((base, qa), (test_apk, qa + '.test')):
    info = subprocess.check_output([str(aapt), 'dump', 'badging', apk.name], cwd=apk.parent, timeout=30)
    assert info.startswith(f"package: name='{pkg}' ".encode()), 'Only isolated QA packages may be installed'
    if pkg.endswith('.test'):
        manifest = subprocess.check_output([str(aapt), 'dump', 'xmltree', apk.name, 'AndroidManifest.xml'], cwd=apk.parent, timeout=30)
        targets = re.findall(rb'android:targetPackage\([^)]*\)="([^"]+)"', manifest)
        assert targets and set(targets) == {qa.encode()}, f'Unexpected instrumentation targets: {targets!r}'
    print(f'{pkg} sha256={hashlib.sha256(apk.read_bytes()).hexdigest()}', flush=True)
    print(adb('install', '--no-streaming', '-r', str(apk), timeout=150).decode('utf-8', 'replace'), flush=True)

try:
    for case in (1, 2):
        adb('shell', 'am', 'force-stop', qa)
        output = adb('shell', 'am', 'instrument', '-w', '-r', '-e', 'requestPortrait', 'true',
                     qa + '.test/org.openleaf.reader.QingjianNavInstrumentation', timeout=75)
        log = root / f'diagnostics/openleaf-shelf/phone-w05-portrait-{case}.log'
        log.write_bytes(output)
        text = output.decode('utf-8', 'replace')
        print(text, flush=True)
        viewport = re.search(r'INSTRUMENTATION_RESULT: viewport=(\d+)x(\d+)dp orientation=1\s', text)
        assert viewport and int(viewport[1]) < 720 and int(viewport[1]) < int(viewport[2]), 'Missing compact portrait evidence'
        assert all(marker in text for marker in ('INSTRUMENTATION_CODE: -1', 'INSTRUMENTATION_RESULT: passed=6',
                                                 'INSTRUMENTATION_RESULT: failed=0', 'PASS compact navigation, shelf header and native import route'))
finally:
    adb('shell', 'am', 'force-stop', qa)
    final = config()
    assert initial == final, f'Device-wide settings changed: {initial} versus {final}'
    report = f'unchanged accelerometer_rotation={final[0].decode()} user_rotation={final[1].decode()} font_scale={final[2].decode()}\n'
    (root / 'diagnostics/openleaf-shelf/phone-w05-portrait-system-settings.txt').write_text(report, encoding='utf-8')
    print(report, flush=True)
