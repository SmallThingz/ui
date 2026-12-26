"""Run python3 reader.py OUTPUT_DIR to generate offline, synthetic reader pages.

Open at 320 and 720 CSS px. Expect no page-wide scrolling, preserved indentation,
a legible nested reply with a right-hand RTL rule, and a proportional 2:1 image.
The amount should align right, the blue heading cell should retain white text,
and the plain page should show literal tags. The 160% case approximates larger
type with CSS. It does not emulate Android textZoom or exercise the mail engine.
"""
from base64 import b64encode
from html import escape
from pathlib import Path
import json
import re
import sys
from zlib import compress, crc32

ROOT = Path(__file__).resolve().parents[3]
READER = ROOT / "applications/email/client/kotlin/app/smallthingz/bettermail/MessageReader.kt"
LINK_STYLE = ROOT / "applications/email/src/main/kotlin/smallthingz/ui/email/ReaderLinkStyle.kt"


def link_css(primary, source):
    # Read actual shared link style, not a second hand-written CSS version.
    # This intentionally supports the current simple Kotlin quoted-string
    # concatenation only; a new implementation must update this fixture.
    match = re.search(r'\breturn\s+((?:"[^"\n]*"\s*\+\s*)*"[^"\n]*")', source)
    if match is None:
        raise ValueError("Unrecognized ReaderLinkStyle expression")
    pieces = re.findall(r'"[^"\n]*"', match.group(1))
    css = "".join(json.loads(piece) for piece in pieces)
    if css.count("$color") != 2 or not re.fullmatch(r"#[0-9a-fA-F]{6}", primary):
        raise ValueError("Unrecognized reader link palette")
    css = css.replace("$color", primary[1:].lower())
    if "$" in css:
        raise ValueError("Unresolved link style interpolation")
    return css


def banner():
    # A local 640x320 RGB PNG without HTML dimensions.
    def chunk(kind, data):
        return (len(data).to_bytes(4, "big") + kind + data +
                crc32(kind + data).to_bytes(4, "big"))

    header = bytes.fromhex("00000280 00000140 08 02 00 00 00")
    pixels = (b"\0" + b"\x15\x6a\x81" * 640) * 320
    png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) +
           chunk(b"IDAT", compress(pixels)) + chunk(b"IEND", b""))
    return b64encode(png).decode("ascii")


def pages(source):
    # Use the actual reader shell and CSP. Only synthetic palette values and inset.
    prefix = source.split('val prefix = """', 1)[1].split('"""', 1)[0]
    prefix = prefix.replace('<!doctype html>', '<!doctype html><meta charset="utf-8">')
    prefix = prefix.replace('${inset}', '80')
    token = "0123456789" * 12
    plain = f"<h1>Invoice</h1> & details\n    Reference: {token}" + "\nLine" * 1700
    rich = f"""<h1>Invoice</h1>
<table width="600"><tr><td colspan="2"><img alt="Banner" src="data:image/png;base64,{banner()}"></td></tr>
<tr><th scope="col" bgcolor="#204080" style="color:white">Item</th><th scope="col">Amount</th></tr>
<tr><td>Paper</td><td align="right">12.00</td></tr></table>
<h2>Details</h2><p>{token}</p><pre>    Reference: {token}\n    End</pre>
<blockquote>Reply<blockquote>Previous<blockquote>Original message</blockquote></blockquote></blockquote>
<blockquote dir="rtl">رسالة سابقة</blockquote>"""
    dense = '<table><tr>' + '<td>W</td>' * 10 + '</tr></table>'
    for mode, palette in [
        ("light", dict(surface="#ffffff", onSurface="#171717", primary="#114499",
                       surfaceContainerHigh="#eeeeee")),
        ("dark", dict(surface="#171717", onSurface="#eeeeee", primary="#bbddff",
                      surfaceContainerHigh="#333333")),
    ]:
        shell = re.sub(r'\$\{color\(colors\.(\w+)\)\}', lambda m: palette[m[1]], prefix)
        if "${ReaderLinkStyle.css(colors.primary)}" in shell:
            shell = shell.replace("${ReaderLinkStyle.css(colors.primary)}",
                                  link_css(palette["primary"], LINK_STYLE.read_text(encoding="utf-8")))
        if '${' in shell:
            raise ValueError("Unresolved Kotlin interpolation")
        yield mode, shell + rich + dense
        yield mode + "-large", shell + '<div style="font-size:160%">' + rich + '</div>'
        yield mode + "-plain", shell + "<div style='white-space:pre-wrap'>" + escape(plain) + "</div>"


if __name__ == "__main__":
    output = Path(sys.argv[1])
    output.mkdir(parents=True, exist_ok=True)
    for name, page in pages(READER.read_text(encoding="utf-8")):
        (output / (name + ".html")).write_text(page, encoding="utf-8")
