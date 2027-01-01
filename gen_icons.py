import os, zlib, struct

def make_jarvis_png(size):
    raw = bytearray()
    cx, cy = size / 2.0, size / 2.0
    r_outer = size * 0.44
    r_mid = size * 0.30
    r_core = size * 0.16
    for y in range(size):
        raw.append(0)
        for x in range(size):
            d = ((x - cx)**2 + (y - cy)**2) ** 0.5
            if d <= r_core:
                raw.extend([220, 252, 255, 255])
            elif d <= r_core + size * 0.04:
                raw.extend([0, 240, 255, 255])
            elif abs(d - r_mid) <= size * 0.035:
                raw.extend([0, 240, 255, 255])
            elif abs(d - r_outer) <= size * 0.045:
                raw.extend([56, 189, 248, 255])
            elif d < r_outer:
                raw.extend([8, 22, 48, 255])
            else:
                raw.extend([4, 9, 20, 255])
    def chunk(t, b):
        return struct.pack(">I", len(b)) + t + b + struct.pack(">I", zlib.crc32(t + b) & 0xffffffff)
    ihdr = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(bytes(raw))) + chunk(b"IEND", b"")

densities = {"mipmap-mdpi": 48, "mipmap-hdpi": 72, "mipmap-xhdpi": 96, "mipmap-xxhdpi": 144, "mipmap-xxxhdpi": 192}
for folder, sz in densities.items():
    p = f"app/src/main/res/{folder}"
    os.makedirs(p, exist_ok=True)
    png = make_jarvis_png(sz)
    open(f"{p}/ic_launcher.png", "wb").write(png)
    open(f"{p}/ic_launcher_round.png", "wb").write(png)
print("✅ High-Res Jarvis PNG Icons Created!")
