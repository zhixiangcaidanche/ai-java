#!/usr/bin/env python3
"""Ground-truth validation for the watermark removal pipeline.

Builds a synthetic dataset (clean source images + a known watermark layer at a
known alpha), runs each removal mode, and reports PSNR / SSIM against the clean
originals. A watermark-free baseline is included so the numbers are readable.
"""
from __future__ import annotations

import os
import shutil
import subprocess
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOOL = os.path.join(ROOT, "wm_tool")
VENV_PY = os.path.join(ROOT, ".venv-wm", "bin", "python")
WORK = os.path.join(TOOL, "_selftest")
FONT_BOLD = "/System/Library/Fonts/Supplemental/Arial Bold.ttf"
SIZE = 512

sys.path.insert(0, TOOL)


# ----------------------------------------------------------------- dataset gen
def load_sources():
    """Varied clean content so the across-stack median can cancel content edges."""
    out, seen = [], set()

    def add(name, im):
        if name not in seen:
            seen.add(name)
            out.append((name, im))

    champ_dir = os.path.join(ROOT, "lol-coach/assets/champions")
    if os.path.isdir(champ_dir):
        for fn in sorted(os.listdir(champ_dir))[:8]:
            try:
                im = Image.open(os.path.join(champ_dir, fn)).convert("RGB")
            except Exception:
                continue
            add(f"champ_{fn[:-4]}.png", im.resize((SIZE, SIZE), Image.LANCZOS))

    item_dir = os.path.join(ROOT, "lol-coach/assets/items")
    if os.path.isdir(item_dir):
        for fn in sorted(os.listdir(item_dir))[:6]:
            try:
                im = Image.open(os.path.join(item_dir, fn)).convert("RGB")
            except Exception:
                continue
            add(f"item_{fn[:-4]}.png", im.resize((SIZE, SIZE), Image.LANCZOS))

    picks = [
        (os.path.join(ROOT, "keyboard-configurator/preview.jpg"), (300, 250)),
        (os.path.join(ROOT, "keyboard-configurator/.shots/mp-home-full.png"), (60, 200)),
        (os.path.join(ROOT, "keyboard-configurator/.shots/atlas-space.png"), (0, 0)),
        (os.path.join(ROOT, "keyboard-configurator/.shots/plate-compare.png"), (0, 0)),
        (os.path.join(ROOT, "keyboard-configurator/.shots/parts-pcb-solder.png"), (0, 0)),
    ]
    for path, (ox, oy) in picks:
        if not os.path.exists(path):
            continue
        im = Image.open(path).convert("RGB")
        w, h = im.size
        if w < SIZE or h < SIZE:
            continue
        ox, oy = min(ox, w - SIZE), min(oy, h - SIZE)
        im = im.crop((ox, oy, ox + SIZE, oy + SIZE)).resize((SIZE, SIZE), Image.LANCZOS)
        add(f"{os.path.basename(path)[:-4]}_{ox}.png", im)
    return out


