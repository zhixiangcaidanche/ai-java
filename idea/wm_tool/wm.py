#!/usr/bin/env python3
"""Core routines for batch watermark removal.

Model for a watermarked pixel:

    I(x) = (1 - a*w(x)) * B(x) + a*w(x) * W

where a is the watermark opacity, w(x) in [0,1] is the stroke coverage of the
watermark shape at x, and W is the watermark colour (255 = white, 0 = black).

Because the watermark shape and colour are identical in every image of a batch
(and at the same relative offset in every copy of a tiled watermark), the
watermark's edge signature is *aligned* across the stack while the underlying
content is not. A per-pixel median of the high-pass stack therefore keeps the
watermark and throws the content away - that is how the shape map w(x) is
recovered without any manual input.

Inverting the blend then gives B(x) = (I(x) - a*w(x)*W) / (1 - a*w(x)).
"""
from __future__ import annotations

import os

import cv2
import numpy as np

IMG_EXT = {".jpg", ".jpeg", ".png", ".webp", ".bmp", ".tif", ".tiff"}


# --------------------------------------------------------------------------- io
def list_images(paths, recursive=True):
    out = []
    for p in paths:
        if os.path.isfile(p):
            out.append(p)
        elif os.path.isdir(p):
            it = os.walk(p) if recursive else [(p, [], os.listdir(p))]
            for dirpath, dirnames, filenames in it:
                dirnames[:] = [d for d in dirnames
                               if d not in {".git", "node_modules", ".venv-wm", "__pycache__"}]
                for fn in filenames:
                    if os.path.splitext(fn)[1].lower() in IMG_EXT:
                        out.append(os.path.join(dirpath, fn))
    seen, uniq = set(), []
    for p in sorted(out):
        rp = os.path.realpath(p)
        if rp not in seen:
            seen.add(rp)
            uniq.append(p)
    return uniq


def imread(path, alpha=False):
    im = cv2.imread(path, cv2.IMREAD_UNCHANGED)
    if im is None:
        raise IOError(f"cannot read {path}")
    if im.ndim == 3 and im.shape[2] == 4:
        im = cv2.cvtColor(im, cv2.COLOR_BGRA2RGBA if alpha else cv2.COLOR_BGRA2BGR)
    elif im.ndim == 2:
        im = cv2.cvtColor(im, cv2.COLOR_GRAY2BGR)
    return im


def imwrite(path, img):
    os.makedirs(os.path.dirname(os.path.abspath(path)) or ".", exist_ok=True)
    ext = os.path.splitext(path)[1].lower() or ".png"
    if ext in {".jpg", ".jpeg"}:
        return cv2.imwrite(path, img, [int(cv2.IMWRITE_JPEG_QUALITY), 97])
    if ext == ".webp":
        return cv2.imwrite(path, img, [int(cv2.IMWRITE_WEBP_QUALITY), 96])
    return cv2.imwrite(path, img)


# ------------------------------------------------------------------- utilities
def high_pass(gray, radius=3):
    bg = cv2.medianBlur(gray, radius * 2 + 1)
    return gray.astype(np.float32) - bg.astype(np.float32)


def gray_of(img):
    return cv2.cvtColor(img, cv2.COLOR_BGR2GRAY) if img.ndim == 3 else img


def stroke_weight(stack, lo=6.0, hi=42.0, smooth=True):
    """Watermark stroke coverage w(x) in [0,1], recovered from the stack.

    The watermark edges are pixel-aligned across the stack, so a per-pixel median
    of the high-pass images keeps them; content edges are not aligned and get
    suppressed.
    """
    hp = np.stack([high_pass(gray_of(s), 2) for s in stack])
    med = np.median(hp, axis=0)
    mag = np.abs(med)
    w = np.clip((mag - lo) / max(hi - lo, 1e-6), 0.0, 1.0)
    if smooth:
        w = cv2.GaussianBlur(w, (0, 0), 1.0)
        w = np.clip(w, 0.0, 1.0)
    return w


