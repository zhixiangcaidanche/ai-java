"""Render before/after comparisons of each removal mode."""
import os
import shutil
import subprocess
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFont

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from selftest import ROOT, TOOL, VENV_PY, blend, corner_logo_layer, load_sources, tiled_layer

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "demo")
FONT = "/System/Library/Fonts/Supplemental/Arial Bold.ttf"


def label(img, text):
    im = Image.fromarray(img)
    d = ImageDraw.Draw(im)
    f = ImageFont.truetype(FONT, 22)
    d.rectangle([0, 0, 150, 34], fill=(0, 0, 0))
    d.text((10, 6), text, font=f, fill=(255, 255, 255))
    return np.asarray(im)


def run(cmd):
    subprocess.run(cmd, capture_output=True, text=True)


def main():
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(OUT, exist_ok=True)
    srcs = load_sources()
    name, clean = srcs[3]

    # --- tiled watermark demo
    layer, alpha = tiled_layer()
    wm_dir = os.path.join(OUT, "_wm_tiled")
    os.makedirs(wm_dir, exist_ok=True)
    for n, im in srcs:
        blend(im, layer, alpha).save(os.path.join(wm_dir, n))
    out_dir = os.path.join(OUT, "_out_tiled")
    run([VENV_PY, os.path.join(TOOL, "remove.py"), "batch", wm_dir, "--out", out_dir,
         "--detect"])
    got = np.asarray(Image.open(os.path.join(out_dir, name)).convert("RGB"))
    wmimg = np.asarray(Image.open(os.path.join(wm_dir, name)).convert("RGB"))
    cln = np.asarray(clean.convert("RGB"))
    panel = np.hstack([label(cln, "original"), label(wmimg, "watermarked"),
                       label(got, "batch removed")])
    Image.fromarray(panel).save(os.path.join(OUT, "demo_tiled.png"))

    # --- corner logo demo
    layer2, alpha2 = corner_logo_layer()
    wm_dir2 = os.path.join(OUT, "_wm_corner")
    os.makedirs(wm_dir2, exist_ok=True)
    for n, im in srcs:
        blend(im, layer2, alpha2).save(os.path.join(wm_dir2, n))
    out_dir2 = os.path.join(OUT, "_out_corner")
    run([VENV_PY, os.path.join(TOOL, "remove.py"), "region", wm_dir2,
         "--out", out_dir2, "--vlm"])
    got2 = np.asarray(Image.open(os.path.join(out_dir2, name)).convert("RGB"))
    wmimg2 = np.asarray(Image.open(os.path.join(wm_dir2, name)).convert("RGB"))
    panel2 = np.hstack([label(cln, "original"), label(wmimg2, "watermarked"),
                        label(got2, "vlm + fill removed")])
    Image.fromarray(panel2).save(os.path.join(OUT, "demo_corner.png"))
    print("wrote", os.path.join(OUT, "demo_tiled.png"))
    print("wrote", os.path.join(OUT, "demo_corner.png"))


if __name__ == "__main__":
    main()
