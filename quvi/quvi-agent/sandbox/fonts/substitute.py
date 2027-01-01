"""맑은 고딕으로 만든 문서의 줄바꿈을 지키는 대체 글꼴을 만든다 — `substitute.py <나눔고딕.ttf> <regular|bold> <결과.ttf>`.

맑은 고딕은 Windows 와 함께만 쓸 수 있어 이미지에 담지 못한다. 글자 모양은 나눔고딕(OFL 1.1) 그대로 두고 글자의 전진 폭과 줄 높이만
맞춘다 — Carlito 가 Calibri 에 하는 일과 같다. OFL 은 고친 글꼴에 원래 이름을 쓰지 못하게 하므로 이름은 `Quring Gothic` 이다.
"""
import sys

from fontTools.ttLib import TTFont

FAMILY = "Quring Gothic"
# 1000 분의 1 em. 공개된 PDF 에 박힌 글꼴의 폭(/W)에서 읽었고, 거기 없던 글자는 rhwp(MIT)의 폭 표를 따른다.
FULL = 1000
ASCENT, DESCENT = 1088, 242
REGULAR = {
    " ": 351, "!": 288, '"': 396, "#": 606, "$": 550, "%": 836, "&": 817, "'": 230, "(": 304, ")": 304, "*": 424, "+": 700,
    ",": 218, "-": 410, ".": 218, "/": 395, ":": 218, ";": 218, "<": 700, "=": 700, ">": 700, "?": 460, "@": 980,
    "A": 658, "B": 583, "C": 634, "D": 717, "E": 517, "F": 500, "G": 701, "H": 724, "I": 270, "J": 359, "K": 590, "L": 480,
    "M": 916, "N": 765, "O": 773, "P": 570, "Q": 773, "R": 609, "S": 542, "T": 533, "U": 704, "V": 634, "W": 952, "X": 600,
    "Y": 564, "Z": 584, "[": 304, "\\": 764, "]": 304, "^": 700, "_": 424, "`": 272,
    "a": 520, "b": 600, "c": 472, "d": 602, "e": 535, "f": 316, "g": 602, "h": 578, "i": 246, "j": 246, "k": 505, "l": 246,
    "m": 879, "n": 578, "o": 599, "p": 600, "q": 602, "r": 353, "s": 433, "t": 344, "u": 578, "v": 488, "w": 736, "x": 464,
    "y": 492, "z": 460, "{": 304, "|": 240, "}": 304, "~": 700,
    "·": 218, "…": 740, "–": 512, "—": 1024, "‘": 230, "’": 230, "“": 380, "”": 380, "※": 799,
    "「": 570, "」": 570, "『": 516, "』": 516, "【": 520, "】": 520, "《": 596, "》": 596, "〈": 540, "〉": 540, "℃": 952,
    **{d: 550 for d in "0123456789"},
}
# 굵은 글꼴에서 읽힌 글자. 나머지는 보통 글꼴의 폭에 읽힌 글자들의 평균 비율(WIDER)을 곱한다.
BOLD = {
    " ": 351, "&": 856, "(": 357, ")": 357, "*": 456, "+": 719, ",": 261, "-": 413, ".": 261, "/": 438, ":": 261, ";": 261,
    "<": 719, "=": 719, ">": 719, "?": 452, "A": 703, "B": 637, "D": 745, "I": 310, "P": 614, "R": 653, "S": 565, "V": 670,
    "a": 542, "s": 461, "~": 719, "·": 261, "‘": 279, "’": 279, "【": 518, "】": 518, **{d: 579 for d in "0123456789"},
}
WIDER = 1.06


def width(char: str, now: int, bold: bool) -> int:
    """이 글자의 새 폭(1000 분의 1 em) — 아는 폭이 없는 반각 글자는 그대로 둔다."""
    if bold and char in BOLD:
        return BOLD[char]
    if char in REGULAR:
        return round(REGULAR[char] * WIDER) if bold and char.isascii() else REGULAR[char]
    # 나눔고딕의 전각은 0.94em 이다.
    return FULL if now >= 900 else now


def refit(font: TTFont, bold: bool) -> None:
    unit = font["head"].unitsPerEm
    glyphs, metrics = font["glyf"], font["hmtx"]
    moved: dict[str, int] = {}
    # 줄바꿈 문자가 공백의 글자를 함께 쓴다 — 폭을 아는 글자가 먼저 정한다.
    for code, name in sorted(font.getBestCmap().items(), key=lambda item: chr(item[0]) not in REGULAR):
        if name in moved:
            continue
        old = metrics[name][0]
        new = round(width(chr(code), round(old * 1000 / unit), bold) * unit / 1000)
        moved[name] = (new - old) // 2
        metrics[name] = (new, metrics[name][1])
    # 늘거나 준 폭의 가운데에 글자를 둔다. 합쳐 그리는 글자는 조각이 이미 옮겨진 만큼 뺀다.
    for name in font.getGlyphOrder():
        glyph, by = glyphs[name], moved.get(name, 0)
        if glyph.isComposite():
            for part in glyph.components:
                if hasattr(part, "x"):
                    part.x += by - moved.get(part.glyphName, 0)
        elif by and glyph.numberOfContours > 0:
            glyph.coordinates.translate((by, 0))
    for name in font.getGlyphOrder():
        glyph = glyphs[name]
        glyph.recalcBounds(glyphs)
        metrics[name] = (metrics[name][0], getattr(glyph, "xMin", 0))


def rename(font: TTFont, bold: bool) -> None:
    style = "Bold" if bold else "Regular"
    table = font["name"]
    license_text = [(r.nameID, r.toUnicode()) for r in table.names if r.nameID == 0 and r.platformID == 3][:1]
    table.names = []
    for number, text in [*license_text, (1, FAMILY), (2, style), (3, f"{FAMILY} {style}"), (4, f"{FAMILY} {style}"),
                         (5, "Version 1.0"), (6, f"QuringGothic-{style}"),
                         (13, "SIL Open Font License, Version 1.1"), (14, "https://openfontlicense.org")]:
        table.setName(text, number, 3, 1, 0x409)


def make(source: str, bold: bool, target: str) -> None:
    font = TTFont(source, recalcTimestamp=False)
    refit(font, bold)
    rename(font, bold)
    unit = font["head"].unitsPerEm
    up, down = round(ASCENT * unit / 1000), round(DESCENT * unit / 1000)
    line, os2 = font["hhea"], font["OS/2"]
    line.ascent, line.descent, line.lineGap = up, -down, 0
    os2.sTypoAscender, os2.sTypoDescender, os2.sTypoLineGap = up, -down, 0
    os2.usWinAscent, os2.usWinDescent = up, down
    # 글자 사이를 다시 당기는 표와, 옮긴 자리에 맞지 않는 힌트를 뺀다.
    for tag in ("kern", "GPOS", "fpgm", "prep", "cvt ", "gasp", "TSI0", "TSI1", "TSI2", "TSI3", "TSI5"):
        if tag in font:
            del font[tag]
    for name in font.getGlyphOrder():
        font["glyf"][name].removeHinting()
    font.save(target)


if __name__ == "__main__":
    make(sys.argv[1], sys.argv[2] == "bold", sys.argv[3])
