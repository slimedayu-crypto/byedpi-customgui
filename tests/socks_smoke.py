"""Exercise the Android listener guard against a local echo server, without internet traffic."""
import concurrent.futures
import socket
import socketserver
import subprocess
import sys
import threading
import time


class Echo(socketserver.BaseRequestHandler):
    def handle(self):
        self.request.sendall(self.request.recv(256))


class Server(socketserver.ThreadingTCPServer):
    request_queue_size = 64


def receive(client, count):
    data = b""
    while len(data) < count:
        part = client.recv(count - len(data))
        assert part, "unexpected end of stream"
        data += part
    return data


def exchange(number):
    with socket.create_connection(("127.0.0.1", port), timeout=4) as client:
        client.sendall(bytes([5, 1, 0]))
        assert receive(client, 2) == bytes([5, 0])
        client.sendall(bytes([5, 1, 0, 1, 127, 0, 0, 1]) + server.server_address[1].to_bytes(2, "big"))
        reply = receive(client, 4)
        assert reply[:2] == bytes([5, 0]), reply
        receive(client, 6 if reply[3] == 1 else 18)
        message = f"request {number}".encode()
        client.sendall(message)
        assert receive(client, len(message)) == message


with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    port = probe.getsockname()[1]

cmd = [sys.argv[1], "--port", str(port), "--ip"]
assert subprocess.run(cmd + ["0.0.0.0"], timeout=3).returncode != 0
with Server(("127.0.0.1", 0), Echo) as server, subprocess.Popen(cmd + ["127.0.0.1"]) as proxy:
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        for attempt in range(50):
            try:
                exchange(0)
                break
            except ConnectionRefusedError:
                time.sleep(.02)
        else:
            raise RuntimeError("SOCKS5 startup failed")
        with concurrent.futures.ThreadPoolExecutor(16) as pool:
            list(pool.map(exchange, range(1, 65)))
        print("Loopback SOCKS5: 65 exchanges passed")
    finally:
        proxy.terminate()
        server.shutdown()
