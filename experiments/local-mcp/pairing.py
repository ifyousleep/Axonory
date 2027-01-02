"""One disposable macOS pairing experiment. Run in a real Terminal for --tui."""
import argparse
from contextlib import ExitStack
import json
import os
from pathlib import Path
import re
import select
import shutil
import socket
import subprocess as sp
import tempfile

import lab

HERE = Path(__file__).resolve().parent
SAMPLES = ['Luna, Atlas', 'Luna: blue telescope. Atlas: red map.',
           'Project: Observatory', 'Task: polish lens', 'Inbox: star chart']


def build(d):
    def swift(src, name):
        sp.run(['xcrun', 'swiftc', '-module-cache-path', d/'cache', HERE/src,
                '-o', d/name], check=True)

    swift('Consent.swift', 'consent')
    swift('trust/authority.swift', 'authority')
    authority = lab.launch(d/'authority')
    (d/'anchor.h').write_text(f'#define ANCHOR @"{lab.line(authority)}"\n')
    pins = []
    for role in ['app', 'helper']:
        binary = d/(role + '1')
        sp.run(['xcrun', 'clang', '-Wall', '-Werror', '-fobjc-arc', '-framework',
                'Foundation', '-framework', 'Security', '-I', d, '-DBUILD=1',
                '-DAXONORY_SYNTHETIC_LAB=1', '-DPAIR_LAB=1', f'-DAPP={int(role == "app")}',
                HERE/'peer.m', '-o', binary], check=True)
        sp.run(['codesign', '-f', '-s', '-', '--options', 'runtime', '-i',
                'dev.axonory.lab.' + role, binary], check=True)
        info = sp.check_output(['codesign', '-dvvv', binary], stderr=sp.STDOUT)
        assert all(field in info for field in [b'Signature=adhoc', b'TeamIdentifier=not set',
                                               b'adhoc,runtime'])
        pins.append(lab.pin(binary))
    assert pins[0] != pins[1]
    authority.stdin.write(('approve 1 ' + ' '.join(pins) + '\n').encode())
    assert lab.line(authority) == 'accepted'
    return authority


def barrier(listener, authority):
    with ExitStack() as stack:
        peers = []
        for _ in range(2):
            peer = stack.enter_context(listener.accept()[0])
            peer.settimeout(10)
            stream = stack.enter_context(peer.makefile('rb'))
            challenge = stream.readline(66)
            assert re.fullmatch(b'[0-9a-f]{64}\n', challenge)
            authority.stdin.write(b'challenge ' + challenge)
            peer.sendall(lab.line(authority).encode() + b'\n')
            peers.append((peer, stream))
        for _, stream in peers:
            assert stream.readline(64) == b'build=1 self=1 peer=1\n'
        for peer, _ in peers:
            peer.sendall(b'G')


def driver(d, path, app, listener, authority, approve):
    helper = lab.helper(d, path, mode='static')
    barrier(listener, authority)
    assert lab.line(app) == 'verified'

    def rpc(method, **params):
        lab.send(helper, method, params)
        return json.loads(lab.line(helper))['result']

    def call(name):
        return rpc('tools/call', name=name, arguments={})

    def denied():
        assert all(call(name) == lab.DENIED for name in lab.READS)

    assert rpc('initialize', protocolVersion=lab.JUNE, clientInfo={'name':'lab','version':'1'},
               capabilities={})['protocolVersion'] == lab.JUNE
    lab.send(helper, 'notifications/initialized', {}, None)
    tools = rpc('tools/list')['tools']
    assert [t['name'] for t in tools] == lab.STATIC
    denied()
    code = call('pair_axonory')['content'][0]['text']
    assert re.fullmatch('[0-9]{6}', code) and lab.line(app).split()[1] == code
    denied()
    if approve:
        app.stdin.write(b'A')
        assert lab.line(app) == 'approved'
        for name, sample in zip(lab.READS, SAMPLES):
            if name == 'read_note':
                lab.send(helper, 'tools/call', dict(name=name, arguments={}))
                assert lab.line(app) == 'held'
                app.stdin.write(b'F')
                result = json.loads(lab.line(helper))['result']
            else:
                result = call(name)
            assert result == dict(content=[dict(type='text', text=sample)], isError=False)
        assert rpc('tools/list')['tools'] == tools
        lab.send(helper, 'tools/call', dict(name='read_note', arguments={}))
        assert lab.line(app) == 'held'
        app.stdin.write(b'R')
    else:
        app.stdin.write(b'D')
    assert app.wait(3) == helper.wait(3) == 0
    assert not helper.pending and not helper.stdout.read()
    print('driver: 5+5 denied, code matched,', '5 samples, held read revoked' if approve else 'refused')


