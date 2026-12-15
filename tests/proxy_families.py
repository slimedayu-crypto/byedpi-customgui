"""Probe both proxy protocols and address families using loopback servers only."""

import socket
import socketserver
import struct
import subprocess
import sys
import threading
import time
from contextlib import contextmanager


class Echo(socketserver.BaseRequestHandler):
    def handle(self):
        self.request.settimeout(4)
        while data := self.request.recv(128):
            self.request.sendall(data)


class Server6(socketserver.ThreadingTCPServer):
    address_family = socket.AF_INET6


@contextmanager
def echo_port(host):
    cls = Server6 if ":" in host else socketserver.ThreadingTCPServer
    with cls((host, 0), Echo) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            yield server.server_address[1]
        finally:
            server.shutdown()


def read(client, length):
    data = b""
    while len(data) < length:
        part = client.recv(length - len(data))
        if not part:
            raise ConnectionError("Unexpected EOF")
        data += part
    return data


def verify_echo(client):
    message = b"echo test"
    client.sendall(message)
    assert read(client, len(message)) == message


def socks(endpoint, host, port, reject=False):
    with socket.create_connection(endpoint, timeout=3) as client:
        client.sendall(bytes([5, 1, 0]))
        assert read(client, 2) == bytes([5, 0])
        if host == "localhost":
            dest = bytes([3, len(host)]) + host.encode()
        elif ":" in host:
            dest = bytes([4]) + socket.inet_pton(socket.AF_INET6, host)
        else:
            dest = bytes([1]) + socket.inet_aton(host)
        client.sendall(bytes([5, 1, 0]) + dest + struct.pack("!H", port))
        reply = read(client, 4)
        if reject:
            assert reply[:2] == bytes([5, 8]), reply  # address type not supported
            return
        assert reply[:2] == bytes([5, 0]), reply
        read(client, 6 if reply[3] == 1 else 18)
        verify_echo(client)


def http_connect(endpoint, port):
    target = f"127.0.0.1:{port}"
    with socket.create_connection(endpoint, timeout=3) as client:
        client.sendall(f"CONNECT {target} HTTP/1.1\r\nHost: {target}\r\n\r\n".encode())
        header = b""
        while not header.endswith(b"\r\n\r\n"):
            header += read(client, 1)
            assert len(header) < 8192
        assert header.startswith(b"HTTP/1.1 200"), header
        verify_echo(client)


def run(host, ipv6, port4, port6):
    with socket.socket(socket.AF_INET6 if ":" in host else socket.AF_INET) as probe:
        probe.bind((host, 0))
        port = probe.getsockname()[1]
    endpoint = (host, port)
    # Match Configuration.engineArguments, including the original listener args.
    args = [sys.argv[1]]
    if not ipv6:
        args += ["--no-ipv6", "--conn-ip", "0.0.0.0"]
    listener = "[::1]" if host == "::1" else host
    args += ["--ip", f"socks://{listener}", "--ip", f"http://{listener}", "--ip", host, "--port", str(port)]
    with subprocess.Popen(args) as proxy:
        try:
            for _ in range(100):
                try:
                    socks(endpoint, "127.0.0.1", port4)
                    break
                except ConnectionRefusedError:
                    time.sleep(0.02)
            else:
                raise TimeoutError("Proxy failed to start")
            # localhost can resolve to ::1 first. Only IPv4 listens on port4.
            socks(endpoint, "localhost", port4)
            http_connect(endpoint, port4)
            socks(endpoint, "::1", port6, reject=not ipv6)
            print(f"SOCKS5 and HTTP CONNECT passed on {host}, outbound IPv6={ipv6}")
        finally:
            proxy.terminate()


if __name__ == "__main__":
    with echo_port("127.0.0.1") as v4, echo_port("::1") as v6:
        for address in ("127.0.0.1", "::1"):
            for enabled in (False, True):
                run(address, enabled, v4, v6)