def _otsu(u8):
    hist = np.bincount(u8.ravel(), minlength=256).astype(np.float64)
    total = hist.sum()
    if total == 0:
        return 128
    omega = np.cumsum(hist) / total
    mu = np.cumsum(hist * np.arange(256)) / total
    mu_t = mu[-1]
    denom = omega * (1 - omega)
    with np.errstate(divide="ignore", invalid="ignore"):
        sigma = np.where(denom > 1e-9, (mu_t * omega - mu) ** 2 / denom, 0)
    return int(np.argmax(sigma))


def correlation_map(stack, ksize=9):
    """Across-stack normalised correlation of the local high-pass patches.

    The watermark's edges are identical in every image, so their patches
    correlate strongly; unrelated content does not. The ratio therefore lights
    up on the watermark's boundary and stays flat on content.
    """
    hps = [high_pass(gray_of(s), 2) for s in stack]
    n = len(hps)
    num = np.zeros(hps[0].shape, np.float32)
    for i in range(n):
        for j in range(i + 1, n):
            num += cv2.boxFilter(hps[i] * hps[j], -1, (ksize, ksize),
                                 normalize=False, borderType=cv2.BORDER_REFLECT)
    den = np.zeros(hps[0].shape, np.float32)
    for i in range(n):
        den += cv2.boxFilter(hps[i] * hps[i], -1, (ksize, ksize),
                             normalize=False, borderType=cv2.BORDER_REFLECT)
    return num / (den + 1e-3)


def detect_region(stack, ksize=9, thr=0.8, min_frac=0.002):
    """Find the bounding box of the shared watermark.

    Localised watermarks (corner logo, footer bar) are the common case and are
    far easier to localise than their exact outline, because a box is a much
    weaker constraint than a pixel-accurate shape.
    """
    corr = correlation_map(stack, ksize=ksize)
    binary = (corr > thr).astype(np.uint8)
    binary = cv2.morphologyEx(binary, cv2.MORPH_CLOSE, np.ones((3, 3), np.uint8))
    n, lab, stats, cent = cv2.connectedComponentsWithStats(binary, 8)
    h, w = binary.shape
    total = h * w
    xs, ys, xe, ye = [], [], [], []
    for i in range(1, n):
        area = stats[i, cv2.CC_STAT_AREA]
        if area < max(12, min_frac * total):
            continue
        x, y = stats[i, cv2.CC_STAT_LEFT], stats[i, cv2.CC_STAT_TOP]
        cw, ch = stats[i, cv2.CC_STAT_WIDTH], stats[i, cv2.CC_STAT_HEIGHT]
        xs.append(x)
        ys.append(y)
        xe.append(x + cw)
        ye.append(y + ch)
    if not xs:
        return None
    return [int(min(xs)), int(min(ys)), int(max(xe) - min(xs)), int(max(ye) - min(ys))]


def watermark_shape(stack, fill=False, max_fill_frac=0.05, ksize=9, thr=0.8):
    """Recover the watermark's pixel coverage map from a stack.

    A watermark is usually a solid shape (a wordmark, a logo block), but its
    high-frequency signature only exists on the *boundary* of that shape. The
    across-stack correlation map lights up exactly on that boundary, so the
    detected outline is the watermark's own edge; filling its closed contours
    can restore the solid interior when the outline is clean enough.
    """
    corr = correlation_map(stack, ksize=ksize)
    binary = (corr > thr).astype(np.uint8)
    binary = cv2.morphologyEx(binary, cv2.MORPH_OPEN,
                              cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3)))
    binary = cv2.morphologyEx(binary, cv2.MORPH_CLOSE, np.ones((3, 3), np.uint8))

    n, lab, stats, _ = cv2.connectedComponentsWithStats(binary, 8)
    keep = np.zeros_like(binary)
    for i in range(1, n):
        if stats[i, cv2.CC_STAT_AREA] >= 20:
            keep[lab == i] = 1
    solid = keep

    if fill:
        contours, _ = cv2.findContours(solid, cv2.RETR_EXTERNAL,
                                       cv2.CHAIN_APPROX_SIMPLE)
        total = solid.shape[0] * solid.shape[1]
        filled = np.zeros_like(solid)
        for c in contours:
            area = cv2.contourArea(c)
            if area < 20 or area > max_fill_frac * total:
                continue
            cv2.drawContours(filled, [c], -1, 1, cv2.FILLED)
        solid = cv2.bitwise_or(solid, filled)

    w = solid.astype(np.float32)
    w = cv2.GaussianBlur(w, (0, 0), 0.9)
    return np.clip(w, 0, 1)


