"""Validate the TXT More/Extensions split on the isolated Android QA package."""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess

QA = 'org.openleaf.reader.localreaderqa'


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for name in ('adb', 'serial', 'aapt'):
        p.add_argument('--' + name, required=True)
    for name in ('app', 'test', 'logs'):
        p.add_argument('--' + name, required=True, type=Path)
    args = p.parse_args()

    def adb(*cmd, timeout=100):
        return subprocess.check_output([args.adb, '-s', args.serial, *cmd], timeout=timeout)

    for apk, package in ((args.app, QA), (args.test, QA + '.test')):
        def dump(kind, *rest):
            return subprocess.check_output([args.aapt, 'dump', kind, apk.name, *rest], cwd=apk.parent, timeout=30)
        if not dump('badging').startswith(f"package: name='{package}' ".encode()):
            raise SystemExit(f'Unexpected package in {apk}')
        if package.endswith('.test') and set(re.findall(rb'android:targetPackage\([^)]*\)="([^"]+)"',
                dump('xmltree', 'AndroidManifest.xml'))) != {QA.encode()}:
            raise SystemExit('Unexpected instrumentation target')
        print(f'{package} sha256={hashlib.sha256(apk.read_bytes()).hexdigest()}', flush=True)

    if adb('get-state').strip() != b'device':
        raise SystemExit('Device not ready')
    args.logs.mkdir(parents=True, exist_ok=True)
    for apk in (args.app, args.test):
        if b'Success' not in adb('install', '--no-streaming', '-r', str(apk.resolve()), timeout=150):
            raise SystemExit(f'Installation failed: {apk}')
    for case in (1, 2):
        adb('shell', 'am', 'force-stop', QA)
        raw = adb('shell', 'am', 'instrument', '-w', '-r',
                  QA + '.test/org.openleaf.reader.TxtTypographyInstrumentation')
        (args.logs / f'phone-reader-menu-split-{case}.log').write_bytes(raw)
        print(raw.decode('utf-8', 'replace'), flush=True)
        markers = (b'INSTRUMENTATION_CODE: -1', b'INSTRUMENTATION_RESULT: passed=5',
                   b'INSTRUMENTATION_RESULT: failed=0', b'PASS More and Extensions are disjoint')
        if not all(marker in raw for marker in markers):
            raise SystemExit(f'Round {case} failed the TXT reader menu or regression assertions')


if __name__ == '__main__':
    main()
