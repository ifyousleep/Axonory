import argparse
import json
import os
import re
import select
import shutil
import signal
import socket
import subprocess as sp
import sys
import tempfile
import time
from contextlib import ExitStack, contextmanager
from pathlib import Path

PAIR = ['pair_axonory']
READS = ['search_notes', 'read_note', 'list_projects', 'list_tasks', 'list_inbox']
STATIC = PAIR + READS
DENIED = dict(content=[dict(type='text', text='forbidden')], isError=True,
              structuredContent=dict(code='forbidden'))
JUNE = '2025-06-18'
VERSION = '2025-11-25'
PROFILE = '(version 1)(allow default)(deny network* (remote ip "*:*"))(deny network-bind (local ip "*:*"))'
OFFLINE = ['sandbox-exec', '-p', PROFILE]
processes = ExitStack()


def line(p, timeout=10):
    deadline = time.monotonic() + timeout
    while b'\n' not in p.pending:
        remaining = deadline - time.monotonic()
        if remaining <= 0 or not select.select([p.stdout], [], [], remaining)[0]:
            raise TimeoutError(f'No complete line from lab process {p.pid}')
        chunk = os.read(p.stdout.fileno(), 8192)
        if not chunk:
            raise EOFError(f'Lab process {p.pid} closed stdout')
        p.pending += chunk
    data, p.pending = p.pending.split(b'\n', 1)
    return data.decode().strip()