def _core_mask(w, thresh=0.55):
    m = (w > thresh).astype(np.uint8)
    m = cv2.morphologyEx(m, cv2.MORPH_CLOSE, np.ones((3, 3), np.uint8))
    return m


def dilate(mask, k=9):
    if k <= 0:
        return mask
    return cv2.dilate(mask, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (k, k)))


def local_background(img, ksize=21):
    """Estimate the content underneath a thin watermark stroke.

    A median filter removes thin bright structures; a morphological opening does
    the same for bright strokes. We keep whichever explains the stroke pixels
    better.
    """
    g = gray_of(img)
    k = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (ksize, ksize))
    op = cv2.morphologyEx(g, cv2.MORPH_OPEN, k)
    med = cv2.medianBlur(g, ksize | 1)
    return med.astype(np.float32)


def estimate_alpha_contrast(stack, w, background=21, polarity="auto"):
    """Estimate opacity from the local contrast around the watermark strokes.

    On a stroke pixel:  I = (1-a)*B + a*W
    Just beside it:     I_out ~ B  (content is locally smooth)
    =>  a = (I - I_out) / (W - I_out)
    """
    core = _core_mask(w)
    if core.sum() < 20:
        return 0.0, polarity
    dil = cv2.dilate(core, np.ones((7, 7), np.uint8))
    ring = ((dil > 0) & (core == 0)).astype(np.uint8)
    if ring.sum() < 20:
        return 0.0, polarity

    vals = []
    for s in stack:
        bg = local_background(s, background)
        g = gray_of(s).astype(np.float32)
        cm = core > 0
        gv = g[cm]
        bv = bg[cm]
        if polarity == "auto":
            pol = "bright" if np.median(gv - bv) > 0 else "dark"
        else:
            pol = polarity
        W = 255.0 if pol == "bright" else 0.0
        denom = W - bv
        good = np.abs(denom) > 40
        if good.sum() < 20:
            continue
        a = (gv[good] - bv[good]) / denom[good]
        vals.append(a[np.abs(a) < 0.9])
    if not vals:
        return 0.0, (polarity if polarity != "auto" else "bright")
    v = np.concatenate(vals)
    pol = "bright" if np.median(v) > 0 else "dark"
    v = np.abs(v)
    return float(np.clip(np.median(v), 0.02, 0.6)), pol


def estimate_alpha_boundary(stack, w, polarity="auto"):
    """Opacity from the contrast across the watermark's own boundary.

    Just inside the shape the image is lifted by a*(W - B); just outside it is
    untouched. Comparing the two bands gives the opacity without assuming
    anything about the content underneath.
    """
    S = (w > 0.5).astype(np.uint8)
    if S.sum() < 30:
        return 0.0, polarity
    k = np.ones((3, 3), np.uint8)
    inner = cv2.erode(S, k, iterations=2)
    outer = cv2.bitwise_and(cv2.dilate(S, k, iterations=3),
                             1 - cv2.dilate(S, k, iterations=1))
    if inner.sum() < 20 or outer.sum() < 20:
        return 0.0, polarity

    pairs = []
    for s in stack:
        g = gray_of(s).astype(np.float32)
        pairs.append((float(np.median(g[inner > 0])), float(np.median(g[outer > 0]))))
    pairs = np.array(pairs)
    d_in = float(np.median(pairs[:, 0]))
    d_out = float(np.median(pairs[:, 1]))
    pol = "bright" if d_in > d_out else "dark"
    if polarity != "auto":
        pol = polarity
    W = 255.0 if pol == "bright" else 0.0
    denom = W - d_out
    if abs(denom) < 30:
        return 0.0, pol
    a = (d_in - d_out) / denom
    return float(np.clip(a, 0.02, 0.6)), pol


