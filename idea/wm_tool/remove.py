#!/usr/bin/env python3
"""Batch watermark removal CLI.

    # 1. batch de-blend: N images share one watermark at a fixed spot
    python remove.py batch  <in_dir> --out <out_dir> [--detect|--mask m.png|--region x,y,w,h]
                           [--alpha 0.2] [--fill]

    # 2. local logo / text block, filled from the surrounding pixels
    python remove.py region <in_dir> --out <out_dir> (--mask m.png | --region x,y,w,h | --auto-region)

    # 3. tiled watermark repeated inside every image
    python remove.py tile   <in_dir> --out <out_dir>

    # 4. crop the watermark area away (always artifact free)
    python remove.py crop   <in_dir> --out <out_dir> --region x,y,w,h
"""
from __future__ import annotations

import argparse
import json
import os
import sys

import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import wm  # noqa: E402


def parse_region(s):
    parts = [p for p in s.replace(" ", "").split(",") if p != ""]
    if len(parts) != 4:
        raise argparse.ArgumentTypeError("region must be x,y,w,h")
    return tuple(int(float(p)) for p in parts)


def mask_for(args, shape):
    if args.mask:
        return wm.read_mask(args.mask, shape)
    if args.region:
        return wm.bbox_to_mask(shape, args.region, grow=args.grow)
    return None


def save_mask(out_dir, name, m):
    os.makedirs(out_dir, exist_ok=True)
    cv2.imwrite(os.path.join(out_dir, name), m)


def vlm_locate(image_path):
    """Ask the vision model where the watermark is; returns x,y,w,h or None."""
    try:
        import vlm_region
    except Exception as e:                      # pragma: no cover
        print(f"vision locator unavailable: {e}", file=sys.stderr)
        return None
    try:
        url = vlm_region.upload(image_path)
        payload = vlm_region.ask(url)
        data = vlm_region.parse_boxes(payload)
    except Exception as e:
        print(f"vision locator failed: {e}", file=sys.stderr)
        return None
    if not data or not data.get("boxes"):
        return None
    img = wm.imread(image_path)
    h, w = img.shape[:2]
    rw = float(data.get("width") or w) or w
    rh = float(data.get("height") or h) or h
    sx, sy = w / rw, h / rh
    boxes = []
    for b in data["boxes"][:8]:
        x, y = int(round(float(b[0]) * sx)), int(round(float(b[1]) * sy))
        bw = int(round(float(b[2]) * sx))
        bh = int(round(float(b[3]) * sy))
        boxes.append((max(0, x), max(0, y), max(1, min(bw, w)), max(1, min(bh, h))))
    x0 = min(b[0] for b in boxes)
    y0 = min(b[1] for b in boxes)
    x1 = max(b[0] + b[2] for b in boxes)
    y1 = max(b[1] + b[3] for b in boxes)
    return (x0, y0, x1 - x0, y1 - y0)


def cmd_batch(args):
    files = wm.list_images(args.inputs)
    if not files:
        print("no images found", file=sys.stderr)
        return 2
    imgs = [wm.imread(f) for f in files]
    h, w = imgs[0].shape[:2]
    keep = [(f, im) for f, im in zip(files, imgs) if im.shape[:2] == (h, w)]
    imgs = [im for _, im in keep]
    if len(imgs) < 2:
        print("need >=2 images of identical size for batch deblend", file=sys.stderr)
        return 2

    region = wm.detect_region(imgs)
    local = region and (region[2] * region[3]) < 0.25 * w * h

    # A localised watermark is better repaired by filling the area than by
    # de-blending it: logos often mix light and dark strokes, which breaks the
    # single-polarity model.
    if local and args.fallback_inpaint and not args.mask and not args.region:
        print(f"localised watermark at {region} -> filling instead of de-blending")
        args.region = tuple(region)
        args.auto_region = False
        return cmd_region(args)

    smap = wm.watermark_shape(imgs, fill=args.fill)

    restrict = mask_for(args, (h, w))
    if restrict is None:
        if not args.detect:
            print("batch mode needs --detect, --mask or --region", file=sys.stderr)
            return 2
        if local:
            smap = smap * (wm.bbox_to_mask((h, w), region, grow=args.grow) > 0)
    else:
        if args.grow:
            restrict = wm.dilate(restrict, args.grow)
        smap = smap * (restrict > 0)

    if (smap > 0.06).sum() < 16:
        print("no watermark strokes detected - nothing to remove", file=sys.stderr)
        return 3

    os.makedirs(args.out, exist_ok=True)
    save_mask(args.out, "_stroke_weight.png", (np.clip(smap, 0, 1) * 255).astype(np.uint8))
    if region:
        save_mask(args.out, "_region.png", wm.bbox_to_mask((h, w), region))

    outs, a, pol = wm.deblend_stack(imgs, w=smap, alpha=args.alpha,
                                    background=args.background)
    for (f, _), o in zip(keep, outs):
        wm.imwrite(os.path.join(args.out, os.path.basename(f)), o)
    print(json.dumps({"mode": "batch", "images": len(outs), "alpha": round(a, 4),
                      "polarity": pol, "region": region,
                      "stroke_px": int((smap > 0.06).sum())}, ensure_ascii=False))
    return 0


