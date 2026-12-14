"""Build the four Android JNI binaries from the vendored QuickJS source (NDK r27)."""
import argparse
from contextlib import contextmanager
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent
NDK_VERSION = '27.0.12077973'
TARGETS = {
    'arm64-v8a': 'aarch64-linux-android26',
    'armeabi-v7a': 'armv7a-linux-androideabi26',
    'x86': 'i686-linux-android26',
    'x86_64': 'x86_64-linux-android26',
}
SOURCES = ['sandbox.c', 'quickjs/quickjs.c', 'quickjs/libregexp.c',
           'quickjs/libunicode.c', 'quickjs/cutils.c', 'quickjs/dtoa.c']


@contextmanager
def tool_root(ndk):
    if os.name != 'nt' or str(ndk).isascii():
        yield ndk
        return
    # Native Clang/LLD paths on Windows must be ASCII. A temporary DOS drive
    # alias redirects only this build's tool paths without copying the SDK.
    for letter in 'ZYXWVUTSRQ':
        drive = Path(f'{letter}:\\')
        if drive.exists():
            continue
        result = subprocess.run(['subst', f'{letter}:', str(ndk)], capture_output=True)
        if result.returncode:
            continue
        try:
            yield drive
        finally:
            subprocess.run(['subst', f'{letter}:', '/D'], check=True)
        return
    raise RuntimeError('Unable to map the NDK to an ASCII drive')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('ndk', type=Path, help=f'Path to Android NDK {NDK_VERSION}')
    parser.add_argument('--output', type=Path, default=ROOT / 'prebuilt')
    opt = parser.parse_args()
    ndk = opt.ndk.resolve(strict=True)
    props = (ndk / 'source.properties').read_text(encoding='utf-8').splitlines()
    revision = [line.split('=', 1)[1].strip() for line in props if line.startswith('Pkg.Revision')]
    if revision != [NDK_VERSION]:
        raise RuntimeError(f'Expected NDK {NDK_VERSION}, got {revision}')
    with tool_root(ndk) as alias, tempfile.TemporaryDirectory(dir=ROOT) as scratch:
        platform = 'windows-x86_64' if os.name == 'nt' else ('darwin-x86_64' if os.uname().sysname == 'Darwin' else 'linux-x86_64')
        llvm = alias / 'toolchains/llvm/prebuilt' / platform
        clang = llvm / ('bin/clang.exe' if os.name == 'nt' else 'bin/clang')
        resources = list((llvm / 'lib/clang').iterdir())
        if len(resources) != 1:
            raise RuntimeError('Expected exactly one Clang resource directory')
        for abi, target in TARGETS.items():
            staged = Path(scratch) / (abi + '.so')
            output_dir = opt.output.resolve() / abi
            output_dir.mkdir(parents=True, exist_ok=True)
            driver = [str(clang), '--target=' + target, '--sysroot=' + str(llvm / 'sysroot'),
                      '-resource-dir', str(resources[0]), '-B' + str(llvm / 'bin')]
            if abi == 'x86':
                # Android's 32-bit x86 sysroot uses i686-linux-android (not i386).
                driver.extend(['-isystem', str(llvm / 'sysroot/usr/include/i686-linux-android')])
            objects = []
            for src in SOURCES:
                obj = str((Path(scratch) / (Path(src).stem + '.o')).relative_to(ROOT))
                subprocess.run([*driver, '-std=gnu11', '-O2', '-D_GNU_SOURCE',
                                '-DCONFIG_VERSION="2025-09-13"', '-fvisibility=hidden', '-fPIC',
                                '-c', src, '-o', obj], cwd=ROOT, check=True)
                objects.append(obj)
            subprocess.run([*driver, '-shared', '-Wl,-z,max-page-size=16384', '-Wl,--strip-all',
                            '-Wl,--build-id=sha1', '-Wl,-soname,libopenleafvenera.so',
                            '-Wl,--no-undefined', '-o', str(staged.relative_to(ROOT)), *objects, '-lm'],
                           cwd=ROOT, check=True)
            os.replace(staged, output_dir / 'libopenleafvenera.so')
            print(abi, (output_dir / 'libopenleafvenera.so').stat().st_size, flush=True)


if __name__ == '__main__':
    main()
