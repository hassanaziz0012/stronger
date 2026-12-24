#!/usr/bin/env python3
"""Sends one request to MaestroServer.java, one argument per line, and prints the answer.
Usage: maestro.py <socket> flow <file> <output folder> [KEY=VALUE ...] | maestro.py <socket> hierarchy
Exits 1 if the flow failed, or if Maestro isn't there."""
import socket
import sys

if any("\n" in a for a in sys.argv):
    sys.exit("maestro.py: a line break in an argument")
try:
    with socket.socket(socket.AF_UNIX) as s:
        s.connect(sys.argv[1])
        s.sendall("\n".join(sys.argv[2:]).encode())
        s.shutdown(socket.SHUT_WR)
        answer = b"".join(iter(lambda: s.recv(65536), b"")).decode()
except OSError as e:
    sys.exit(f"Maestro isn't running: {e}")
state, _, text = answer.partition("\n")
if text:
    print(text.rstrip("\n"))
sys.exit(state != "ok")