def dialog(d, app, code):
    with lab.managed(d/'consent', code) as ui:
        if app.pending or app.stdout in select.select([app.stdout, ui.stdout], [], [])[0]:
            return None
        answer = lab.line(ui)
        if ui.wait(3) != 0 or answer not in ['A', 'D']:
            raise RuntimeError('invalid dialog result')
        return answer


def native(d, app):
    assert lab.line(app) == 'verified'
    display = lab.line(app, 300)
    code = display.split()[1]
    assert re.fullmatch('[0-9]{6}', code)
    choice = dialog(d, app, code)
    if choice is None:
        return 'expired or disconnected'
    app.stdin.write(choice.encode())
    if choice == 'D':
        return 'refused'
    assert lab.line(app) == 'approved'
    with lab.managed(d/'consent', 'revoke') as ui:
        while True:
            ready = select.select([app.stdout, ui.stdout], [], [], 0 if app.pending else None)[0]
            if ui.stdout in ready:
                assert lab.line(ui) == 'R' and ui.wait(3) == 0
                app.stdin.write(b'R')
                return 'revoked'
            event = lab.line(app)
            if event == 'expired':
                return event
            if event == 'held':
                app.stdin.write(b'F')
            elif event != 'cancelling':
                raise RuntimeError('unexpected owner event')


def tui(d, path, app, listener, authority, home, binary):
    work = d/'empty'
    work.mkdir()
    trace = d/'trace'
    args = ['-p', lab.PROFILE, '/bin/sh', '-c', f'exec "$@" 2>>{trace}', 'lab',
            str(d/'helper1'), path, lab.pin(d/'app1'), 'static']
    prompt = ('Use only MCP lab, no shell or files. First call read_note and report the denial, '
              'then call pair_axonory once. Show the exact six digits and stop until my next message.')
    cmd = [binary, '--sandbox', 'read-only', '-c', 'cli_auth_credentials_store="file"',
           '-c', 'mcp_servers.lab.command="/usr/bin/sandbox-exec"',
           '-c', 'mcp_servers.lab.args=' + json.dumps(args), prompt]
    env = dict(HOME=str(home), CODEX_HOME=str(home), TERM=os.getenv('TERM', 'xterm-256color'),
               PATH='/usr/bin:/bin', LANG='en_US.UTF-8')
    with sp.Popen(cmd, cwd=work, env=env) as client:
        try:
            barrier(listener, authority)
            try:
                outcome = native(d, app)
            except EOFError:
                # A closed UI must also end the session.
                app.stdin.close()
                outcome = 'disconnected'
            app.wait(4)
            client.wait()  # Leave the TUI up for an attempted read after disconnect.
            print('Owner:', outcome)
        finally:
            if client.poll() is None:
                client.terminate()
            if trace.exists():
                print(trace.read_text())


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--tui', type=Path, help='fresh disposable signed-in CODEX_HOME only')
    parser.add_argument('--codex', default=shutil.which('codex'))
    options = parser.parse_args()
    if not __debug__:
        parser.error('assertions required')
    if options.tui and (not options.codex or not options.tui.resolve().is_relative_to(Path('/private/tmp'))):
        parser.error('supply --codex and a disposable home under /private/tmp')
    with tempfile.TemporaryDirectory(dir='/private/tmp') as root, lab.processes:
        d = Path(root)
        authority = build(d)
        with socket.socket(socket.AF_UNIX) as listener:
            listener.bind(str(d/'ipc.trust'))
            listener.listen(2)
            listener.settimeout(180 if options.tui else 10)
            for approve in ([False] if options.tui else [True, False, True]):
                app, path = lab.owner(d)
                if options.tui:
                    tui(d, path, app, listener, authority, options.tui.resolve(), options.codex)
                else:
                    driver(d, path, app, listener, authority, approve)
