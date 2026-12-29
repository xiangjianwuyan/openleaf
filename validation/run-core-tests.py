#!/usr/bin/env python3
"""Run pure-JVM regressions with a bounded heap, per-test timeout and JSON evidence."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--java-home', default=os.environ.get('JAVA_HOME'))
    parser.add_argument('--timeout', type=int, default=120)
    parser.add_argument('--output-dir', default='build/core-baseline',
                        help='Workspace-relative directory for classes, logs and results.json')
    parser.add_argument('--exclude', action='append', default=[],
                        help='Additional test filename to exclude (repeatable)')
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    output_arg = Path(args.output_dir)
    output = output_arg if output_arg.is_absolute() else root / output_arg
    try:
        output = root / output.resolve().relative_to(root.resolve())
    except ValueError:
        parser.error('--output-dir must be inside the workspace')
    classes = output / 'classes'
    logs = output / 'logs'
    relative_tmp = (output / 'tmp').relative_to(root).as_posix()
    classes.mkdir(parents=True, exist_ok=True)
    logs.mkdir(parents=True, exist_ok=True)
    (output / 'tmp').mkdir(parents=True, exist_ok=True)
    suffix = '.exe' if os.name == 'nt' else ''
    def executable(name):
        candidate = Path(args.java_home) / 'bin' / (name + suffix) if args.java_home else shutil.which(name)
        if not candidate or not Path(candidate).is_file():
            parser.error('Set JAVA_HOME or --java-home to a JDK 17 or newer installation')
        return str(candidate)
    java, javac = executable('java'), executable('javac')
    tests = sorted((root / 'core-tests').glob('*Test.java'))
    excluded = {'CatalogProtocolTest.java': 'Uses Android runtime and org.json; run its Android checks separately'}
    for name in args.exclude:
        excluded[name] = 'Environment-bound pre-existing baseline failure; run its anchored checks separately'
    tests = [p for p in tests if p.name not in excluded]
    if not tests:
        parser.error('No core tests discovered after exclusions')
    sources = sorted((root / 'app/src/main/java/org/openleaf/reader/core').glob('*.java'))
    sources += [root / 'app/src/main/java/org/openleaf/reader' / (name + '.java')
                for name in ('LocalTextDocument', 'ExtensionPackTextReport', 'ReaderPaging',
                             'ExtensionPackBoundary', 'EpubPageLayout')]
    sources += sorted(p for p in (root / 'core-tests').glob('*Probe.java') if p.name != 'StyleDraftProbe.java')
    sources += tests
    dependencies = [Path('app/libs/re2j-1.8.jar'), Path('app/libs/jsoup-1.24.1.jar')]
    for dependency in dependencies:
        if not (root / dependency).is_file():
            parser.error(f'Missing test dependency: {dependency}')
    relative_classes = classes.relative_to(root).as_posix()
    classpath = os.pathsep.join(d.as_posix() for d in dependencies)
    compile_args = ['-encoding', 'UTF-8', '--release', '17', '-cp', classpath, '-d', relative_classes]
    compile_args += [p.relative_to(root).as_posix() for p in sources]
    argfile = output / 'javac.args'
    argfile.write_text('\n'.join('"' + value + '"' for value in compile_args), encoding='utf-8')
    compiled = subprocess.run([javac, '@' + argfile.relative_to(root).as_posix()], cwd=root,
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=120)
    (logs / 'compile.log').write_bytes(compiled.stdout)
    evidence = {'java': subprocess.run([java, '-version'], stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout.decode('utf-8', 'replace'),
                'excluded': excluded, 'compileExit': compiled.returncode, 'results': []}
    if compiled.returncode:
        print(compiled.stdout.decode('utf-8', 'replace'))
        (output / 'results.json').write_text(json.dumps(evidence, ensure_ascii=False, indent=2), encoding='utf-8')
        return 2
    classpath = os.pathsep.join((relative_classes, *(d.as_posix() for d in dependencies)))
    for test in tests:
        package = re.search(r'^package\s+([\w.]+)\s*;', test.read_text(encoding='utf-8-sig'), re.MULTILINE)
        name = (package.group(1) + '.' if package else '') + test.stem
        heap = '32m' if test.stem == 'TextChapterIndexerBoundsTest' else '768m'
        command = [java, '-Xmx' + heap, '-Djava.io.tmpdir=' + relative_tmp,
                   '-Djdk.xml.maxElementDepth=512', '-Djdk.xml.maxGeneralEntitySizeLimit=0', '-cp', classpath, name]
        started = time.monotonic()
        try:
            result = subprocess.run(command, cwd=root, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=args.timeout)
            code, data = result.returncode, result.stdout
        except subprocess.TimeoutExpired as error:
            code, data = -1, (error.stdout or b'') + b'\nPER-TEST TIMEOUT\n'
        (logs / (test.stem + '.log')).write_bytes(data)
        evidence['results'].append({'test': name, 'exitCode': code, 'seconds': round(time.monotonic() - started, 3)})
        print(('PASS ' if code == 0 else 'FAIL ') + name, flush=True)
    evidence['passed'] = sum(row['exitCode'] == 0 for row in evidence['results'])
    evidence['failed'] = len(tests) - evidence['passed']
    (output / 'results.json').write_text(json.dumps(evidence, ensure_ascii=False, indent=2), encoding='utf-8')
    print('RESULT PASS={passed} FAIL={failed} TOTAL='.format(**evidence) + str(len(tests)))
    return 1 if evidence['failed'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
