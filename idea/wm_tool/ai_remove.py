#!/usr/bin/env python3
"""AI-assisted watermark removal for stubborn cases.

Runs the images through the image model with an instruction to repaint the
watermark away. This is the fallback when the pixel-exact CV de-blend leaves
ghosts: it cleans up better but it *redraws* the picture, so it is not
lossless and it consumes model quota.

    python ai_remove.py <in_dir> --out <out_dir> [--prompt "..."] [--limit 5]
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import wm  # noqa: E402

DEFAULT_PROMPT = (
    "Remove the watermark from this image. The watermark is a semi-transparent "
    "overlay of text or a logo that was added on top of the picture. "
    "Repaint the areas it covers with the surrounding background so that no "
    "trace of it remains. Keep the rest of the picture exactly as it is - same "
    "subject, same composition, same colors, same text and objects."
)


def _run(cmd, tries=4, timeout=600):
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


def _json_of(txt):
    start = txt.find("{")
    if start < 0:
        raise RuntimeError(f"unexpected response: {txt[:300]}")
    return json.loads(txt[start:])


def upload(path):
    return _json_of(_run(["mcode-tools", "upload_temp_url", path]))["temp_url"]


def aspect_for(w, h):
    best, ratio = "1:1", 1.0
    for name, val in (("1:1", 1.0), ("16:9", 16 / 9), ("9:16", 9 / 16),
                      ("4:3", 4 / 3), ("3:4", 3 / 4), ("21:9", 21 / 9)):
        d = abs(w / h - val)
        if d < ratio - 1e-9:
            best, ratio = name, d
    return best


def generate(url, prompt, aspect, resolution, out_name):
    args = {"requests": [{"prompt": prompt, "input_urls": [url],
                          "aspect_ratio": aspect, "resolution": resolution,
                          "output_file": out_name}]}
    txt = _run(["mcode-tools", "connector", "call",
                "connector__matrix__generate_image", "--args", json.dumps(args)])
    data = _json_of(txt)
    items = data.get("success_items") or []
    if not items:
        raise RuntimeError(f"generation failed: {json.dumps(data)[:300]}")
    node_id = items[0]["node_id"]
    asset = _json_of(_run(["mcode-tools", "get_asset_url", node_id]))
    dl = asset["download_url"]
    dst = os.path.join(OUT_DIR, items[0].get("file_name") or out_name)
    os.makedirs(OUT_DIR, exist_ok=True)
    urllib.request.urlretrieve(dl, dst)
    return dst


OUT_DIR = ""


def main():
    global OUT_DIR
    ap = argparse.ArgumentParser()
    ap.add_argument("inputs", nargs="+")
    ap.add_argument("--out", required=True)
    ap.add_argument("--prompt", default=DEFAULT_PROMPT)
    ap.add_argument("--resolution", default="2K",
                    choices=["1K", "2K", "4K"])
    ap.add_argument("--limit", type=int, default=0, help="0 = no limit")
    args = ap.parse_args()
    OUT_DIR = args.out

    files = wm.list_images(args.inputs)
    if args.limit:
        files = files[:args.limit]
    print(f"{len(files)} image(s) to process")

    done = 0
    for f in files:
        base = os.path.splitext(os.path.basename(f))[0] + ".png"
        try:
            img = wm.imread(f)
            h, w = img.shape[:2]
            url = upload(f)
            dst = generate(url, args.prompt, aspect_for(w, h),
                           args.resolution, base)
            done += 1
            print(f"  ok {os.path.basename(f)} -> {dst}")
        except Exception as e:
            print(f"  ! {os.path.basename(f)}: {e}")
    print(json.dumps({"processed": done, "of": len(files)}, ensure_ascii=False))
    return 0 if done else 1


if __name__ == "__main__":
    sys.exit(main())
