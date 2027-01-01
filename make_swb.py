import zipfile, json, os, zlib, struct

sc_id = "601"

def make_png(w, h):
    raw = bytearray()
    cx, cy = w // 2, h // 2
    for y in range(h):
        raw.append(0)
        for x in range(w):
            d = ((x - cx)**2 + (y - cy)**2) ** 0.5
            if d < 18:
                raw.extend([0, 240, 255, 255])
            elif 26 <= d <= 31:
                raw.extend([0, 240, 255, 255])
            elif 38 <= d <= 42:
                raw.extend([56, 189, 248, 255])
            else:
                raw.extend([4, 9, 20, 255])
    def chunk(t, b):
        return struct.pack(">I", len(b)) + t + b + struct.pack(">I", zlib.crc32(t + b) & 0xffffffff)
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(bytes(raw))) + chunk(b"IEND", b"")

project_meta = {
    "sc_id": sc_id,
    "my_app_name": "Jarvas 10.30.1",
    "my_sc_pkg_name": "com.jarvas.assistant",
    "my_ws_name": "Jarvas10301",
    "sc_ver_code": "2",
    "sc_ver_name": "10.30.1",
    "color_primary": "#00F0FF",
    "color_primary_dark": "#040914",
    "color_accent": "#FFD166",
    "custom_icon": True,
    "powered_by": "Powered by Jilowa"
}

file_meta = {
    "activity": [
        {"fileName": "main.xml", "javaName": "MainActivity.java", "type": 1, "orientation": 1, "theme": 0, "fab": False, "drawer": False, "toolbar": False}
    ],
    "customView": []
}

with zipfile.ZipFile("Jarvas-10.30.1-PoweredByJilowa.swb", "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr(f"data/{sc_id}/project", json.dumps(project_meta))
    z.writestr(f"data/{sc_id}/file", json.dumps(file_meta))
    z.writestr(f"data/{sc_id}/view", "{}")
    z.writestr(f"data/{sc_id}/logic", "{}")
    z.writestr(f"data/{sc_id}/library", "{\"admob\":{\"useYn\":\"N\"},\"firebase\":{\"useYn\":\"N\"},\"compat\":{\"useYn\":\"Y\"}}")
    z.writestr(f"resources/icons/{sc_id}/icon.png", make_png(96, 96))
    for root, _, files in os.walk("app/src/main"):
        for f in files:
            full = os.path.join(root, f)
            z.write(full, f"src_kotlin_xml/{os.path.relpath(full, 'app/src/main')}")

print("✅ Sketchware Pro SWB generated successfully!")
