#!/usr/bin/env python3
"""Compare two synthetic, null-theme device-side icon receipts at identical mask and bound."""
import argparse
import base64
import json

def pixels(receipt, name):
    raw = base64.b64decode(receipt[name], validate=True)
    assert len(raw) == receipt["sizePx"] ** 2 * 4, name
    return list(zip(*(iter(raw),) * 4))

def close_to_white_accent(p, accent):
    # Premultiplied Android pixels can round when converted to straight ARGB.
    # Only opaque interior is counted as a hard exact accent by the device probe.
    alpha, *rgb = p
    if not alpha:
        return True
    span = [255 - c for c in accent]
    weights = [max(0.0, min(1.0, (255-c)/s)) for c,s in zip(rgb,span) if s]
    t = sum(weights) / max(1, len(weights))
    tolerance = max(2, 255 / alpha + 1)
    return all(abs(c - (255 - t*s)) <= tolerance for c,s in zip(rgb,span))

def compare(a, b):
    for name in ("package", "version", "manifestKind", "manifestResource",
                 "sizePx", "grainArgbSha256"):
        assert a[name] == b[name], name
    assert a["accentArgb"] != b["accentArgb"], "Need two different existing owned Material palettes"
    assert a["maskArgb"] == b["maskArgb"], "Launcher mask differs; use separate mask receipts, not a pixel-parity claim"
    assert a["plateArgb"] == b["plateArgb"], "Background changed with palette"
    x, y = pixels(a, "foregroundArgb"), pixels(b, "foregroundArgb")
    old, new = pixels(a, "normalArgb"), pixels(b, "normalArgb")
    ca, cb = bytes.fromhex(a["accentArgb"])[1:], bytes.fromhex(b["accentArgb"])[1:]
    changed = set()
    white = 0
    for i, (f, g) in enumerate(zip(x, y)):
        assert f[0] == g[0], f"Foreground silhouette changed at pixel {i}"
        assert close_to_white_accent(f, ca) and close_to_white_accent(g, cb), f"Unexpected foreground tint at {i}"
        if f != g:
            assert f[0] != 0, f"Transparent pixel changed at {i}"
            changed.add(i)
        elif f == (255, 255, 255, 255):
            white += 1
    assert changed and white, "No visible palette change or white glyph lost"
    n = a["sizePx"]
    # Adaptive icon composition may antialias a neighbouring edge pixel; no
    # difference may escape a one-pixel neighbourhood of the selected mark.
    for i, (p, q) in enumerate(zip(old, new)):
        if p != q and i not in changed:
            row, col = divmod(i, n)
            assert any(r*n+c in changed for r in range(max(0,row-1),min(n,row+2))
                       for c in range(max(0,col-1),min(n,col+2))), f"Nonaccent normal icon changed at {i}"
    return {"accentPixelsChanged":len(changed), "whitePixelsIdentical":white,
            "backgroundPixelsIdentical":n*n, "maskPixelsIdentical":n*n}

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("first")
    parser.add_argument("second")
    args = parser.parse_args()
    with open(args.first, encoding="utf-8") as f: a = json.load(f)
    with open(args.second, encoding="utf-8") as f: b = json.load(f)
    print(json.dumps(compare(a,b), sort_keys=True))
