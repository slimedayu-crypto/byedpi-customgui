"""DNS must not stall other clients. Use the isolated dns_fixture.c build."""
import select
import socket
import subprocess
import sys
import time
from contextlib import closing
from proxy_families import echo_port, read, socks, verify_echo


def connect(endpoint, port, name):
    client = socket.create_connection(endpoint, timeout=3)
    client.sendall(bytes([5, 1, 0]))
    assert read(client, 2) == bytes([5, 0])
    client.sendall(bytes([5, 1, 0, 3, len(name)]) + name + port.to_bytes(2, "big"))
    return client


def held(proxy):
    assert select.select([proxy.stdout], [], [], 3)[0], "DNS fixture did not start"
    assert proxy.stdout.read(1) == b"?"


def release(proxy):
    proxy.stdin.write(b"!")
    proxy.stdin.flush()


def run(path):
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        address = s.getsockname()
    args = [path, "--ip", "socks://127.0.0.1", "--ip", "http://127.0.0.1",
            "--no-ipv6", "--conn-ip", "0.0.0.0", "--port", str(address[1])]
    with echo_port("127.0.0.1") as port, subprocess.Popen(
        args, stdin=subprocess.PIPE, stdout=subprocess.PIPE
    ) as proxy:
        try:
            for _ in range(80):
                try:
                    socks(address, "127.0.0.1", port)
                    break
                except ConnectionRefusedError:
                    time.sleep(.025)
            else:
                raise TimeoutError("Proxy startup")
            with closing(connect(address, port, b"held.test")) as waiting:
                held(proxy)
                socks(address, "localhost", port)
                socks(address, "127.0.0.1", port)
                release(proxy)
                assert read(waiting, 10)[:2] == bytes([5, 0])
                verify_echo(waiting)
            # Disconnect while the DNS worker is active. A late result must
            # never reach a new connection reusing the old fd or event slot.
            with closing(connect(address, port, b"held.test")):
                held(proxy)
            socks(address, "localhost", port)
            release(proxy)
            with closing(connect(address, port, b"missing.test")) as missing:
                assert read(missing, 10)[:2] == bytes([5, 4])
            with socket.create_connection(address, timeout=3) as waiting:
                host = f"held.test:{port}"
                waiting.sendall(f"CONNECT {host} HTTP/1.1\r\nHost: {host}\r\n\r\n".encode())
                held(proxy)
                socks(address, "localhost", port)
                release(proxy)
                assert read(waiting, 19) == b"HTTP/1.1 200 OK\r\n\r\n"
                verify_echo(waiting)
            print("Concurrent SOCKS5/CONNECT, cancellation and DNS failure passed")
        finally:
            proxy.terminate()


if __name__ == "__main__":
    run(sys.argv[1])
