"""Split normal client handshakes across TCP writes, using only loopback."""
import socket
import subprocess
import sys
import time

from proxy_families import echo_port, read, socks, verify_echo


def fragmented(client, data, cuts):
    start = 0
    for end in cuts:
        client.sendall(data[start:end])
        time.sleep(.035)
        start = end
    client.sendall(data[start:])


def exchange(address, port, case):
    with socket.create_connection(address, timeout=2) as client:
        client.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        if case == "CONNECT":
            target = f"localhost:{port}"
            request = f"CONNECT {target} HTTP/1.1\r\nHost: {target}\r\n\r\n".encode()
            fragmented(client, request, [3, 9, request.index(b"Host:"), len(request) - 2])
            assert read(client, 19) == b"HTTP/1.1 200 OK\r\n\r\n"
        else:
            fragmented(client, bytes([5, 1, 0]), [1, 2] if case == "greeting" else [])
            assert read(client, 2) == bytes([5, 0])
            host = bytes([3, 9]) + b"localhost" if case == "domain" else bytes([1, 127, 0, 0, 1])
            request = bytes([5, 1, 0]) + host + port.to_bytes(2, "big")
            fragmented(client, request, [2, 4, 8, len(request) - 1] if case != "greeting" else [])
            assert read(client, 10)[:2] == bytes([5, 0])
        verify_echo(client)


def run(path):
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        address = listener.getsockname()
    args = [path, "--ip", "socks://127.0.0.1", "--ip", "http://127.0.0.1",
            "--no-ipv6", "--conn-ip", "0.0.0.0", "--port", str(address[1])]
    with echo_port("127.0.0.1") as port, subprocess.Popen(args) as proxy:
        try:
            for _ in range(80):
                try:
                    socks(address, "localhost", port)
                    break
                except ConnectionRefusedError:
                    time.sleep(.025)
            else:
                raise TimeoutError("Proxy startup")
            failures = {}
            for case in ["greeting", "IPv4", "domain", "CONNECT"]:
                try:
                    exchange(address, port, case)
                except (OSError, AssertionError) as exc:
                    failures[case] = repr(exc)
                socks(address, "localhost", port)
            assert not failures, failures
            print("Split SOCKS5 greetings, IP/domain requests and HTTP CONNECT passed")
        finally:
            proxy.terminate()


if __name__ == "__main__":
    run(sys.argv[1])
