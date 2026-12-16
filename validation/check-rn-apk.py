"""Verify that each debug APK contains the current JS bundle and its native runtime."""
import argparse
import json
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
ABIS = {'arm64-v8a', 'armeabi-v7a', 'x86', 'x86_64'}
LIBRARIES = {'libappmodules.so', 'libreactnative.so', 'libhermesvm.so', 'libjsi.so',
             'libfbjni.so', 'libc++_shared.so'}


def check(directory):
    metadata = json.loads((directory / 'output-metadata.json').read_text(encoding='utf-8'))
    bundle = (ROOT / 'app/src/main/assets/index.android.bundle').read_bytes()
    if not bundle:
        raise ValueError('Empty JS bundle')
    covered = set()
    for entry in metadata['elements']:
        apk = directory / entry['outputFile']
        abis = {f['value'] for f in entry['filters'] if f['filterType'] == 'ABI'} or ABIS
        with ZipFile(apk) as archive:
            if archive.read('assets/index.android.bundle') != bundle:
                raise ValueError(f'{apk} contains a stale JS bundle')
            for abi in sorted(abis):
                for lib in sorted(LIBRARIES):
                    info = archive.getinfo(f'lib/{abi}/{lib}')
                    if not info.file_size:
                        raise ValueError(f'{apk} contains empty {info.filename}')
        covered.update(abis)
        print(f'{apk.name} OK ({", ".join(sorted(abis))})')
    if covered != ABIS:
        raise ValueError(f'Unexpected ABI coverage {sorted(covered)}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', nargs='?', type=Path, default=ROOT / 'app/build/outputs/apk/debug')
    check(parser.parse_args().directory)
