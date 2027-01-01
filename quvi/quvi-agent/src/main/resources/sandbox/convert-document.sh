# 오피스 문서 하나를 표준입력으로 받아 바꾼 파일을 표준출력으로 낸다 — 문서마다 새로 떠서 사라지는, 네트워크 없는 컨테이너가 돌린다.
#   $1 확장자  $2 읽는 필터  $3 시간 상한(초)  $4 --convert-to 값  $5 결과의 확장자
# 읽는 필터를 못 박아 이름만 docx 인 다른 형식이 LibreOffice 의 다른 해석기로 가지 않게 한다.
# 끝: 0 결과 · 3 문서를 열지 못했다 · 124 시간이 지났다
# 쪽으로 바꾼 문서가 부르는데 폭이 같은 것도 없는 글꼴은 표준오류의 `quring-missing-fonts:` 줄에 탭으로 나눠 적는다.
umask 077
dir="$(mktemp -d)" && cd "$dir" || exit 1
cat > "in.$1"
mkdir -p lo/user out
cat > lo/user/registrymodifications.xcu <<'X'
<?xml version="1.0" encoding="UTF-8"?>
<oor:items xmlns:oor="http://openoffice.org/2001/registry" xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
<item oor:path="/org.openoffice.Office.Common/Security/Scripting"><prop oor:name="DisableMacrosExecution" oor:op="fuse"><value>true</value></prop></item>
<item oor:path="/org.openoffice.Office.Common/Security/Scripting"><prop oor:name="MacroSecurityLevel" oor:op="fuse"><value>3</value></prop></item>
<item oor:path="/org.openoffice.Office.Common/Security/Scripting"><prop oor:name="BlockUntrustedRefererLinks" oor:op="fuse"><value>true</value></prop></item>
<item oor:path="/org.openoffice.Office.Linguistic/General"><prop oor:name="DefaultLocale_CJK" oor:op="fuse"><value>ko-KR</value></prop></item>
</oor:items>
X
HOME="$dir" timeout -k 2 "$3" soffice "-env:UserInstallation=file://$dir/lo" --headless --norestore --nolockcheck "--infilter=$2" --convert-to "$4" --outdir out "in.$1" >&2
code=$?
# 137 은 메모리 상한이 끝낸 것이다.
[ "$code" -eq 124 ] || [ "$code" -eq 137 ] && exit 124
[ -s "out/in.$5" ] || exit 3
# 옛 형식은 zip 이 아니다 — 글꼴 이름을 읽지 않는다.
case "$1" in docx | pptx) named=1 ;; *) named= ;; esac
[ "$5" = pdf ] && [ -n "$named" ] && timeout -k 1 10 python3 - "in.$1" >&2 <<'X'
import posixpath, re, subprocess, sys, zipfile
from html import unescape

# 폭이 같게 만든 글꼴 — 모양은 달라도 줄은 그대로라 말하지 않는다.
SAME = {"carlito", "caladea", "liberation sans", "liberation serif", "liberation mono", "quring gothic"}
asked = {}

def ask(names):
    for name in names:
        name = unescape(name.decode("utf-8", "replace")).strip()
        if name and name[0] not in "+@" and len(name) <= 60 and name.isprintable():
            asked[name] = None

def ask_theme(xml, slots):
    for kind, fonts in re.findall(rb"<a:(major|minor)Font>(.*?)</a:(?:major|minor)Font>", xml, re.S):
        if (kind, b"latin") in slots:
            ask(re.findall(rb'<a:latin\b[^>]*?\btypeface="([^"]*)"', fonts))
        if (kind, b"ea") in slots:
            # 빈 한글 자리는 그 아래 한글(Hang) 줄이 정한다.
            ask(re.findall(rb'<a:ea\b[^>]*?\btypeface="([^"]+)"', fonts)
                or re.findall(rb'<a:font\b[^>]*?\bscript="Hang"[^>]*?\btypeface="([^"]*)"', fonts))

