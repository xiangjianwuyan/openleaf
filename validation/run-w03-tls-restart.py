"""Verify W03 by force-stopping an isolated QA app during a local TLS response."""
import argparse
import base64
from datetime import datetime, timedelta, timezone
import ipaddress
import os
from pathlib import Path
import queue
import socket
import ssl
import subprocess
import tempfile
import threading
import time
import uuid

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID

QA = 'org.openleaf.reader.localreaderqa'
RUNNER = QA + '.test/org.openleaf.reader.OpdsRestartInstrumentation'


def verify(condition, message):
    if not condition:
        raise RuntimeError(message)


def local_tls(directory):
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, 'OpenLeaf QA loopback')])
    now = datetime.now(timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
            .serial_number(x509.random_serial_number()).not_valid_before(now - timedelta(days=1))
            .not_valid_after(now + timedelta(days=1))
            .add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address('127.0.0.1'))]), False)
            .sign(key, hashes.SHA256()))
    cert_path, key_path = directory / 'cert.pem', directory / 'key.pem'
    cert_path.write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    key_path.write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                          serialization.NoEncryption()))
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(cert_path, key_path)
    return context, base64.b64encode(cert.public_bytes(serialization.Encoding.DER)).decode('ascii')


def serve(listener, tls, ident, body, replacement, evidence):
    prefix = len(body) // 2

    def full(conn, payload, tag):
        conn.sendall((f'HTTP/1.1 200 OK\r\nContent-Length: {len(payload)}\r\n'
                      f'ETag: "{tag}"\r\nConnection: close\r\n\r\n').encode() + payload)

    try:
        for phase in range(3 if replacement is not None else 2):
            raw, _ = listener.accept()
            with raw, tls.wrap_socket(raw, server_side=True) as conn:
                protocol = conn.version()
                verify(protocol in ('TLSv1.2', 'TLSv1.3'), 'expected modern TLS negotiation')
                conn.settimeout(24)
                with conn.makefile('rb') as stream:
                    request = stream.readline(4096).decode('ascii').strip().split()
                    verify(request[:2] == ['GET', '/' + ident], 'unexpected TLS request')
                    headers = {}
                    for _ in range(64):
                        line = stream.readline(4096)
                        if line == b'\r\n':
                            break
                        name, value = line.decode('ascii').split(':', 1)
                        headers[name.lower()] = value.strip()
                    else:
                        raise RuntimeError('too many headers')
                if phase == 0:
                    verify('range' not in headers, 'first transfer must be full request')
                    conn.sendall(f'HTTP/1.1 200 OK\r\nContent-Length: {len(body)}\r\nETag: "qa-tls"\r\nConnection: close\r\n\r\n'.encode() + body[:prefix])
                    try:
                        verify(conn.recv(1) == b'', 'unexpected additional client bytes')
                    except ConnectionResetError:
                        pass  # Host sees either orderly EOF or a socket reset after force-stop.
                    evidence.put(('closed', protocol))
                elif phase == 2:
                    verify('range' not in headers and 'if-range' not in headers, 'replacement requires fresh GET')
                    full(conn, replacement, 'qa-tls-new')
                    evidence.put(('fresh', protocol))
                else:
                    verify(headers.get('range') == f'bytes={prefix}-' and headers.get('if-range') == '"qa-tls"',
                           f'incorrect restart headers: {headers.get("range")}, {headers.get("if-range")}')
                    evidence.put(('range', headers['range']))
                    if replacement is not None:
                        full(conn, replacement, 'qa-tls-new')
                        continue
                    conn.sendall((f'HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {prefix}-{len(body)-1}/{len(body)}\r\n'
                                  f'Content-Length: {len(body)-prefix}\r\nETag: "qa-tls"\r\nConnection: close\r\n\r\n').encode() + body[prefix:])
    except Exception as failure:
        evidence.put(('error', repr(failure)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adb', type=Path, required=True)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--logs', type=Path, required=True)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--changed-source', action='store_true', help='change the prefix and ETag after force-stop')
    mode.add_argument('--pause', action='store_true', help='click pause and continue without force-stop')
    parser.add_argument('--video', action='store_true', help='resume a direct video and verify offline index')
    args = parser.parse_args()
    args.logs.mkdir(parents=True, exist_ok=True)
    token = uuid.uuid4().hex
    ident = 'qa-opds-' + token
    body = f'第一章 QA\n\nOpenLeaf restart fixture {token}\n'.encode()
    replacement = body.replace(b' QA\n', b' QB\n') if args.changed_source else None
    if replacement is not None:
        verify(len(replacement) == len(body) and replacement[:len(body)//2] != body[:len(body)//2],
               'replacement must differ within the saved prefix, at the same size')
    adb = [str(args.adb.resolve()), '-s', args.serial]
    adb_temp = args.logs.resolve() / 'adb-state'
    adb_temp.mkdir(exist_ok=True)
    env = dict(os.environ, TMP=str(adb_temp), TEMP=str(adb_temp))
    with tempfile.TemporaryDirectory(dir=args.logs) as temp, socket.socket() as listener:

        def run(*command, timeout=12, check=True):
            return subprocess.run(adb + list(command), env=env, check=check, timeout=timeout,
                                  stdout=subprocess.PIPE, stderr=subprocess.STDOUT)

        verify(run('get-state').stdout.strip() == b'device', 'authorized device not online')
        verify(RUNNER.encode() in run('shell', 'pm', 'list', 'instrumentation', QA).stdout, 'isolated QA runner missing')
        tls, cert = local_tls(Path(temp))
        listener.bind(('127.0.0.1', 0))
        listener.listen(2)
        listener.settimeout(24)
        port = int(run('reverse', '--no-rebind', 'tcp:0', f'tcp:{listener.getsockname()[1]}').stdout.strip())
        try:
            evidence = queue.Queue()
            server = threading.Thread(target=serve, args=(listener, tls, ident + ('.mp4' if args.video else ''), body, replacement, evidence), daemon=True)
            server.start()
            common = ['shell', 'am', 'instrument', '-w', '-r', '-e', 'token', token,
                      '-e', 'port', str(port), '-e', 'cert', cert, '-e', 'changed',
                      str(args.changed_source).lower(), '-e', 'video', str(args.video).lower(), '-e', 'phase']
            print(f'Fixture token: {token}', flush=True)
            if args.pause:
                result = run(*common, 'tls-pause', RUNNER, check=False, timeout=35)
                (args.logs / f'opds-tls-{token}-pause.log').write_bytes(result.stdout)
                report = result.stdout.decode('utf-8', 'replace')
                print(report, flush=True)
                expected = ('PASS: task-center HTTPS video pause and exact bytes indexed' if args.video
                            else 'PASS: task-center HTTPS pause and exact bytes imported once')
                verify(result.returncode == 0 and 'INSTRUMENTATION_CODE: -1' in report
                       and 'INSTRUMENTATION_RESULT: failed=0' in report
                       and expected in report, 'device pause failed')
                server.join(timeout=5)
                verify(not server.is_alive(), 'TLS fixture server did not finish')
                event = evidence.get_nowait()
                verify(event[0] == 'closed', f'paused TLS connection did not close: {event}')
                range_event = evidence.get_nowait()
                verify(range_event == ('range', f'bytes={len(body)//2}-') and evidence.empty(), 'missing or unexpected range evidence')
                proof = f'PASS {event[1]}: pause closed incomplete response; continue requested {range_event[1]} with matching If-Range'
                (args.logs / f'opds-tls-{token}-host.log').write_text(proof + '\n', encoding='utf-8')
                print(proof, flush=True)
                return
            with (args.logs / f'opds-tls-{token}-seed.log').open('wb') as log:
                seed = subprocess.Popen(adb + common + ['tls-seed', RUNNER], env=env, stdout=log, stderr=subprocess.STDOUT)
                try:
                    deadline = time.monotonic() + 15
                    while time.monotonic() < deadline and seed.poll() is None:
                        marker = run('shell', 'run-as', QA, 'cat', f'files/{ident}.ready', check=False, timeout=4)
                        pid = marker.stdout.strip()
                        if marker.returncode == 0 and pid.isdigit() and pid in run('shell', 'pidof', QA).stdout.split():
                            run('shell', 'am', 'force-stop', QA)
                            verify(not run('shell', 'pidof', QA, check=False).stdout.strip(), 'seed process survived force-stop')
                            seed.wait(timeout=8)
                            break
                        time.sleep(.15)
                    else:
                        raise RuntimeError('seed did not reach the TLS body checkpoint; see seed log')
                finally:
                    if seed.poll() is None:
                        seed.kill()
                        seed.wait(timeout=5)
            event = evidence.get(timeout=10)
            verify(event[0] == 'closed', f'first TLS transfer was not closed: {event}')
            result = run(*common, 'tls-resume', RUNNER, check=False, timeout=35)
            (args.logs / f'opds-tls-{token}-resume.log').write_bytes(result.stdout)
            report = result.stdout.decode('utf-8', 'replace')
            print(report, flush=True)
            expected = ('PASS: task-center HTTPS video restart and exact bytes indexed' if args.video
                        else 'PASS: task-center HTTPS restart and exact bytes imported once')
            verify(result.returncode == 0 and 'INSTRUMENTATION_CODE: -1' in report and 'INSTRUMENTATION_RESULT: failed=0' in report
                   and expected in report, 'device result failed')
            server.join(timeout=5)
            verify(not server.is_alive(), 'TLS fixture server did not finish')
            range_event = evidence.get_nowait()
            verify(range_event == ('range', f'bytes={len(body)//2}-'), f'bad range evidence: {range_event}')
            proof = f'PASS {event[1]}: old connection closed; new process requested {range_event[1]} with matching If-Range'
            if args.changed_source:
                fresh = evidence.get_nowait()
                verify(fresh[0] == 'fresh', f'no fresh full GET: {fresh}')
                proof += f'; changed ETag forced a full GET over {fresh[1]}, exact replacement verified'
            verify(evidence.empty(), 'unexpected TLS fixture server result')
            proof += '\n'
            (args.logs / f'opds-tls-{token}-host.log').write_text(proof, encoding='utf-8')
            print(proof, end='')
        finally:
            removal = run('reverse', '--remove', f'tcp:{port}', check=False)
            if removal.returncode:
                print(f'Could not confirm removal of test reverse mapping tcp:{port}: {removal.stdout!r}', flush=True)
                if __import__('sys').exc_info()[0] is None:
                    raise RuntimeError('test reverse mapping cleanup failed')


if __name__ == '__main__':
    main()
