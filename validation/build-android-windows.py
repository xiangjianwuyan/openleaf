"""Run OpenLeaf's Android checks, aliasing profile paths only when needed."""
import argparse
from contextlib import contextmanager
import os
from pathlib import Path
import subprocess


@contextmanager
def profile_alias(profile):
    # Same temporary subst technique as the Venera JNI build. Never replace an existing drive.
    for letter in 'YXWVUTSRQZ':
        drive = letter + ':'
        if Path(drive + '/').exists():
            continue
        if subprocess.run(['subst', drive, str(profile)], capture_output=True).returncode:
            continue
        try:
            yield Path(drive + '/')
        finally:
            subprocess.run(['subst', drive, '/D'], check=True)
        return
    raise RuntimeError('Could not create a temporary drive alias for the Windows user profile')


def needs_profile_alias(root, env, profile):
    """Return whether a Gradle input path contains non-ASCII characters."""
    paths = [root]
    path_keys = ('JAVA_HOME', 'ANDROID_HOME', 'ANDROID_SDK_ROOT',
                 'GRADLE_USER_HOME', 'ANDROID_USER_HOME', 'TEMP', 'TMP')
    paths.extend(Path(env[key]) for key in path_keys if env.get(key))
    if not env.get('GRADLE_USER_HOME'):
        paths.append(profile / '.gradle')
    return any(not str(path).isascii() for path in paths)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--qa', action='store_true', help='Build the isolated localReaderQa debug APK')
    parser.add_argument('--android-test', action='store_true',
                        help='Build the isolated QA app and Android instrumentation APK')
    args = parser.parse_args()
    if os.name != 'nt':
        parser.error('Windows only. Use ./gradlew on other platforms.')
    root = Path(__file__).resolve().parents[1]
    profile = Path(os.environ['USERPROFILE'])
    if args.android_test:
        tasks = ['-PlocalReaderQa', ':app:assembleDebug', ':app:assembleDebugAndroidTest']
    elif args.qa:
        tasks = ['-PlocalReaderQa', ':app:assembleDebug']
    else:
        tasks = [':app:assembleDebug', ':app:testDebugUnitTest', ':app:lintDebug']
    env = os.environ.copy()
    env.setdefault('GRADLE_USER_HOME', str(profile / '.gradle'))
    env.setdefault('ANDROID_USER_HOME', str(profile / '.android'))
    command = [r'.\gradlew.bat', '--no-daemon', *tasks, '--console=plain']
    if not needs_profile_alias(root, env, profile):
        return subprocess.run(command, cwd=root, env=env).returncode

    with profile_alias(profile) as alias:
        def mapped(path):
            return alias / path.relative_to(profile) if path.is_relative_to(profile) else path

        for key in ('USERPROFILE', 'JAVA_HOME', 'ANDROID_HOME', 'ANDROID_SDK_ROOT',
                    'GRADLE_USER_HOME', 'ANDROID_USER_HOME', 'TEMP', 'TMP'):
            if env.get(key):
                env[key] = str(mapped(Path(env[key])))
        # Do not leave a daemon using a drive name that is released after the build.
        return subprocess.run(command, cwd=mapped(root), env=env).returncode


if __name__ == '__main__':
    raise SystemExit(main())