def tiled_layer(size=SIZE, alpha=0.20, angle=28, step=260):
    """White 'DEMO' text tiled across the frame - a classic tiled watermark."""
    layer = Image.new("L", (size * 2, size * 2), 0)
    d = ImageDraw.Draw(layer)
    f = ImageFont.truetype(FONT_BOLD, 46)
    for y in range(0, size * 2, step):
        for x in range(0, size * 2, step):
            d.text((x, y), "DEMO", font=f, fill=255)
    if angle:
        layer = layer.rotate(angle, resample=Image.BICUBIC, center=(size, size))
    return layer.crop((size // 2, size // 2, size // 2 + size, size // 2 + size)), alpha


def corner_logo_layer(size=SIZE, alpha=0.28):
    """Bottom-right 'SAMPLE' logo block - a local watermark."""
    layer = Image.new("L", (size, size), 0)
    d = ImageDraw.Draw(layer)
    f = ImageFont.truetype(FONT_BOLD, 30)
    tw = d.textlength("SAMPLE", font=f)
    box = (size - tw - 46, size - 62, size - 18, size - 22)
    d.rounded_rectangle(box, radius=8, fill=255)
    d.text((box[0] + 14, box[1] + 12), "SAMPLE", font=f, fill=0)
    return layer, alpha


def blend(img, layer, alpha):
    a = np.asarray(layer, np.float32) / 255.0 * alpha
    base = np.asarray(img, np.float32)
    out = base * (1 - a[..., None]) + 255.0 * a[..., None]
    return Image.fromarray(np.clip(out, 0, 255).astype(np.uint8))


# --------------------------------------------------------------------- metrics
def psnr(a, b):
    a, b = np.asarray(a, np.float32), np.asarray(b, np.float32)
    mse = np.mean((a - b) ** 2)
    return 99.0 if mse < 1e-9 else float(10 * np.log10(255.0 ** 2 / mse))


def ssim(a, b):
    a = cv2.cvtColor(np.asarray(a), cv2.COLOR_RGB2GRAY).astype(np.float32)
    b = cv2.cvtColor(np.asarray(b), cv2.COLOR_RGB2GRAY).astype(np.float32)
    C1, C2 = (0.01 * 255) ** 2, (0.03 * 255) ** 2
    mu_a = cv2.GaussianBlur(a, (11, 11), 1.5)
    mu_b = cv2.GaussianBlur(b, (11, 11), 1.5)
    saa = cv2.GaussianBlur(a * a, (11, 11), 1.5) - mu_a ** 2
    sbb = cv2.GaussianBlur(b * b, (11, 11), 1.5) - mu_b ** 2
    sab = cv2.GaussianBlur(a * b, (11, 11), 1.5) - mu_a * mu_b
    s = ((2 * mu_a * mu_b + C1) * (2 * sab + C2)) / \
        ((mu_a ** 2 + mu_b ** 2 + C1) * (saa + sbb + C2))
    return float(s.mean())


def evaluate(clean_dir, out_dir):
    ps, ss = [], []
    for fn in sorted(os.listdir(clean_dir)):
        if not fn.lower().endswith((".png", ".jpg", ".jpeg")):
            continue
        p = os.path.join(out_dir, fn)
        if not os.path.exists(p):
            continue
        c = Image.open(os.path.join(clean_dir, fn)).convert("RGB")
        r = Image.open(p).convert("RGB")
        if r.size != c.size:
            r = r.resize(c.size)
        ps.append(psnr(c, r))
        ss.append(ssim(c, r))
    return (float(np.mean(ps)), float(np.mean(ss))) if ps else (0.0, 0.0)


def run(cmd):
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        print("  ! failed:", r.stdout.strip()[-200:], r.stderr.strip()[-200:])
    else:
        out = r.stdout.strip().splitlines()[-1:] or [""]
        print("   ->", out[0][:150])
    return r.returncode


def scenario(name, srcs, layer, alpha):
    print(f"\n=== {name}  (alpha={alpha}) ===")
    wm_dir = os.path.join(WORK, f"wm_{name}")
    clean_dir = os.path.join(WORK, "clean")
    os.makedirs(wm_dir, exist_ok=True)
    for n, im in srcs:
        blend(im, layer, alpha).save(os.path.join(wm_dir, n))

    base = evaluate(clean_dir, wm_dir)
    print(f"  baseline (watermarked)      PSNR {base[0]:6.2f}  SSIM {base[1]:.4f}")

    trials = {
        "batch --detect": ["batch", "--detect"],
        "batch --detect --fill": ["batch", "--detect", "--fill"],
        "batch --detect --alpha(oracle)": ["batch", "--detect", "--alpha", str(alpha)],
        "region --auto-region": ["region", "--auto-region"],
        "region --region(oracle)": ["region", "--region",
                                    "%d,%d,%d,%d" % (SIZE - 210, SIZE - 76, 200, 60)],
        "tile": ["tile"],
    }
    for label, extra in trials.items():
        out_dir = os.path.join(WORK, f"out_{name}_{label.split()[0]}"
                                      f"{'_fill' if '--fill' in extra else ''}"
                                      f"{'_alpha' if '--alpha' in extra else ''}"
                                      f"{'_auto' if '--auto-region' in extra else ''}"
                                      f"{'_oracle' if 'oracle' in label else ''}")
        if os.path.isdir(out_dir):
            shutil.rmtree(out_dir)
        run([VENV_PY, os.path.join(TOOL, "remove.py"), extra[0], wm_dir,
             "--out", out_dir] + extra[1:])
        r = evaluate(clean_dir, out_dir)
        flag = "  <-- better" if r[0] > base[0] else "  (worse than baseline)"
        print(f"  {label:30s} PSNR {r[0]:6.2f}  SSIM {r[1]:.4f}{flag}")


def main():
    for sub in ("clean",):
        d = os.path.join(WORK, sub)
        if os.path.isdir(d):
            shutil.rmtree(d)
        os.makedirs(d, exist_ok=True)
    srcs = load_sources()
    print(f"clean source images: {len(srcs)}")
    for n, im in srcs:
        im.save(os.path.join(WORK, "clean", n))

    scenario("tiled", srcs, *tiled_layer())
    scenario("grid", srcs, *tiled_layer(angle=0, step=170))
    scenario("corner", srcs, *corner_logo_layer())
    print("\nworkdir:", WORK)


if __name__ == "__main__":
    main()