def cmd_region(args):
    files = wm.list_images(args.inputs)
    if not files:
        print("no images found", file=sys.stderr)
        return 2
    radius = getattr(args, "radius", 5)
    method = getattr(args, "method", "telea")
    auto_region = getattr(args, "auto_region", False)

    region = args.region
    if region is None and getattr(args, "vlm", False):
        region = vlm_locate(files[0])
        if region:
            print(f"vision model located the watermark at {region}")
    if region is None and auto_region:
        imgs = [wm.imread(f) for f in files]
        h, w = imgs[0].shape[:2]
        same = [im for im in imgs if im.shape[:2] == (h, w)]
        if len(same) >= 2:
            region = wm.detect_region(same)
            if region:
                print(f"auto-detected watermark region: {region}")
    if region is None and not args.mask:
        print("region mode needs --mask, --region or --auto-region", file=sys.stderr)
        return 2

    if region:
        h, w = wm.imread(files[0]).shape[:2]
        frac = (region[2] * region[3]) / float(h * w)
        max_area = getattr(args, "max_area", 0.30)
        if frac > max_area:
            print(f"refusing to fill {frac:.0%} of the frame - that would destroy "
                  f"the image. Use 'batch' for whole-frame watermarks, or pass a "
                  f"tighter --region/--mask.", file=sys.stderr)
            return 3

    for f in files:
        img = wm.imread(f)
        mask = mask_for(args, img.shape)
        if mask is None:
            mask = wm.bbox_to_mask(img.shape, region, grow=args.grow)
        if args.grow:
            mask = wm.dilate(mask, args.grow)
        out = wm.inpaint_mask(img, mask, radius=radius, method=method)
        wm.imwrite(os.path.join(args.out, os.path.basename(f)), out)
    print(json.dumps({"mode": "region", "images": len(files)}, ensure_ascii=False))
    return 0


def cmd_tile(args):
    files = wm.list_images(args.inputs)
    if not files:
        print("no images found", file=sys.stderr)
        return 2
    stats = []
    for f in files:
        img = wm.imread(f)
        out, info = wm.remove_tiled(img, patch=args.patch, th=args.threshold,
                                    alpha=args.alpha, background=args.background)
        wm.imwrite(os.path.join(args.out, os.path.basename(f)), out)
        stats.append({"file": os.path.basename(f), **info})
    hit = [s for s in stats if s.get("changed")]
    print(json.dumps({"mode": "tile", "images": len(stats),
                      "with_tile_hits": len(hit)}, ensure_ascii=False))
    return 0


def cmd_crop(args):
    files = wm.list_images(args.inputs)
    if not files:
        print("no images found", file=sys.stderr)
        return 2
    for f in files:
        img = wm.imread(f)
        if args.region:
            out = wm.crop_region(img, args.region, pad=args.pad)
        elif args.mask:
            ys, xs = np.where(wm.read_mask(args.mask, img.shape) > 0)
            if len(xs) == 0:
                continue
            out = wm.crop_region(img, (int(xs.min()), int(ys.min()),
                                       int(xs.max() - xs.min()) + 1,
                                       int(ys.max() - ys.min()) + 1), pad=args.pad)
        else:
            continue
        wm.imwrite(os.path.join(args.out, os.path.basename(f)), out)
    print(json.dumps({"mode": "crop", "images": len(files)}, ensure_ascii=False))
    return 0


def main():
    ap = argparse.ArgumentParser(prog="remove.py", description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)

    def common(p):
        p.add_argument("inputs", nargs="+")
        p.add_argument("--out", required=True)
        p.add_argument("--alpha", type=float, default=None,
                       help="watermark opacity (default: auto-detect)")
        p.add_argument("--background", type=int, default=21,
                       help="background filter kernel size")
        p.add_argument("--grow", type=int, default=0,
                       help="grow the mask by N px")
        p.add_argument("--region", type=parse_region, default=None,
                       help="x,y,w,h of the watermark")
        p.add_argument("--mask", default=None, help="path to a mask png")
        return p

    p = common(sub.add_parser("batch", help="de-blend a watermark shared by many images"))
    p.add_argument("--detect", action="store_true",
                   help="auto-detect the watermark (default behaviour)")
    p.add_argument("--fill", action="store_true",
                   help="fill closed contours to recover solid watermark shapes")
    p.add_argument("--fallback-inpaint", action="store_true", default=True,
                   help="fill a localised watermark instead of de-blending it")
    p.add_argument("--no-fallback-inpaint", dest="fallback_inpaint",
                   action="store_false")
    p.set_defaults(func=cmd_batch)

    p = common(sub.add_parser("region", help="inpaint a local watermark area"))
    p.add_argument("--auto-region", action="store_true",
                   help="locate the watermark region from the batch")
    p.add_argument("--vlm", action="store_true",
                   help="locate the watermark with the vision model")
    p.add_argument("--radius", type=int, default=5)
    p.add_argument("--method", default="telea", choices=["telea", "ns"])
    p.add_argument("--max-area", type=float, default=0.30,
                   help="refuse to fill more than this fraction of the frame")
    p.set_defaults(func=cmd_region)

    p = common(sub.add_parser("tile", help="remove a tiled watermark inside each image"))
    p.add_argument("--patch", type=int, default=96)
    p.add_argument("--threshold", type=float, default=0.6)
    p.set_defaults(func=cmd_tile)

    p = common(sub.add_parser("crop", help="crop the watermark area away"))
    p.add_argument("--pad", type=int, default=0)
    p.set_defaults(func=cmd_crop)

    args = ap.parse_args()
    sys.exit(args.func(args))


if __name__ == "__main__":
    main()