def estimate_alpha_range(stack, w):
    """Opacity from how much the across-stack spread is squeezed on strokes."""
    s = np.stack([gray_of(x).astype(np.float32) for x in stack])
    lo = np.percentile(s, 10, axis=0)
    hi = np.percentile(s, 90, axis=0)
    rng = hi - lo
    core = _core_mask(w)
    if core.sum() < 30:
        return 0.15
    r_stroke = float(np.median(rng[core > 0]))
    ref = (core == 0)
    if ref.sum() < 100:
        return 0.15
    r_ref = float(np.median(rng[ref]))
    if r_ref <= 1e-3:
        return 0.15
    return float(np.clip(1.0 - r_stroke / r_ref, 0.0, 0.6))


def infer_polarity(stack, w):
    """Is the watermark lighter or darker than the content under it?"""
    S = (w > 0.5).astype(np.uint8)
    if S.sum() < 20:
        return "bright"
    k = np.ones((3, 3), np.uint8)
    outer = cv2.bitwise_and(cv2.dilate(S, k, iterations=3),
                             1 - cv2.dilate(S, k, iterations=1))
    if outer.sum() < 20:
        return "bright"
    ins, outs = [], []
    for s in stack:
        g = gray_of(s).astype(np.float32)
        ins.append(np.median(g[S > 0]))
        outs.append(np.median(g[outer > 0]))
    return "bright" if np.median(ins) > np.median(outs) else "dark"


def deblend_stack(stack, w=None, alpha=None, polarity="auto", background=21,
                  min_w=0.06):
    """Remove a shared watermark layer from a stack of aligned images.

    stack   : list of BGR images, same size, watermark in the same place
    w      : stroke coverage map (0..1); computed from the stack when None
    alpha  : opacity; estimated when None
    returns : list of cleaned images, alpha, polarity
    """
    if w is None:
        w = watermark_shape(stack)
    if polarity == "auto":
        polarity = infer_polarity(stack, w)
    if alpha is None:
        alpha, polarity = estimate_alpha_boundary(stack, w, polarity)
        if alpha <= 0.02:
            alpha, polarity = estimate_alpha_contrast(stack, w, background, polarity)
        if alpha <= 0.02:
            alpha = estimate_alpha_range(stack, w)
    W = 255.0 if polarity == "bright" else 0.0

    aeff = (alpha * w)[..., None]                       # effective per-pixel alpha
    out = []
    for s in stack:
        f = s.astype(np.float32)
        rec = (f - aeff * W) / np.maximum(1.0 - aeff, 1e-3)
        # only touch pixels the watermark actually covers
        m = np.clip((w - min_w) / max(1e-6, 1.0 - min_w), 0.0, 1.0)[..., None]
        blended = f * (1 - m) + rec * m
        out.append(np.clip(blended, 0, 255).astype(np.uint8))
    return out, alpha, polarity


