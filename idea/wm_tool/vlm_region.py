#!/usr/bin/env python3
"""Locate a watermark with the vision model and print it as a CLI region.

The vision model is good at telling "this blob in the corner is the watermark"
apart from ordinary content, which is exactly the judgement the pure-CV region
detector struggles with on a single image.

    python vlm_region.py <image> [--image-size WxH] [--mask out.png]

Prints:  REGION x,y,w,h
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import wm  # noqa: E402

PROMPT = (
    "Look at this image and find the watermark: a semi-transparent logo, "
    "wordmark, stock-photo banner, or repeated text overlay that was added on "
    "top of the picture (not part of the photographed scene itself).\n"
    "Report the image size and every watermark area.\n"
    "Answer with JSON only, no prose:\n"
    '{"width": <img_w>, "height": <img_h>, "boxes": [[x, y, w, h], ...]}\n'
    "Coordinates are pixels, origin at the top-left. "
    "Use [] if the image carries no watermark."
)


def _run(cmd, tries=5, timeout=300):
    last = ""
    for i in range(tries):
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
        if r.returncode == 0:
            return r.stdout
        last = (r.stderr.strip() or r.stdout.strip())
        if not any(k in last for k in ("ECONNRESET", "CONNECT_TIMEOUT",
                                        "Network request failed")):
            break
        time.sleep(2 + 2 * i)
    raise RuntimeError(last)


def upload(path):
    txt = _run(["mcode-tools", "upload_temp_url", path])
    start = txt.find("{")
    if start < 0:
        raise RuntimeError(f"unexpected upload response: {txt[:200]}")
    return json.loads(txt[start:])["temp_url"]


def ask(url):
    args = json.dumps({"image_info": [{"url": url, "prompt": PROMPT}]})
    txt = _run(["mcode-tools", "connector", "call",
                "connector__matrix__describe_images", "--args", args])
    start = txt.find("{")
    if start < 0:
        raise RuntimeError(f"unexpected response: {txt[:300]}")
    return json.loads(txt[start:])


def parse_boxes(payload):
    """Pull the model's answer out of the connector's nested response."""
    cands = []
    if isinstance(payload, dict):
        for r in payload.get("results") or []:
            if isinstance(r, dict):
                for k in ("description", "text", "answer", "content"):
                    if isinstance(r.get(k), str):
                        cands.append(r[k])
        for k in ("description", "text", "answer"):
            if isinstance(payload.get(k), str):
                cands.append(payload[k])
    if isinstance(payload, str):
        cands.append(payload)

    for c in cands:
        try:
            d = json.loads(c)
        except json.JSONDecodeError:
            m = re.search(r"\{.*\}", c, re.S)
            if not m:
                continue
            try:
                d = json.loads(m.group(0))
            except json.JSONDecodeError:
                continue
        if isinstance(d, dict) and "boxes" in d:
            return d
    return None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("image")
    ap.add_argument("--mask", default=None, help="also save a mask png here")
    ap.add_argument("--grow", type=int, default=6)
    args = ap.parse_args()

    img = wm.imread(args.image)
    h, w = img.shape[:2]

    url = upload(args.image)
    payload = ask(url)
    data = parse_boxes(payload)
    if not data or not data.get("boxes"):
        print("no watermark reported")
        return 1

    boxes = []
    # the model answers in its own resized coordinate space - rescale to ours
    rw = float(data.get("width") or w) or w
    rh = float(data.get("height") or h) or h
    sx, sy = w / rw, h / rh
    for b in data["boxes"][:8]:
        x, y, bw, bh = [float(v) for v in b[:4]]
        x, y = int(round(x * sx)), int(round(y * sy))
        bw, bh = int(round(bw * sx)), int(round(bh * sy))
        boxes.append((max(0, x), max(0, y), min(max(bw, 1), w), min(max(bh, 1), h)))
    if not boxes:
        print("no watermark reported")
        return 1

    x0 = min(b[0] for b in boxes)
    y0 = min(b[1] for b in boxes)
    x1 = max(b[0] + b[2] for b in boxes)
    y1 = max(b[1] + b[3] for b in boxes)
    region = (x0, y0, x1 - x0, y1 - y0)
    print(f"REGION {region[0]},{region[1]},{region[2]},{region[3]}")

    if args.mask:
        m = wm.bbox_to_mask((h, w), region, grow=args.grow)
        wm.imwrite(args.mask, m)
        print(f"mask -> {args.mask}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
