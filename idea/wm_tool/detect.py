#!/usr/bin/env python3
"""Scan images for repeated / tiled watermark signatures.

A tiled watermark (the common case for batch-cleaning stock or AI images) shows up
as one small patch appearing many times at a regular grid pitch. So we take a handful
of candidate patches from each image, template-match them back against the whole
image, and report patches that repeat.

Output: JSON list of {file, patch, hits, pitch, box}.
"""
import json
import os
import sys

import cv2
import numpy as np

IMG_EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp", ".tif", ".tiff"}
PATCH = 48          # candidate patch size (px)
MATCH_TH = 0.86     # correlation threshold for "same watermark"
MIN_REPEATS = 2     # need patch + >=2 other occurrences


def candidate_patches(gray, n=6):
    h, w = gray.shape
    ps = PATCH
    if h < ps * 2 or w < ps * 2:
        return []
    spots = [
        (0, 0), (0, w - ps), (h - ps, 0), (h - ps, w - ps),
        (h // 2 - ps // 2, w // 2 - ps // 2),
        (h // 4, w // 4),
    ]
    out = []
    for (y, x) in spots[:n]:
        if y < 0 or x < 0 or y + ps > h or x + ps > w:
            continue
        out.append((y, x, gray[y:y + ps, x:x + ps].copy()))
    return out


def find_repeats(gray, patch, th=MATCH_TH):
    res = cv2.matchTemplate(gray, patch, cv2.TM_CCOEFF_NORMED)
    ys, xs = np.where(res >= th)
    if len(ys) == 0:
        return []
    pts = list(zip(xs.tolist(), ys.tolist()))
    # non-max suppression so one tile isn't counted twice
    kept = []
    for (x, y) in pts:
        if all(abs(x - kx) > PATCH // 2 or abs(y - ky) > PATCH // 2 for kx, ky in kept):
            kept.append((x, y))
    return kept


def estimate_pitch(pts):
    if len(pts) < 2:
        return None
    xs = sorted(p[0] for p in pts)
    ys = sorted(p[1] for p in pts)
    dx = np.diff(xs)
    dy = np.diff(ys)
    dx = dx[dx > 8]
    dy = dy[dy > 8]
    if len(dx) and len(dy):
        return [int(np.median(dx)), int(np.median(dy))]
    if len(dx):
        return [int(np.median(dx)), None]
    if len(dy):
        return [None, int(np.median(dy))]
    return None


def analyse(path):
    im = cv2.imread(path, cv2.IMREAD_GRAYSCALE)
    if im is None:
        return None
    gray = im
    hits = []
    for (y, x, patch) in candidate_patches(gray):
        if patch.std() < 6:            # flat region, nothing to match
            continue
        pts = find_repeats(gray, patch)
        if len(pts) >= MIN_REPEATS + 1:
            hits.append({
                "box": [int(x), int(y), int(x + PATCH), int(y + PATCH)],
                "hits": len(pts),
                "locations": [[int(px), int(py)] for px, py in pts[:40]],
                "pitch": estimate_pitch(pts),
            })
    return hits


def main():
    roots = sys.argv[1:] or ["."]
    files = []
    for root in roots:
        for dirpath, dirnames, filenames in os.walk(root):
            dirnames[:] = [d for d in dirnames
                           if d not in {".venv-wm", "node_modules", ".git", "wm_tool", "output"}]
            for fn in filenames:
                if os.path.splitext(fn)[1].lower() in IMG_EXT:
                    files.append(os.path.join(dirpath, fn))
    files.sort()

    results = []
    for i, f in enumerate(files):
        try:
            h = analyse(f)
        except Exception:
            h = None
        if h:
            results.append({"file": f, "patches": h})
            print(f"HIT {f}  patches={len(h)} "
                  f"maxhits={max(p['hits'] for p in h)}", flush=True)
        if (i + 1) % 200 == 0:
            print(f"...scanned {i+1}/{len(files)}", flush=True)

    with open("wm_tool/detect_report.json", "w") as fh:
        json.dump(results, fh, indent=2, ensure_ascii=False)
    print(f"\nscanned={len(files)}  watermarked={len(results)}")
    print("report -> wm_tool/detect_report.json")


if __name__ == "__main__":
    main()
