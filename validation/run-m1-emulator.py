"""Run isolated M1 Android acceptance suites on a booted emulator, never a phone."""

import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
from uuid import uuid4


PACKAGE = 'org.openleaf.reader.localreaderqa'
EXACT_EPUB = '5fbce6bcd1bf723c846d69a26a2d8234cb098cc330382f06b80c385ddc505ae6'
SUITES = ('AudioFocusReliabilityInstrumentation', 'AiReaderCancellationInstrumentation',
          'EpubOptimizationInstrumentation', 'RealEpubLayoutInstrumentation')
SOURCE = Path(__file__).resolve().parents[1]


def instrumentation_passed(code, text, suite=None):
    lines = text.splitlines()
    if suite in ('AiReaderCancellationInstrumentation', 'EpubOptimizationInstrumentation'):
        if [line for line in lines if line.startswith('INSTRUMENTATION_RESULT: passed=')] != [
                'INSTRUMENTATION_RESULT: passed=4']:
            return False
    if suite == 'RealEpubLayoutInstrumentation' and not any(
            'RESULT completed=11 chapter-font combinations failed=0 verify=true' in line for line in lines):
        return False
    if suite == 'AudioFocusReliabilityInstrumentation' and not any(
            'PASS audio focus denial, transient regain, manual pause and stale gain' in line for line in lines):
        return False
    return (code == 0 and lines.count('INSTRUMENTATION_CODE: -1') == 1
            and [line for line in lines if line.startswith('INSTRUMENTATION_RESULT: failed=')]
            == ['INSTRUMENTATION_RESULT: failed=0']
            and not any(line.startswith(('INSTRUMENTATION_FAILED:', 'INSTRUMENTATION_ABORTED:',
                                         'INSTRUMENTATION_RESULT: shortMsg=')) for line in lines))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True, help='emulator-NNNN; no automatic device selection')
    parser.add_argument('--avd-name', required=True, help='expected name of the dedicated QA AVD')
    parser.add_argument('--adb', default='adb', help='platform-tools adb executable')
    parser.add_argument('--app-apk', type=Path, help='prebuilt QA APK (requires --test-apk)')
    parser.add_argument('--test-apk', type=Path, help='matching QA instrumentation APK (requires --app-apk)')
    parser.add_argument('--suite', choices=SUITES, action='append', help='repeat to select fewer than all suites')
    parser.add_argument('--epub', type=Path, help='exact specified EPUB, needed for RealEpubLayoutInstrumentation')
    parser.add_argument('--logs', type=Path, required=True, help='a new directory for per-suite logs')
    args = parser.parse_args()
    if not re.fullmatch(r'emulator-[0-9]+', args.serial):
        parser.error('--serial must identify an Android Emulator (emulator-NNNN)')
    suites = tuple(dict.fromkeys(args.suite or SUITES))
    apks = SOURCE / 'app/build/outputs/apk'
    if (args.app_apk is None) != (args.test_apk is None):
        parser.error('--app-apk and --test-apk must be supplied together')
    app = args.app_apk or apks / 'debug/app-debug.apk'
    test = args.test_apk or apks / 'androidTest/debug/app-debug-androidTest.apk'
    if 'RealEpubLayoutInstrumentation' in suites:
        if args.epub is None:
            parser.error('--epub is required for RealEpubLayoutInstrumentation')
        with args.epub.open('rb') as stream:
            if hashlib.file_digest(stream, 'sha256').hexdigest() != EXACT_EPUB:
                parser.error('--epub does not match the expected SHA-256')
    args.logs.mkdir(parents=True, exist_ok=False)
    temp = args.logs.resolve() / 'adb-temp'
    temp.mkdir()
    env = dict(os.environ, TMP=str(temp), TEMP=str(temp))

    def adb(*command, timeout=20, stdin=None, check=True):
        result = subprocess.run([args.adb, '-s', args.serial, *command], env=env,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                stdin=stdin, timeout=timeout)
        text = result.stdout.decode('utf-8', errors='replace')
        if check and result.returncode:
            raise RuntimeError(f'adb {command[0]} exited {result.returncode}: {text.strip()}')
        return result.returncode, text

    # Check both serial and guest identity before touching APKs or files.
    state_code, state = adb('get-state', check=False)
    if state_code or state.strip() != 'device':
        raise RuntimeError(f'selected emulator is not online: {state.strip()}')
    if adb('shell', 'getprop', 'ro.kernel.qemu')[1].strip() != '1':
        raise RuntimeError('selected target is not an emulator guest')
    if adb('shell', 'getprop', 'sys.boot_completed')[1].strip() != '1':
        raise RuntimeError('selected emulator has not completed boot')
    name = adb('emu', 'avd', 'name')[1].splitlines()
    if not name or name[0].strip() != args.avd_name:
        raise RuntimeError('connected emulator does not match the specified QA AVD name')
    if not app.is_file() or not test.is_file():
        raise RuntimeError('build the matching QA app/test APKs with -PlocalReaderQa first')
    # Inspect the two artifacts on the host before either install; filenames alone are not proof.
    sdk = next((Path(value) for value in (os.environ.get('ANDROID_HOME'), os.environ.get('ANDROID_SDK_ROOT'))
                if value), None)
    if sdk is None:
        raise RuntimeError('ANDROID_HOME or ANDROID_SDK_ROOT must identify the SDK for APK identity verification')
    aapt_name = 'aapt.exe' if os.name == 'nt' else 'aapt'
    aapt = next((p for p in sorted(sdk.glob(f'build-tools/*/{aapt_name}'), reverse=True) if p.is_file()), None)
    if aapt is None:
        raise RuntimeError('Android SDK build-tools aapt is unavailable')
    for apk, identity in ((app, PACKAGE), (test, PACKAGE + '.test')):
        info = subprocess.check_output([str(aapt.resolve()), 'dump', 'badging', apk.name],
                                       cwd=apk.resolve().parent, timeout=30)
        if not info.startswith(f"package: name='{identity}' ".encode()):
            raise RuntimeError(f'refusing to install APK with unexpected application ID: {apk.name}')
    metadata = [f'serial={args.serial}', f'avd={args.avd_name}',
                'api=' + adb('shell', 'getprop', 'ro.build.version.sdk')[1].strip()]
    for label, apk in (('app', app), ('test', test)):
        with apk.open('rb') as stream:
            metadata.append(f'{label}_sha256={hashlib.file_digest(stream, "sha256").hexdigest()}')
    if 'RealEpubLayoutInstrumentation' in suites:
        metadata.append(f'epub_sha256={EXACT_EPUB}')
    (args.logs / 'run-info.txt').write_text('\n'.join(metadata) + '\n', encoding='utf-8')
    for apk in (app, test):
        adb('install', '--no-streaming', '-r', str(apk), timeout=120)
    listed = adb('shell', 'pm', 'list', 'instrumentation', PACKAGE)[1]
    missing = [suite for suite in suites if f'{PACKAGE}.test/org.openleaf.reader.{suite} (target={PACKAGE})' not in listed]
    if missing:
        raise RuntimeError('missing QA runners: ' + ', '.join(missing))

    staged = False
    input_name = f'epub-layout-qa-{uuid4().hex}.epub'
    remote_epub = 'files/' + input_name
    timed_out = False
    failures = 0
    try:
        if 'RealEpubLayoutInstrumentation' in suites:
            # Unique path and noclobber avoid replacing any previously staged tests.
            with args.epub.open('rb') as stream:
                adb('exec-in', f"run-as {PACKAGE} sh -c 'mkdir -p files && set -C && cat > {remote_epub}'",
                    stdin=stream, timeout=120)
            staged = True
        for suite in suites:
            command = ['shell', 'am', 'instrument', '-w', '-r']
            if suite == 'RealEpubLayoutInstrumentation':
                command += ['-e', 'privateInput', 'true', '-e', 'sha256', EXACT_EPUB,
                            '-e', 'inputName', input_name, '-e', 'mode', 'after', '-e', 'verify', 'true']
            command += [f'{PACKAGE}.test/org.openleaf.reader.{suite}']
            try:
                code, output = adb(*command, timeout=240, check=False)
            except subprocess.TimeoutExpired as error:
                code = -1
                timed_out = True
                output = (error.output or b'').decode('utf-8', errors='replace') + '\nHost deadline exceeded.\n'
            log = args.logs / f'{suite}.log'
            log.write_text(output, encoding='utf-8')
            passed = instrumentation_passed(code, output, suite)
            failures += not passed
            print(f'{"PASS" if passed else "FAIL"} {suite}: {log}', flush=True)
            if code == -1:
                break  # Do not overlap with a guest test that may still be running.
    finally:
        if staged and not timed_out:
            adb('shell', 'run-as', PACKAGE, 'rm', remote_epub)
        elif staged:
            print('Kept the QA EPUB fixture because a guest test may still be running.', file=sys.stderr)
    if failures:
        return 1
    print(f'PASS {len(suites)}/{len(suites)} emulator suites', flush=True)
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (OSError, RuntimeError, subprocess.SubprocessError) as error:
        sys.exit(f'Emulator acceptance stopped: {error}')
