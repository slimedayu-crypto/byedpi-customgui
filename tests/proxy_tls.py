"""Check real, fresh TLS connections over each short preset. No external traffic."""
import shlex
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path
from proxy_families import read


def server(listener, tls):
    while True:
        try:
            sock, _ = listener.accept()
        except OSError:
            return
        try:
            sock.settimeout(3)
            with tls.wrap_socket(sock, server_side=True) as conn:
                if read(conn, 18) == b"GET / HTTP/1.0\r\n\r\n":
                    conn.sendall(b"HTTP/1.0 200 OK\r\nContent-Length: 2\r\n\r\nOK")
        except OSError:
            sock.close()


def probe(endpoint, port, tls):
    with socket.create_connection(endpoint, timeout=3) as client:
        client.sendall(bytes([5, 1, 0]))
        assert read(client, 2) == bytes([5, 0])
        client.sendall(bytes([5, 1, 0, 1, 127, 0, 0, 1]) + port.to_bytes(2, "big"))
        assert read(client, 10)[:2] == bytes([5, 0])
        with tls.wrap_socket(client, server_hostname="local.example.test") as conn:
            conn.sendall(b"GET / HTTP/1.0\r\n\r\n")
            assert read(conn, 40) == b"HTTP/1.0 200 OK\r\nContent-Length: 2\r\n\r\nOK"


def check(path, preset, port, tls):
    with socket.socket() as tmp:
        tmp.bind(("127.0.0.1", 0))
        address = tmp.getsockname()
    args = [path, "--no-ipv6", "--conn-ip", "0.0.0.0", "--ip", "127.0.0.1",
            "--port", str(address[1])] + shlex.split(preset)
    with subprocess.Popen(args) as proxy:
        try:
            for _ in range(100):
                try:
                    probe(address, port, tls)
                    break
                except ConnectionRefusedError:
                    time.sleep(.02)
            else:
                raise TimeoutError("Proxy startup")
            for _ in range(2):
                probe(address, port, tls)
            print("TLS + HTTP 200, 3/3:", preset)
        finally:
            proxy.terminate()


def certs(folder):
    crt, key = folder + "/local.crt", folder + "/local.key"
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                    "-subj", "/CN=local.example.test", "-addext", "subjectAltName=DNS:local.example.test",
                    "-keyout", key, "-out", crt], check=True, stderr=subprocess.DEVNULL)
    srv = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    srv.load_cert_chain(crt, key)
    return srv, ssl.create_default_context(cafile=crt)


if __name__ == "__main__":
    presets = Path("app/src/main/assets/proxytest_light.list").read_text().strip().splitlines()
    assert len(presets) == len(set(presets)) > 0
    with tempfile.TemporaryDirectory() as folder, socket.socket() as listener:
        srv, client = certs(folder)
        listener.bind(("127.0.0.1", 0))
        listener.listen()
        threading.Thread(target=server, args=(listener, srv), daemon=True).start()
        for line in presets:
            check(sys.argv[1], line, listener.getsockname()[1], client)
