"""Measure isolated OpenLeaf process-cold shelf launches; never resets app data."""
import argparse
import hashlib
import re
import statistics
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

QA = 'org.openleaf.reader.localreaderqa'
MAIN = QA + '/org.openleaf.reader.MainActivity'


def require(ok, reason):
    if not ok:
        raise SystemExit(reason)


def field(text, name, pattern):
    match = re.search(rf'^{name}: ({pattern})\s*$', text, re.MULTILINE)
    require(match is not None, f'Missing or invalid {name}: {text}')
    return match[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adb', default='adb')
    parser.add_argument('--serial', required=True)
    parser.add_argument('--apk', required=True, type=Path)
    args = parser.parse_args()

    def adb(*cmd, allow_no_pid=False):
        result = subprocess.run([args.adb, '-s', args.serial, *cmd], timeout=35, capture_output=True)
        if allow_no_pid and result.returncode == 1 and not result.stdout and not result.stderr:
            return ''
        require(result.returncode == 0, f'ADB failed for {cmd!r}: {result.stderr!r} {result.stdout!r}')
        return result.stdout.decode('utf-8', 'replace').strip()

    require(adb('get-state') == 'device', 'Device not ready')
    pkg = adb('shell', 'pm', 'path', QA)
    require(len(pkg.splitlines()) == 1 and pkg.startswith('package:/') and pkg.endswith('/base.apk'),
            f'Expected one isolated application APK: {pkg}')
    sha = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    require(adb('shell', 'sha256sum', pkg[len('package:'):]).split()[0] == sha, 'Installed APK differs from the requested artifact')
    print(f'APK sha256={sha} API={adb("shell", "getprop", "ro.build.version.sdk")}', flush=True)
    times = []
    try:
        for sample in range(1, 6):
            adb('shell', 'am', 'force-stop', QA)
            require(not adb('shell', 'pidof', QA, allow_no_pid=True), 'QA process still alive before launch')
            start = adb('shell', 'am', 'start', '-W', '-n', MAIN)
            field(start, 'Status', 'ok')
            field(start, 'LaunchState', 'COLD')
            field(start, 'Activity', re.escape(MAIN))
            total = int(field(start, 'TotalTime', r'[0-9]+'))
            require(total > 0, f'Invalid launch duration: {start}')
            pid = adb('shell', 'pidof', QA)
            require(pid.isdecimal(), f'Expected one QA process: {pid}')
            raw = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
            begin, end = raw.find('<hierarchy'), raw.find('</hierarchy>')
            require(begin >= 0 and end > begin, f'No UI hierarchy: {raw}')
            tree = ET.fromstring(raw[begin:end + len('</hierarchy>')])
            top = tree.find('node')
            require(top is not None and top.get('package') == QA, 'QA is not in the foreground')
            require(any(n.get('content-desc') == '导入本机书籍' and n.get('clickable') == 'true'
                        and n.get('enabled') == 'true' for n in top.iter('node')), 'Shelf import action not available')
            require(adb('shell', 'pidof', QA) == pid, 'QA restarted before the shelf check')
            times.append(total)
            print(f'PASS {sample}/5: COLD pid={pid} rotation={tree.get("rotation")} TotalTime={total}ms shelf import available', flush=True)
    finally:
        adb('shell', 'am', 'force-stop', QA)
    print(f'PASS cold shelf: n={len(times)} samples_ms={times} median_ms={statistics.median(times)} max_ms={max(times)}')


if __name__ == '__main__':
    main()
