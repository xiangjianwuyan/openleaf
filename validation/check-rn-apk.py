"""文件名：check-rn-apk.py
模块：Android 构建验收。职责：核对各包的 JS 字节、ABI 和所需原生库。

默认要求覆盖全部 4 个 ABI（正式分包构建）；传 --abi <abi> 时只校验并覆盖指定 ABI
（用于 -PlocalReaderQa 单 ABI QA 构建，可重复传入多个）。
"""
import argparse
import json
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
ABIS = {'arm64-v8a', 'armeabi-v7a', 'x86', 'x86_64'}
LIBRARIES = {'libappmodules.so', 'libreactnative.so', 'libhermesvm.so', 'libjsi.so',
             'libfbjni.so', 'libc++_shared.so'}


def check(directory, expected_abis=None, *, require_mobi=False):
    """仅在明确要求 MOBI 冒烟时增加解析库，避免更改其他检查的 ABI 契约。"""
    expected = set(expected_abis) if expected_abis else set(ABIS)
    required = LIBRARIES | {'libopenleafmobi.so'} if require_mobi else LIBRARIES
    metadata = json.loads((directory / 'output-metadata.json').read_text(encoding='utf-8'))
    bundle = (ROOT / 'app/src/main/assets/index.android.bundle').read_bytes()
    if not bundle:
        raise ValueError('Empty JS bundle')
    covered = set()
    for entry in metadata['elements']:
        apk = directory / entry['outputFile']
        apis = {f['value'] for f in entry['filters'] if f['filterType'] == 'ABI'} or set(expected)
        with ZipFile(apk) as archive:
            if archive.read('assets/index.android.bundle') != bundle:
                raise ValueError(f'{apk} contains a stale JS bundle')
            lib_abis = {name.split('/')[1] for name in archive.namelist()
                        if name.startswith('lib/') and name.count('/') >= 2}
            unexpected = lib_abis - expected
            if unexpected:
                raise ValueError(f'{apk} contains unexpected ABI(s): {sorted(unexpected)}; expected {sorted(expected)}')
            for abi in sorted(apis):
                for lib in sorted(required):
                    name = f'lib/{abi}/{lib}'
                    try:
                        info = archive.getinfo(name)
                    except KeyError:
                        raise ValueError(f'{apk} is missing {name}') from None
                    if not info.file_size:
                        raise ValueError(f'{apk} contains empty {info.filename}')
        covered.update(apis)
        print(f'{apk.name} OK ({", ".join(sorted(apis))})' + (' + MOBI' if require_mobi else ''))
    if covered != expected:
        raise ValueError(f'Unexpected ABI coverage {sorted(covered)}; expected {sorted(expected)}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', nargs='?', type=Path, default=ROOT / 'app/build/outputs/apk/debug')
    parser.add_argument('--abi', action='append', default=[],
                        help='Expected ABI; repeatable. Omit to require all four ABIs.')
    parser.add_argument('--require-mobi', action='store_true',
                        help='Require a nonempty libopenleafmobi.so for every selected ABI.')
    args = parser.parse_args()
    requested = set(args.abi)
    if requested - ABIS:
        parser.error(f'Unsupported ABI(s): {sorted(requested - ABIS)}; allowed: {sorted(ABIS)}')
    check(args.directory, requested or None, require_mobi=args.require_mobi)