# ------------------------------------------------------------- tiled watermark
def find_tile_positions(gray, patch=48, th=0.86, min_hits=3, refine=4):
    """Locate repeated copies of the watermark tile.

    Matching is done on the high-pass image so the template locks onto the
    watermark's sharp edges rather than on smooth content, and every hit is
    re-aligned within a few pixels - a one pixel offset is enough to smear the
    across-tile correlation that the de-blend depends on.
    """
    hp = high_pass(gray, 2)
    h, w = gray.shape
    ps = patch
    if h < ps * 2 or w < ps * 2:
        return [], None
    spots = [(0, 0), (0, w - ps), (h - ps, 0), (h - ps, w - ps),
             (h // 2 - ps // 2, w // 2 - ps // 2), (h // 4, w // 4)]
    best = []
    for (y, x) in spots:
        p = hp[y:y + ps, x:x + ps]
        if p.std() < 1.0:
            continue
        res = cv2.matchTemplate(hp, p, cv2.TM_CCOEFF_NORMED)
        ys, xs = np.where(res >= th)
        if len(ys) < min_hits:
            continue
        kept = []
        for (px, py) in sorted(zip(xs.tolist(), ys.tolist())):
            if all(abs(px - kx) > ps // 2 or abs(py - ky) > ps // 2 for kx, ky in kept):
                kept.append((px, py))
        if len(kept) > len(best):
            best = kept
    if not best:
        return [], None

    if refine and len(best) > 1:
        ref = hp[best[0][1]:best[0][1] + ps, best[0][0]:best[0][0] + ps]
        if ref.std() > 1.0:
            aligned = []
            for (px, py) in best:
                x0, y0 = px - refine, py - refine
                x0 = max(0, min(x0, w - ps))
                y0 = max(0, min(y0, h - ps))
                win = hp[y0:y0 + ps + 2 * refine, x0:x0 + ps + 2 * refine]
                if win.shape[0] < ps or win.shape[1] < ps:
                    aligned.append((px, py))
                    continue
                res = cv2.matchTemplate(win, ref, cv2.TM_CCOEFF_NORMED)
                _, mx, _, loc = cv2.minMaxLoc(res)
                aligned.append((x0 + loc[0], y0 + loc[1]))
            best = aligned
    return best, ps


def remove_tiled(img, patch=96, th=0.6, alpha=None, background=21):
    """Remove a tiled watermark from a single image.

    The repeated copies of the tile are stacked as if they were separate images
    so the across-tile correlation can recover the watermark's outline. The
    outline is then pasted back over every tile and the de-blend is applied at
    whole-image scale, where there is enough signal to estimate the opacity
    reliably.
    """
    gray = gray_of(img)
    pts, ps = find_tile_positions(gray, patch=patch, th=th)
    if len(pts) < 3:
        return img, {"tiles": len(pts), "alpha": None, "changed": False}

    tiles = [img[y:y + ps, x:x + ps].copy() for (x, y) in pts]
    shape_tile = watermark_shape(tiles)

    h, w = img.shape[:2]
    shape_full = np.zeros((h, w), np.float32)
    for (x, y) in pts:
        shape_full[y:y + ps, x:x + ps] = np.maximum(
            shape_full[y:y + ps, x:x + ps], shape_tile)

    if (shape_full > 0.3).sum() < 40:
        return img, {"tiles": len(pts), "alpha": None, "changed": False}

    pol = infer_polarity([img], shape_full)
    if alpha is None:
        alpha, pol = estimate_alpha_boundary([img], shape_full, pol)
        if alpha <= 0.02:
            alpha, pol = estimate_alpha_contrast([img], shape_full, background, pol)
        if alpha <= 0.02:
            alpha = estimate_alpha_range([img], shape_full)

    out, _, _ = deblend_stack([img], w=shape_full, alpha=alpha, polarity=pol,
                               background=background)
    xs = [p[0] for p in pts]
    ys = [p[1] for p in pts]
    return out[0], {"tiles": len(pts), "alpha": alpha, "polarity": pol,
                    "changed": True, "tile_size": ps,
                    "bbox": [min(xs), min(ys), max(xs) + ps, max(ys) + ps]}


# --------------------------------------------------------------- region modes
def inpaint_mask(img, mask, radius=5, method="telea"):
    flag = cv2.INPAINT_TELEA if method == "telea" else cv2.INPAINT_NS
    return cv2.inpaint(img, mask, radius, flag)


def crop_region(img, bbox, pad=0):
    h, w = img.shape[:2]
    x, y, bw, bh = bbox
    x0 = max(0, x - pad)
    y0 = max(0, y - pad)
    x1 = min(w, x + bw + pad)
    y1 = min(h, y + bh + pad)
    return img[y0:y1, x0:x1].copy()


def bbox_to_mask(shape, bbox, grow=0):
    m = np.zeros(shape[:2], np.uint8)
    x, y, bw, bh = bbox
    x0 = max(0, x - grow)
    y0 = max(0, y - grow)
    x1 = min(shape[1], x + bw + grow)
    y1 = min(shape[0], y + bh + grow)
    m[y0:y1, x0:x1] = 255
    return m


def read_mask(path, shape):
    m = cv2.imread(path, cv2.IMREAD_GRAYSCALE)
    if m is None:
        raise IOError(f"cannot read mask {path}")
    if m.shape[:2] != shape[:2]:
        m = cv2.resize(m, (shape[1], shape[0]), interpolation=cv2.INTER_NEAREST)
    return m
