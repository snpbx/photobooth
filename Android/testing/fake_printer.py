"""A pretend TSPL printer on port 9100, for testing the booth without paper.

Saves each job as jobN.bin and decodes every BITMAP in it to jobN-K.png, then
prints the commands around them. Point the booth at this Mac's address on
port 9100 (from the Android emulator, 10.0.2.2).

    python3 fake_printer.py <output folder>
"""
import socket, sys, zlib, struct, re

out = sys.argv[1]
s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
s.bind(("0.0.0.0", 9100)); s.listen(1)


def png(path, w, h, rows):
    raw = b"".join(b"\x00" + r for r in rows)
    def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    open(path, "wb").write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 1, 0, 0, 0, 0))
                           + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


n = 0
while True:
    c, _ = s.accept(); c.settimeout(3); data = b""
    try:
        while True:
            b = c.recv(65536)
            if not b: break
            data += b
    except socket.timeout:
        pass
    c.close(); n += 1
    open(f"{out}/job{n}.bin", "wb").write(data)
    pos = 0; k = 0; cmds = []
    pat = re.compile(rb"BITMAP (\d+),(\d+),(\d+),(\d+),(\d+),")
    while True:
        m = pat.search(data, pos)
        if not m:
            cmds += [l for l in data[pos:].decode(errors="replace").split("\r\n") if l.strip()]; break
        cmds += [l for l in data[pos:m.start()].decode(errors="replace").split("\r\n") if l.strip()]
        bpr, h = int(m.group(3)), int(m.group(4)); bits = data[m.end(): m.end() + bpr * h]
        k += 1; png(f"{out}/job{n}-{k}.png", bpr * 8, h, [bits[i * bpr:(i + 1) * bpr] for i in range(h)])
        cmds.append(f"BITMAP at {m.group(1).decode()},{m.group(2).decode()} {bpr}x{h} -> job{n}-{k}.png"); pos = m.end() + bpr * h
    print(f"job{n}: {len(data)} bytes, {k} label(s)\n  " + "\n  ".join(cmds), flush=True)
