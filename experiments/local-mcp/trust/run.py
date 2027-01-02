"""Disposable macOS fixtures. No client, app bundle or persistent signing key."""
import re
import subprocess as sp
import sys
import tempfile
from contextlib import contextmanager
from pathlib import Path

if sys.platform != "darwin":
    sys.exit("macOS only")
if sys.argv[1:] not in ([], ["--interactive"]):
    sys.exit("usage: run.py [--interactive]")
INTERACTIVE = sys.argv[1:] == ["--interactive"]
PEER_TIMEOUT = 120 if INTERACTIVE else 10
HERE = Path(__file__).resolve().parent


def expect(actual, wanted):
    if actual != wanted:
        raise RuntimeError(f"expected {wanted!r}, got {actual!r}")


@contextmanager
def process(*args):
    with sp.Popen(args, stdin=sp.PIPE, stdout=sp.PIPE, text=True) as p:
        try:
            yield p
        finally:
            if p.poll() is None:
                p.kill()


def send(p, data):
    p.stdin.write(data)
    p.stdin.flush()


def line(p):
    data = p.stdout.readline()
    if not data:
        raise RuntimeError(f"{p.args[0]} closed output, status {p.wait(timeout=12)}")
    return data.rstrip("\n")


def ask(p, command):
    send(p, command + "\n")
    return line(p)


def build(root, role, number):
    path = root / f"{role}{number}"
    sp.run(["xcrun", "clang", "-Wall", "-Werror", "-framework", "Foundation",
            "-framework", "Security", "-I", root, f"-DAPP={int(role == 'app')}",
            f"-DBUILD={number}", f"-DPEER_TIMEOUT={PEER_TIMEOUT}",
            HERE / "peer.m", "-o", path], check=True)
    sp.run(["codesign", "-f", "-s", "-", "--options", "runtime", "-i",
            "dev.axonory.trustlab." + role, path], check=True)
    info = sp.check_output(["codesign", "-dvvv", path], stderr=sp.STDOUT, text=True)
    for field in ("Signature=adhoc", "TeamIdentifier=not set", "adhoc,runtime"):
        if field not in info:
            raise RuntimeError(info)
    match = re.search(r"^CDHash=([a-f0-9]{40})$", info, re.M)
    if not match:
        raise RuntimeError(f"codesign returned no valid 40-digit hex CDHash for {path.name}")
    return match[1]


def run(root, authority, foreign):
    (root / "anchor.h").write_text(f'#define ANCHOR @"{line(authority)}"\n')
    line(foreign)
    pins = {n: " ".join(build(root, role, n) for role in ("app", "helper"))
            for n in (1, 2, 3)}
    expect(len(set(" ".join(pins.values()).split())), 6)
    saved = []

    def approve(n):
        if INTERACTIVE:
            print(f"Fixture {n}, app and helper CDHashes: {pins[n]}")
            expect(input(f"Type PAIR {n} to enroll these disposable builds: "), f"PAIR {n}")
        expect(ask(authority, f"approve {n} " + pins[n]), "accepted")

    def session(a, h, active, mode="normal"):
        endpoint = root / "socket"
        with process(root / f"app{a}", endpoint) as app:
            expect(line(app), "ready")
            with process(root / f"helper{h}", endpoint) as helper:
                peers = (app, helper)
                for i, peer in enumerate(peers):
                    nonce = line(peer)
                    if mode == "offline":
                        peer.stdin.close()
                        continue
                    signer = foreign if mode == "foreign" else authority
                    answer = ask(signer, "challenge " + nonce)
                    if mode == "save":
                        saved.append(answer)
                    elif mode == "replay":
                        answer = saved[i]
                    send(peer, answer + "\n")

                if mode in ("offline", "foreign", "replay", "unenrolled"):
                    status = {"offline": 11, "foreign": 12, "replay": 13, "unenrolled": 11}[mode]
                else:
                    for p, own, other in ((app, a, h), (helper, h, a)):
                        expect(line(p), f"build={own} self={int(own == active)} peer={int(other == active)}")
                    for p in peers:
                        send(p, "G")
                    status = 0 if a == h == active else 17
                    if status == 0:
                        send(app, "R")
                        expect(line(helper), "forbidden")
                        if INTERACTIVE:
                            expect(input(f"Type READ for synthetic session {a}/{h}: "), "READ")
                        send(app, "AR")
                        expect(line(helper), "synthetic")
                        send(app, "Q")
                for p in peers:
                    expect(p.wait(timeout=12), status)
                    expect(p.stdout.read(), "")
                result = f"both refused ({status})" if status else "forbidden -> approve -> synthetic"
                print(f"{mode} {a}/{h} current={active}: {result}")
        endpoint.unlink()

    session(1, 1, None, "unenrolled")
    approve(1)
    session(1, 1, 1, "save")
    session(2, 2, 1)
    # Quiescent transition only. Both old processes have exited.
    approve(2)
    expect(ask(foreign, "approve 2 " + pins[2]), "accepted")
    expect(ask(authority, "approve 1 " + pins[1]), "denied")
    expect(ask(authority, "approve 2 " + pins[3]), "denied")
    print("rollback and equal-epoch replacement denied")
    session(1, 1, 2, "replay")
    session(1, 1, 2)
    session(1, 2, 2)
    session(2, 1, 2)
    session(3, 3, 2)
    session(2, 2, 2, "foreign")
    session(2, 2, 2, "offline")
    session(2, 2, 2)


with tempfile.TemporaryDirectory(dir="/private/tmp") as tmp:
    directory = Path(tmp)
    executable = directory / "authority"
    sp.run(["xcrun", "swiftc", "-module-cache-path", directory / "cache",
            HERE / "authority.swift", "-o", executable], check=True)
    with process(executable) as primary, process(executable) as alternate:
        run(directory, primary, alternate)
