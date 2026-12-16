"""Verify compact QA navigation with Activity resources configured for 200% text."""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess

QA = 'org.openleaf.reader.localreaderqa'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adb', required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--aapt', required=True)
    parser.add_argument('--app', required=True, type=Path)
    parser.add_argument('--test', required=True, type=Path)
    parser.add_argument('--logs', required=True, type=Path)
    args = parser.parse_args()

    def adb(*command, timeout=75):
        return subprocess.check_output([args.adb, '-s', args.serial, *command], timeout=timeout)

    def settings():
        return tuple(adb('shell', 'settings', 'get', 'system', k).strip().decode()
                     for k in ('accelerometer_rotation', 'user_rotation', 'font_scale'))

    for apk, package in ((args.app, QA), (args.test, QA + '.test')):
        info = subprocess.check_output([args.aapt, 'dump', 'badging', apk.name], cwd=apk.parent, timeout=30)
        if not info.startswith(f"package: name='{package}' ".encode()):
            raise SystemExit(f'Unexpected package in {apk}')
        if package.endswith('.test'):
            manifest = subprocess.check_output([args.aapt, 'dump', 'xmltree', apk.name, 'AndroidManifest.xml'], cwd=apk.parent, timeout=30)
            targets = re.findall(rb'android:targetPackage\([^)]*\)="([^"]+)"', manifest)
            if set(targets) != {QA.encode()}:
                raise SystemExit('Unexpected instrumentation target')
        print(f'{package} sha256={hashlib.sha256(apk.read_bytes()).hexdigest()}', flush=True)

    if adb('get-state').strip() != b'device':
        raise SystemExit('Device not ready')
    args.logs.mkdir(parents=True, exist_ok=True)
    before = settings()
    try:
        for apk in (args.app, args.test):
            if b'Success' not in adb('install', '--no-streaming', '-r', str(apk.resolve()), timeout=150):
                raise SystemExit(f'Installation failed: {apk}')
        for case in (1, 2):
            adb('shell', 'am', 'force-stop', QA)
            raw = adb('shell', 'am', 'instrument', '-w', '-r', '-e', 'requestPortrait', 'true', '-e', 'largeText', 'true',
                      QA + '.test/org.openleaf.reader.QingjianNavInstrumentation')
            (args.logs / f'phone-w05-large-text-{case}.log').write_bytes(raw)
            text = raw.decode('utf-8', 'replace')
            print(text, flush=True)
            markers = ('INSTRUMENTATION_CODE: -1', 'INSTRUMENTATION_RESULT: passed=6',
                       'INSTRUMENTATION_RESULT: failed=0', 'INSTRUMENTATION_RESULT: fontScale=2.0',
                       'PASS compact navigation, shelf header and native import route')
            if not all(marker in text for marker in markers):
                raise SystemExit(f'Round {case} did not satisfy the large-text assertions')
    finally:
        try:
            adb('shell', 'am', 'force-stop', QA)
        finally:
            after = settings()
            if before != after:
                raise SystemExit(f'Device-wide settings changed: {before} -> {after}')
            report = f'unchanged accelerometer_rotation={after[0]} user_rotation={after[1]} font_scale={after[2]}\n'
            (args.logs / 'phone-w05-large-text-system-settings.txt').write_text(report, encoding='utf-8')
            print(report, end='', flush=True)


if __name__ == '__main__':
    main()
