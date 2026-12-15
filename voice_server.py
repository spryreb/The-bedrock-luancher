#!/usr/bin/env python3
"""
Spry CLIENT BE voice relay.

Run it on a PC or VPS that phones can reach:
    python3 voice_server.py 24454
(open UDP port 24454 on your router/firewall)

Then, in the launcher: Home -> Add Minecraft account -> Voice server = your-ip:24454

It only forwards a player's voice to players in the SAME group who are within
RADIUS blocks of them. Players who are far away never receive the audio at all.
Nothing is recorded or stored: packets are forwarded and forgotten.
"""
import socket
import struct
import sys
import time

RADIUS = 32.0
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 24454
STALE_AFTER = 10.0

sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
sock.bind(("0.0.0.0", PORT))
sock.settimeout(1.0)

# address -> {"group": str, "pos": (x, y, z), "has_pos": bool, "seen": float}
clients = {}


def parse(data):
    # [type][nameLen][name][groupLen][group][x y z (3 big-endian floats)][flags][audio...]
    ptype = data[0]
    n = data[1]
    name = data[2:2 + n].decode("utf-8", "replace")
    i = 2 + n
    g = data[i]
    group = data[i + 1:i + 1 + g].decode("utf-8", "replace")
    i += 1 + g
    x, y, z = struct.unpack(">fff", data[i:i + 12])
    i += 12
    flags = data[i]
    i += 1
    return ptype, name, group, (x, y, z), bool(flags & 1), data[i:]


def dist(a, b):
    return ((a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2 + (a[2] - b[2]) ** 2) ** 0.5


print("Voice relay listening on UDP port %d (radius %.0f blocks)" % (PORT, RADIUS))
last_cleanup = time.time()

while True:
    try:
        data, addr = sock.recvfrom(4096)
    except socket.timeout:
        data = None
    except OSError:
        continue

    now = time.time()
    if data:
        try:
            ptype, name, group, pos, has_pos, audio = parse(data)
        except Exception:
            continue

        clients[addr] = {"group": group, "pos": pos, "has_pos": has_pos, "seen": now}

        if ptype == 1 and audio and has_pos:
            for other, info in clients.items():
                if other == addr or info["group"] != group or not info["has_pos"]:
                    continue
                if dist(pos, info["pos"]) <= RADIUS:
                    sock.sendto(data, other)

    if now - last_cleanup > 5:
        for a in [a for a, c in clients.items() if now - c["seen"] > STALE_AFTER]:
            del clients[a]
        last_cleanup = now