def slides(z, parts):
    # 슬라이드가 정하지 않은 글꼴은 그 레이아웃·마스터·테마가 정한다. 안 쓰는 레이아웃의 글꼴은 말하지 않는다.
    used = {p for p in parts if re.fullmatch(r"ppt/slides/slide\d+\.xml", p)}
    for kind in ("slideLayout", "slideMaster", "theme"):
        for part in list(used):
            folder, name = posixpath.split(part)
            rels = f"{folder}/_rels/{name}.rels"
            for target in re.findall(r'\bTarget="([^"]*)"', z.read(rels).decode("utf-8", "replace")) if rels in parts else ():
                target = posixpath.normpath(posixpath.join("/" + folder, target)).lstrip("/")
                # 마스터는 제 레이아웃을 모두 가리킨다 — 위로만 따라간다.
                if target in parts and re.fullmatch(rf"ppt/{kind}s?/{kind}\d+\.xml", target):
                    used.add(target)
    for part in sorted(used):
        xml = z.read(part)
        if part.startswith("ppt/theme/"):
            ask_theme(xml, {(k, s) for k in (b"major", b"minor") for s in (b"latin", b"ea")})
        else:
            ask(re.findall(rb'<a:(?:latin|ea)\b[^>]*?\btypeface="([^"]*)"', xml))

def words(z, parts):
    texts = [z.read(p) for p in parts if re.fullmatch(r"word/(document|header\d*|footer\d*)\.xml", p)]
    styles = z.read("word/styles.xml") if "word/styles.xml" in parts else b""
    # 본문이 부르는 스타일과 그 바탕(basedOn), 부르지 않아도 걸리는 기본 스타일만 본다 — 정의만 있는 스타일은 많다.
    known, wanted = {}, []
    for head, body in re.findall(rb"<w:style\b([^>]*)>(.*?)</w:style>", styles, re.S):
        for name in re.findall(rb'\bw:styleId="([^"]*)"', head):
            known[name] = body
            if re.search(rb'\bw:default="(?:1|true|on)"', head):
                wanted.append(name)
    for xml in texts:
        wanted += re.findall(rb'<w:(?:pStyle|rStyle|tblStyle)\b[^>]*?\bw:val="([^"]*)"', xml)
    while wanted:
        body = known.pop(wanted.pop(), None)
        if body is not None:
            texts.append(body)
            wanted += re.findall(rb'<w:basedOn\b[^>]*?\bw:val="([^"]*)"', body)
    texts += re.findall(rb"<w:docDefaults>.*?</w:docDefaults>", styles, re.S)
    slots = set()
    for fonts in re.findall(rb"<w:rFonts\b[^>]*>", b"".join(texts)):
        for slot in (b"ascii", b"hAnsi", b"eastAsia"):
            # 테마를 부르면 함께 적힌 이름은 쓰이지 않는다.
            theme = re.search(rb"\bw:" + slot + rb'Theme="(major|minor)(EastAsia|Ascii|HAnsi)"', fonts)
            if theme:
                slots.add((theme[1], b"ea" if theme[2] == b"EastAsia" else b"latin"))
            else:
                ask(re.findall(rb"\bw:" + slot + rb'="([^"]*)"', fonts))
    if "word/theme/theme1.xml" in parts:
        ask_theme(z.read("word/theme/theme1.xml"), slots)

with zipfile.ZipFile(sys.argv[1]) as z:
    parts = dict.fromkeys(z.namelist())
    slides(z, parts) if sys.argv[1].endswith(".pptx") else words(z, parts)

missing = []
for name in asked:
    pattern = re.sub(r"([\\\-:,])", r"\\\1", name)
    got = subprocess.run(["fc-match", "-f", "%{family}", pattern], capture_output=True, text=True).stdout.lower().split(",")
    if name.lower() not in got and not SAME & set(got):
        missing.append(name)
if missing:
    print("\nquring-missing-fonts:" + "\t".join(missing[:10]))
X
cat "out/in.$5"
