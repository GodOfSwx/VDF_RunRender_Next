import math, struct, zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / 'runtime/src/main/resources/assets/vdfrunrender/textures/vfx'

def chunk(kind, data):
    return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data) & 0xffffffff)

def save_png_rgba(filename, width, height, pixel_func):
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            r, g, b, a = pixel_func(x, y, width, height)
            raw.extend((
                max(0, min(255, round(r * 255))),
                max(0, min(255, round(g * 255))),
                max(0, min(255, round(b * 255))),
                max(0, min(255, round(a * 255)))
            ))
    data = (
        b'\x89PNG\r\n\x1a\n' +
        chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 6, 0, 0, 0)) +
        chunk(b'IDAT', zlib.compress(bytes(raw), 9)) +
        chunk(b'IEND', b'')
    )
    ROOT.mkdir(parents=True, exist_ok=True)
    out_path = ROOT / filename
    out_path.write_bytes(data)
    print(f"Generated {out_path} ({width}x{height}, {len(data)} bytes)")

# 1. Clean, Razor-Sharp Anime Shockwave Ring (No petals, pure sonic/gravitational wavefront)
def anime_ring(x, y, w, h):
    px = (x + 0.5 - w / 2) / (w / 2)
    py = (y + 0.5 - h / 2) / (h / 2)
    r = math.hypot(px, py)
    if r > 0.98 or r < 0.1:
        return 0, 0, 0, 0
    
    # Sharp primary ring at r = 0.72
    dist = abs(r - 0.72)
    sharp_crest = math.exp(-((dist / 0.028) ** 2))
    soft_glow = math.exp(-((dist / 0.10) ** 2)) * 0.45
    inner_fade = max(0.0, 1.0 - (abs(r - 0.65) / 0.15)) * 0.2
    
    intensity = min(1.0, sharp_crest + soft_glow + inner_fade)
    if intensity < 0.01:
        return 0, 0, 0, 0
    
    # Electric white-violet core, pure magenta-purple edges
    core = sharp_crest ** 3
    r_col = 0.85 + 0.15 * core
    g_col = 0.35 + 0.65 * core
    b_col = 1.0
    return r_col, g_col, b_col, intensity

# 2. Electric Arcs / Chaotic Tendrils (Anime lightning crackle)
def anime_arcs(x, y, w, h):
    px = (x + 0.5 - w / 2) / (w / 2)
    py = (y + 0.5 - h / 2) / (h / 2)
    r = math.hypot(px, py)
    if r > 0.95 or r < 0.05:
        return 0, 0, 0, 0
    angle = math.atan2(py, px)
    
    # Multiple asymmetric fractal lightning bolts
    val = 0.0
    for freq, phase, w_bolt in [(5, 0.4, 0.018), (8, 2.1, 0.022), (13, 4.3, 0.016)]:
        wave = 0.18 * math.sin(freq * angle + phase) + 0.06 * math.sin(freq * 3 * angle)
        dist = abs(r - (0.55 + wave))
        val += math.exp(-((dist / w_bolt) ** 2)) * 0.8
        val += math.exp(-((dist / (w_bolt * 4)) ** 2)) * 0.25
    
    val *= max(0.0, 1.0 - r)
    val = min(1.0, val)
    if val < 0.01:
        return 0, 0, 0, 0
    
    core = val ** 3
    return 0.9 + 0.1 * core, 0.5 + 0.5 * core, 1.0, val

if __name__ == '__main__':
    save_png_rgba('hollow_purple_ring.png', 256, 256, anime_ring)
    save_png_rgba('hollow_purple_lightning.png', 256, 256, anime_arcs)