@contextmanager
def managed(*args, **kwargs):
    p = sp.Popen([*OFFLINE, *args], stdin=sp.PIPE, stdout=sp.PIPE, bufsize=0,
                 start_new_session=True, **kwargs)
    p.pending = b''
    try:
        yield p
    finally:
        original = sys.exc_info()[1]
        try:
            if p.returncode is None:
                # The unreaped session leader reserves this group ID until wait.
                try:
                    os.killpg(p.pid, signal.SIGTERM)
                    time.sleep(.2)
                    os.killpg(p.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                except PermissionError:
                    # macOS can return EPERM for an already exited group.
                    if p.poll() is None:
                        raise
                p.wait(3)
            p.stdin.close()
            p.stdout.close()
        except Exception as error:
            if original is None:
                raise
            print(f'Cleanup of {p.pid} failed: {error}', file=sys.stderr)


def launch(*args, **kwargs):
    return processes.enter_context(managed(*args, **kwargs))


@contextmanager
def conversation(p, timeout):
    yield
    # On error leave shutdown to managed(), preserving the original exception.
    p.stdin.close()
    p.wait(timeout)


def pin(binary):
    info = sp.check_output(['codesign', '-dvvv', binary], stderr=sp.STDOUT)
    return re.search(rb'^CDHash=(\w+)', info, re.M)[1].decode()


def owner(d, app=1, trust=1):
    path = str(d / 'ipc')
    Path(path).unlink(missing_ok=True)
    p = launch(d / f'app{app}', path, pin(d / f'helper{trust}'))
    assert line(p) == f'ready {app}', p.poll()
    return p, path


def send(p, method, params, key=1):
    msg = dict(jsonrpc='2.0', method=method, params=params)
    if key is not None:
        msg['id'] = key
    p.stdin.write(json.dumps(msg).encode() + b'\n')


def helper(d, path, build=1, trust=1, mode='baseline'):
    return launch(d / f'helper{build}', path, pin(d / f'app{trust}'), mode)


def identity(d):
    assert (d.stat().st_mode & 0o777) == 0o700
    for role in ['app', 'helper']:
        assert pin(d / (role+'1')) != pin(d / (role+'2'))
    assert helper(d, str(d / 'absent')).wait(3) == 6
    for a, h in [(1, 2), (2, 1), (2, 2)]:
        app, path = owner(d, a)
        peer = helper(d, path, h)
        assert app.wait(3) == (25 if h == 2 else 0)
        assert peer.wait(3) == (25 if a == 2 else 0)
        assert not app.stdout.read() and not peer.stdout.read()
    app, path = owner(d)
    with socket.socket(socket.AF_UNIX) as other:
        other.connect(path)
        assert app.wait(3) == 25
    Path(path).unlink()
    with socket.socket(socket.AF_UNIX) as other:
        other.bind(path)
        other.settimeout(3)
        other.listen()
        peer = helper(d, path)
        with other.accept()[0]:
            assert peer.wait(3) == 25
            assert not peer.stdout.read()
    print('wrong builds, absent app and unrelated peers rejected')


def protocol(d, build, end, mode='baseline', offer=JUNE):
    app, path = owner(d, build, build)
    assert (os.stat(path).st_mode & 0o777) == 0o600
    p = helper(d, path, build, build, mode)
    assert line(app) == 'verified'
    assert helper(d, path, build, build).wait(3) == 6

    def request(method, **params):
        send(p, method, params)
        return json.loads(line(p))

    def call(name):
        return request('tools/call', name=name)['result']

    def inventory():
        return [t['name'] for t in request('tools/list')['result']['tools']]

    p.stdin.write(b'{\n')
    assert json.loads(line(p))['error']['code'] == -32700
    for key, expected in [('abc', 'abc'), (0, 0), (False, None), ([], None)]:
        invalid = dict(jsonrpc='2.0', id=key, method='tools/list', extra=True)
        p.stdin.write(json.dumps(invalid).encode() + b'\n')
        response = json.loads(line(p))
        assert response['error']['code'] == -32600 and response['id'] == expected
    p.stdin.write(b'[]\n')
    assert json.loads(line(p))['id'] is None
    assert 'error' in request('tools/call', name='read_note')
    probe = request('server/discover')
    assert probe['id'] == 1 and probe['error']['code'] == -32601
    offered = '1900-01-01' if end == 'version' else offer
    init = request('initialize', protocolVersion=offered,
                   clientInfo=dict(name='control', version='1'), capabilities={})
    expected = JUNE if mode == 'dual' and offered == JUNE else VERSION
    assert init['result']['protocolVersion'] == expected
    assert init['result']['capabilities'] == {'tools': {'listChanged': True}}
    assert 'error' in request('tools/list')
    if end == 'version':
        # The test client cannot use the counteroffer and disconnects.
        p.stdin.close()
    else:
        send(p, 'notifications/initialized', {}, None)
        for params in [dict(extra=True), dict(cursor=1), dict(_meta=[])]:
            assert request('tools/list', **params)['error']['code'] == -32602
        assert inventory() == PAIR
        for name in READS + ['create_note']:
            assert call(name) == dict(content=[dict(type='text', text='forbidden')], isError=True)
        assert 'error' in request('tools/call', name=PAIR[0], arguments={'path': 'sentinel'})
        assert 'error' in request('tools/call', name=PAIR[0], confirm=True)
        code = call(PAIR[0])['content'][0]['text']
        assert code == line(app).split()[1]
        assert call(PAIR[0])['isError'] and call('read_note')['isError']
        app.stdin.write(b'A')
        assert line(app) == 'approved'
        assert json.loads(line(p))['method'] == 'notifications/tools/list_changed'
        assert inventory() == READS
        assert call('create_note')['isError']
        for name in READS:
            send(p, 'tools/call', dict(name=name))
            if name == 'read_note':
                assert line(app) == 'held'
                app.stdin.write(b'F')
            assert json.loads(line(p))['result']['content'][0]['text'] == 'synthetic'
        if end == 'large':
            p.stdin.write(b'x' * 65537)
            assert json.loads(line(p))['error']['code'] == -32600
        else:
            send(p, 'tools/call', dict(name='read_note'))
            assert line(app) == 'held'
            if end == 'duplicate':
                assert 'error' in request('tools/list')
            else:
                app.stdin.write(b'R')
    assert p.wait(4) == app.wait(4) == 0
    assert not p.pending and not p.stdout.read()
    print('protocol', build, end, 'ok')


def static_control(d, end, version=JUNE, held=True):
    app, path = owner(d)
    p = helper(d, path, mode='static')
    assert line(app) == 'verified'

    def request(method, **params):
        send(p, method, params)
        reply = json.loads(line(p))
        assert reply['id'] == 1
        return reply['result']

    init = request('initialize', protocolVersion=version, capabilities={}, clientInfo=dict(name='lab', version='1'))
    assert init['protocolVersion'] == version and init['capabilities']['tools']['listChanged'] is False
    send(p, 'notifications/initialized', {}, None)
    tools = request('tools/list')['tools']
    assert len(tools) == len(STATIC)
    for name, tool in zip(STATIC, tools):
        read = name in READS
        assert tool == dict(name=name, annotations=dict(readOnlyHint=read),
                            inputSchema=dict(type='object', properties={}, additionalProperties=False),
                            description=('Synthetic read requiring local approval.' if read
                                         else 'Request a local comparison code.'))
    for name in READS:
        assert request('tools/call', name=name) == DENIED
    code = request('tools/call', name=PAIR[0])['content'][0]['text']
    assert code == line(app).split()[1]
    assert request('tools/call', name=PAIR[0]) == DENIED
    assert request('tools/list')['tools'] == tools
    for name in READS:
        assert request('tools/call', name=name) == DENIED
    if end == 'unapproved':
        app.stdin.write(b'D')
        assert p.wait(4) == app.wait(4) == 0
        assert not p.pending and not p.stdout.read()
        return
    app.stdin.write(b'A')
    assert line(app) == 'approved'
    assert request('tools/list')['tools'] == tools
    assert request('tools/call', name='create_note')['isError']
    success = dict(content=[dict(type='text', text='synthetic')], isError=False)
    assert request('tools/call', name='list_inbox') == success
    if held:
        send(p, 'tools/call', dict(name='read_note'), 'held')
        assert line(app) == 'held'
    if end in ('cancel', 'timeout'):
        send(p, 'notifications/cancelled', dict(requestId='held'), None)
        assert line(app) == 'cancelling'
        assert request('tools/call', name='list_inbox') == dict(
            content=[dict(type='text', text='busy')], isError=True)
    if end == 'cancel':
        app.stdin.write(b'F')  # worker reaches terminal state
        for _ in range(20):
            result = request('tools/call', name='list_inbox')
            if not result['isError']:
                break
            assert result['content'][0]['text'] == 'busy'
            time.sleep(.02)
        assert result == success
        assert request('tools/list')['tools'] == tools
        p.stdin.close()
    elif end == 'timeout':
        # Withhold completion. The helper must terminate even with the owner alive.
        assert p.wait(3) == 0
    elif end == 'stdio':
        p.stdin.close()
    else:
        # No completion or further call may be needed to trigger shutdown.
        app.stdin.write(end)
    assert p.wait(4) == app.wait(4) == 0
    assert not p.pending and not p.stdout.read()
    print('static control', version, end, 'held' if held else 'ordinary', 'ok')


def suite(d):
    # No external destination. Require a policy denial even on loopback.
    probe = launch('/usr/bin/python3', '-c', """
import errno, socket
for family, address in [(socket.AF_INET, '127.0.0.1'), (socket.AF_INET6, '::1')]:
    with socket.socket(family) as s:
        assert s.connect_ex((address, 1)) == errno.EPERM
""")
    assert probe.wait(5) == 0
    identity(d)
    for end in ['version', 'large', 'duplicate', 'revoke']:
        protocol(d, 1, end)
    protocol(d, 2, 'revoke', offer=VERSION)
    protocol(d, 1, 'revoke', 'dual', VERSION)
    protocol(d, 1, 'version', 'dual')
    protocol(d, 1, 'revoke', 'dual')


def poll_inventory(status, phase, timeout=30):
    start = time.monotonic()
    count = 0
    while True:
        inventory = [sorted(server['tools']) for server in status()]
        count += 1
        elapsed = time.monotonic() - start
        found = inventory == [sorted(READS)]
        if inventory != [PAIR]:
            print(f'{phase} at {elapsed:.3f}s', inventory)
        if found or elapsed >= timeout:
            print(f'{phase}: {count} samples in {elapsed:.3f}s', inventory, flush=True)
            assert found or inventory == [PAIR], 'Unexpected final inventory'
            return found
        time.sleep(min(1, timeout - elapsed))


def check_handshake(trace, offer, reply, stable=False):
    events = trace.splitlines()
    print('optional server/discover probes:', events.count('server/discover -32601'))
    required = [f'offer {offer}', f'reply {reply} tools.listChanged={str(not stable).lower()}',
                'initialized', 'tools/list request', 'list static' if stable else 'list pair']
    if stable:
        assert events.count('tools/list request') == 1 and 'list_changed sent' not in events
    assert events.count('initialized') == 1
    assert all(event in events for event in required), 'Incomplete MCP handshake'
    positions = [events.index(event) for event in required]
    assert positions == sorted(positions), 'Out-of-order MCP handshake'


def client(d, action, mode, inspect=False):
    stable = mode == 'static'
    print(mode, action)
    app, path = owner(d)
    home = Path(tempfile.mkdtemp(dir=d))
    (home / 'config.toml').write_text(f"""
[mcp_servers.lab]
command = "/bin/sh"
args = ["-c", 'exec "$@" 2>>{home}/trace', "lab", "{d}/helper1", "{path}", "{pin(d/'app1')}", "{mode}"]
""")
    p = launch(shutil.which('codex'), 'app-server', cwd=home,
               env=dict(HOME=str(home), CODEX_HOME=str(home), PATH='/usr/bin:/bin', RUST_LOG='error'))
    def rpc(method, **params):
        send(p, method, params)
        return receive()

    def receive():
        while True:
            msg = json.loads(line(p, 20))
            if msg.get('id') == 1:
                if 'error' in msg:
                    raise RuntimeError(msg['error']['code'])
                return msg['result']
    with conversation(p, 8):
        rpc('initialize', clientInfo=dict(name='lab', version='1'), capabilities=dict(experimentalApi=True))
        send(p, 'initialized', {}, None)
        tid = rpc('thread/start', ephemeral=True, cwd=str(home), approvalPolicy='never', sandbox='read-only')['thread']['id']
        status = lambda: rpc('mcpServerStatus/list', threadId=tid, serverName='lab')['data']
        call = lambda tool: rpc('mcpServer/tool/call', threadId=tid, server='lab', tool=tool, arguments={})
        initial = [sorted(x['tools']) for x in status()]
        print('initial', initial)
        assert initial == [sorted(STATIC) if stable else PAIR], (home / 'trace').read_text()
        assert line(app) == 'verified'
        if stable:
            for name in READS:
                denied = call(name)
                assert all(denied.get(k) == v for k, v in DENIED.items()), denied
        else:
            assert call('list_inbox')['isError']
        result = call(PAIR[0])
        code = result['content'][0]['text']
        display = line(app)
        assert re.fullmatch('[0-9]{6}', code) and code == display.split()[1]
        if stable:
            for name in READS:
                denied = call(name)
                assert all(denied.get(k) == v for k, v in DENIED.items())
        if inspect:
            with open('/dev/tty', 'w') as screen, open('/dev/tty') as keyboard:
                print('Codex tool result', json.dumps(result), file=screen)
                print('App', display, file=screen)
                print('Type A to approve matching codes, D to decline', file=screen, flush=True)
                action = 'approve' if keyboard.readline().strip() == 'A' else 'deny'
        print('code matched', action, flush=True)
        if action == 'expire':
            assert line(app, 65) == 'expired'
        elif action == 'deny':
            app.stdin.write(b'D')
        else:
            app.stdin.write(b'A')
            assert line(app) == 'approved'
            if stable:
                assert call(PAIR[0])['isError']
                for name in READS:
                    if name == 'read_note':
                        send(p, 'mcpServer/tool/call', dict(threadId=tid, server='lab', tool=name, arguments={}))
                        assert line(app) == 'held'
                        app.stdin.write(b'F')
                        result = receive()
                    else:
                        result = call(name)
                    assert not result['isError'] and result['content'] == [dict(type='text', text='synthetic')]
                print('all five synthetic reads passed')
            else:
                found = poll_inventory(status, 'automatic')
                assert call('list_inbox')['content'][0]['text'] == 'synthetic'
                if not found:
                    rpc('config/mcpServer/reload')
                    found = poll_inventory(status, 'reload')
            send(p, 'mcpServer/tool/call', dict(threadId=tid, server='lab', tool='read_note', arguments={}))
            assert line(app) == 'held'
            if action == 'eof':
                app.stdin.close()
                assert app.wait(3) == 0
            elif action == 'idle':
                app.stdin.write(b'T')
                assert line(app) == 'expired'
            else:
                app.stdin.write(b'R')
            while True:
                answer = json.loads(line(p))
                if answer.get('id') == 1:
                    assert 'error' in answer or answer['result'].get('isError')
                    assert 'synthetic' not in str(answer)
                    print('pending read suppressed')
                    break
        assert app.wait(3) == 0
        for name in (READS if stable else ['list_inbox']):
            try:
                result = call(name)
                assert result['isError'] and 'synthetic' not in str(result)
            except RuntimeError as err:
                print('closed channel', name, err)
    trace = (home / 'trace').read_text()
    print(trace)
    expected = VERSION if mode == 'baseline' else JUNE
    assert trace.count('helper 1\n') == 1 and 'EOF' in trace
    check_handshake(trace, JUNE, expected, stable)
    if stable:
        return
    assert trace.count('list_changed sent') == int(action == 'approve')
    if action == 'approve':
        before, after = trace.split('list_changed sent')
        assert 'list reads' not in before and 'list pair' not in after
        print('tools/list before and after notification:',
              before.count('tools/list request'), after.count('tools/list request'))
        relisted = 'list reads' in after
        assert after.count('tools/list request') == after.count('list reads')
        print('same-session rediscovery:', found and relisted)
        assert found == relisted, 'Codex inventory and helper trace disagree'
        return found


def claude_status(d, binary, mode='dual'):
    home = Path(tempfile.mkdtemp(dir=d))
    env = dict(HOME=str(home), CLAUDE_CONFIG_DIR=str(home), PATH='/usr/bin:/bin')
    print(sp.check_output([*OFFLINE, binary, '--version'], env=env, cwd=home, text=True))
    app, path = owner(d)
    trace = home / 'trace'
    server = dict(command='/bin/sh', args=['-c', f'exec "$@" 2>>{trace}', 'lab',
                                          str(d/'helper1'), path, pin(d/'app1'), mode])
    config = json.dumps(dict(mcpServers=dict(lab=server)))
    p = launch(binary, '--bare', '-p', '--verbose', '--no-session-persistence',
               '--strict-mcp-config', '--mcp-config', config,
               '--input-format', 'stream-json', '--output-format', 'stream-json',
               cwd=home, env=env, stderr=sp.DEVNULL)

    def control(kind, key):
        data = dict(type='control_request', request_id=str(key), request=dict(subtype=kind))
        p.stdin.write(json.dumps(data).encode() + b'\n')
        while True:
            msg = json.loads(line(p, 15))
            if msg.get('type') == 'control_response':
                result = msg['response']
                if result['request_id'] == str(key):
                    assert result['subtype'] == 'success', kind
                    return result['response']

    with conversation(p, 5):
        control('initialize', 0)
        for i in range(1, 21):
            status = control('mcp_status', i)
            servers = [s for s in status['mcpServers'] if s['name'] == 'lab']
            if servers and servers[0]['status'] != 'pending':
                print(servers[0]['status'], [t['name'] for t in servers[0].get('tools', [])])
                assert servers[0]['status'] == 'connected'
                assert sorted(t['name'] for t in servers[0]['tools']) == (sorted(STATIC) if mode == 'static' else PAIR)
                assert line(app) == 'verified'
                break
            time.sleep(.5)
        else:
            raise TimeoutError('No connected lab server')
    app.wait(3)
    events = trace.read_text()
    print(events)
    assert events.count('helper 1\n') == 1
    check_handshake(events, VERSION, VERSION, mode == 'static')
    assert 'list_changed sent' not in events and 'list reads' not in events


if __name__ == '__main__':
    if not __debug__:
        raise SystemExit('Run without Python optimization to keep assertions enabled')
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--static', action='store_true', help='Test fixed discovery and per-call authorization')
    mode.add_argument('--inspect', action='store_true')
    mode.add_argument('--expect-blocked', action='store_true',
                      help='Fail if Codex now rediscovers the five reads')
    parser.add_argument('--claude', type=Path, help='Probe Claude Code status in static mode or after two dynamic misses')
    args = parser.parse_args()
    if args.claude and args.inspect:
        parser.error('--claude requires the automated comparison')
    missing = [name for name in ('codex', 'sandbox-exec') if not shutil.which(name)]
    if missing:
        parser.error('Missing from PATH: ' + ', '.join(missing))
    with tempfile.TemporaryDirectory(dir='/private/tmp') as root, processes:
        sp.run(['bash', 'build.sh', root], check=True)
        if args.static:
            suite(Path(root))
            for end in ['cancel', 'timeout', 'stdio']:
                static_control(Path(root), end, VERSION if end == 'stdio' else JUNE)
            for change in [b'O', b'V', b'G', b'S', b'R', b'T', b'VV']:
                for held in (False, True):
                    static_control(Path(root), change, held=held)
                    static_control(Path(root), 'unapproved', held=False)
            # Refuse once after idle expiry and again on a fresh connection
            # after pairing timeout, checking that neither restores access.
            for action in ['approve', 'eof', 'idle', 'deny', 'expire', 'deny']:
                client(Path(root), action, 'static')
            if args.claude:
                claude_status(Path(root), args.claude.resolve(strict=True), 'static')
            else:
                print('Claude probe skipped: no --claude binary supplied')
        elif args.inspect:
            client(Path(root), 'deny', 'dual', inspect=True)
        else:
            suite(Path(root))
            discovered = []
            for mode in ('baseline', 'dual'):
                for action in ['expire', 'deny', 'approve', 'deny']:
                    result = client(Path(root), action, mode)
                    if action == 'approve':
                        print(f"{mode}: discovery {'observed' if result else 'blocked'}")
                        if result:
                            discovered.append(mode)
            if not args.claude:
                print('Claude probe skipped: no --claude binary supplied')
            elif discovered:
                print('Claude probe skipped: Codex rediscovered tools in', discovered)
            else:
                claude_status(Path(root), args.claude.resolve(strict=True))
                print('Claude: initial inventory verified, post-approval discovery untested')
            if args.expect_blocked and discovered:
                raise SystemExit(f'Reassess discovery for {discovered}')
