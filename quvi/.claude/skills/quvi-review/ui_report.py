#!/usr/bin/env python3
"""UI/UX 리뷰 결과를 HTML 한 장으로 — 스크린샷을 base64 로 품고, 지적한 자리에 테두리를 친다. 항목마다 [나도 불편/사소/못 느낌]과
메모를 남기고 [결과 복사]·[파일로 저장] 으로 대화에 돌려줄 수 있다(표시는 그 브라우저에만 남는다).
스크린샷에는 테스트 서버의 데이터가 찍혀 있다 — 이 파일은 GitHub 에 올리지 않는다.

    ui_report.py <ux dir> <out.html> [--title T] [--lead L]     findings 는 <ux dir>/findings.json (ui_track.collect 가 모은 것)
"""
import argparse, base64, html, json
from collections import Counter
from pathlib import Path


def build(ux_dir, out, title, lead, gaps=()):
    ux_dir, out = Path(ux_dir), Path(out)
    SHOTS = ux_dir / "shots"
    GAPS = list(gaps)

    SEV = {"high": ("높음", "#d93025"), "medium": ("중간", "#e8710a"), "low": ("낮음", "#5f6368")}
    CAT = {"space": "공간", "scroll": "스크롤", "navigation": "길찾기", "state-feedback": "상태·피드백", "consistency": "일관성",
           "wording": "말", "mobile": "모바일", "density": "밀도", "interaction": "조작"}
    VP = {"laptop1366": "1366×643", "laptop1440": "1440×795", "wide1920": "1920×960", "phone": "390×664"}

    findings = json.loads((ux_dir / "findings.json").read_text(encoding="utf-8"))
    order = {"high": 0, "medium": 1, "low": 2}
    findings.sort(key=lambda x: (order.get(x.get("severity"), 3), x.get("route", ""), x.get("id", "")))

    _cache = {}
    def img(name):
        if not name:
            return None
        if name in _cache:
            return _cache[name]
        for p in (SHOTS / name, SHOTS / "extra" / name, SHOTS / "extra" / Path(name).name):
            if p.exists():
                mime = "image/png" if p.suffix == ".png" else "image/jpeg"
                _cache[name] = f"data:{mime};base64," + base64.b64encode(p.read_bytes()).decode()
                return _cache[name]
        _cache[name] = None
        return None

    def e(s):
        return html.escape(str(s or ""))

    cards = []
    for x in findings:
        sev_label, sev_color = SEV.get(x.get("severity"), ("?", "#999"))
        src = img(x.get("shot"))
        r = x.get("rect") or {}
        shot_html = ""
        if src:
            box = ""
            if r.get("w") and r.get("h"):
                box = (f'<div class="hl" style="left:{r["x"]}px;top:{r["y"]}px;width:{r["w"]}px;height:{r["h"]}px;'
                       f'border-color:{sev_color}"></div>')
            shot_html = f'<div class="shot"><div class="frame"><img src="{src}" alt="">{box}</div></div>'
        else:
            shot_html = '<div class="shot noshot">스크린샷 없음</div>'
        probe = ('<span class="tag st-still">지난밤에도 있음</span>' if x.get("status") == "still"
                 else '<span class="tag st-new">새로</span>')
        probe = f'<span class="tag">{"의도 (mock PR)" if x.get("kind") == "intent" else "버그 (수정 PR)"}</span>' + probe
        cards.append(f"""
    <article class="card" data-sev="{e(x.get('severity'))}" data-cat="{e(x.get('category'))}" data-st="{e(x.get('status', 'new'))}" id="{e(x.get('id'))}">
      <header>
        <span class="sev" style="background:{sev_color}">{sev_label}</span>
        <span class="tag">{e(CAT.get(x.get('category'), x.get('category')))}</span>
        {probe}
        <h3>{e(x.get('title'))}</h3>
        <div class="where"><code>{e(x.get('route'))}</code> · {e(VP.get(x.get('viewport'), x.get('viewport')))} · {e(x.get('state'))} · <span class="fid">{e(x.get('id'))}</span></div>
      </header>
      <div class="body">
        {shot_html}
        <div class="text">
          <p class="felt"><b>겪는 불편</b> {e(x.get('felt'))}</p>
          <p><b>근거</b> {e(x.get('evidence'))}</p>
          {f'<p><b>원인</b> <code>{e(x.get("cause"))}</code></p>' if x.get('cause') else ''}
          <p><b>제안</b> {e(x.get('fix'))}</p>
          <div class="vote" data-id="{e(x.get('id'))}">
            <span>내 체감과 비교:</span>
            <button data-v="same">나도 불편</button><button data-v="minor">알지만 사소</button><button data-v="no">못 느낌</button>
            <input type="text" placeholder="메모">
          </div>
        </div>
      </div>
    </article>""")

    sev_c = Counter(x.get("severity") for x in findings)
    cat_c = Counter(x.get("category") for x in findings)
    n_new = sum(1 for x in findings if x.get("status") != "still")
    routes_c = len({x.get("route") for x in findings})

    gap_rows = "".join(f"<tr><td>{e(g['gap'])}</td><td>{e(g['why'])}</td><td>{e(g['fix'])}</td><td>{e(g.get('examples',''))}</td></tr>" for g in GAPS)
    cat_filters = "".join(f'<label><input type="checkbox" class="fcat" value="{k}" checked> {CAT.get(k, k)} {v}</label>' for k, v in cat_c.most_common())

    page = f"""<!doctype html><html lang="ko"><head><meta charset="utf-8">
    <meta name="viewport" content="width=device-width,initial-scale=1">
    <title>{e(title)}</title>
    <style>
    :root{{--bg:#f6f7f9;--card:#fff;--line:#e3e6ea;--ink:#202124;--sub:#5f6368}}
    *{{box-sizing:border-box}} body{{margin:0;font:14px/1.55 -apple-system,"Pretendard","Noto Sans KR",sans-serif;background:var(--bg);color:var(--ink)}}
    .wrap{{max-width:1500px;margin:0 auto;padding:24px}}
    h1{{margin:0 0 4px;font-size:22px}} h2{{font-size:17px;margin:28px 0 10px}} .lead{{color:var(--sub);margin:0 0 16px}}
    .stats{{display:flex;gap:12px;flex-wrap:wrap;margin:12px 0}} .stat{{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:10px 14px}}
    .stat b{{font-size:20px;display:block}}
    .filters{{position:sticky;top:0;z-index:5;background:var(--bg);padding:10px 0;border-bottom:1px solid var(--line);display:flex;gap:14px;flex-wrap:wrap;align-items:center}}
    .filters label{{white-space:nowrap}}
    table.gaps{{width:100%;border-collapse:collapse;background:var(--card);border:1px solid var(--line);border-radius:10px;overflow:hidden}}
    table.gaps th,table.gaps td{{border-bottom:1px solid var(--line);padding:8px 10px;text-align:left;vertical-align:top}} table.gaps th{{background:#eef1f4}}
    .card{{background:var(--card);border:1px solid var(--line);border-radius:12px;margin:14px 0;overflow:hidden}}
    .card header{{padding:12px 16px;border-bottom:1px solid var(--line)}} .card h3{{display:inline;font-size:15px;margin-left:6px}}
    .sev{{color:#fff;border-radius:6px;padding:1px 8px;font-size:12px;font-weight:600}}
    .tag{{display:inline-block;border:1px solid var(--line);border-radius:6px;padding:0 6px;font-size:12px;color:var(--sub);margin-left:4px}}
    .st-new{{border-color:#f3c3bf;color:#b3261e;background:#fdecea}} .st-still{{border-color:#d7d9dd;color:#5f6368;background:#f1f3f4}}
    .where{{color:var(--sub);font-size:12px;margin-top:4px}} .fid{{opacity:.6}}
    .body{{display:grid;grid-template-columns:minmax(0,1.35fr) minmax(320px,1fr);gap:0}}
    .shot{{background:#2b2d31;padding:12px;overflow:auto;max-height:720px}} .noshot{{color:#aaa;display:flex;align-items:center;justify-content:center}}
    .frame{{position:relative;display:inline-block;transform-origin:top left}} .frame img{{display:block;max-width:none}}
    .hl{{position:absolute;border:3px solid;border-radius:4px;box-shadow:0 0 0 9999px rgba(0,0,0,.28)}}
    .text{{padding:12px 16px}} .text p{{margin:0 0 10px}} .text b{{display:inline-block;min-width:66px;color:var(--sub);font-weight:600}}
    .felt{{font-size:15px}}
    .vote{{border-top:1px dashed var(--line);padding-top:10px;display:flex;gap:6px;flex-wrap:wrap;align-items:center;font-size:13px}}
    .vote button{{border:1px solid var(--line);background:#fff;border-radius:6px;padding:3px 9px;cursor:pointer}}
    .vote button.on{{background:#1a73e8;color:#fff;border-color:#1a73e8}} .vote input{{flex:1;min-width:140px;border:1px solid var(--line);border-radius:6px;padding:3px 8px}}
    .zoom{{margin-left:auto}}
    .export button{{border:1px solid #1a73e8;background:#1a73e8;color:#fff;border-radius:6px;padding:5px 10px;cursor:pointer;font-weight:600}}
    .export #btnClear{{background:#fff;color:#1a73e8}} .export .hint{{font-size:12px;color:var(--sub);margin-top:4px}}
    @media (max-width:1000px){{.body{{grid-template-columns:1fr}}}}
    </style></head><body><div class="wrap">
    <h1>{e(title)}</h1>
    <p class="lead">{e(lead)} 스크린샷의 색 테두리가 지적한 자리다. 각 항목 아래 버튼으로 실제 체감과 비교해 표시하고, 위의 [결과 복사]·[파일로 저장] 으로 대화에 돌려준다(표시는 이 브라우저에만 저장).</p>
    <div class="stats">
     <div class="stat"><b>{len(findings)}</b>지적</div>
     <div class="stat"><b style="color:#d93025">{sev_c.get('high',0)}</b>높음</div>
     <div class="stat"><b style="color:#e8710a">{sev_c.get('medium',0)}</b>중간</div>
     <div class="stat"><b>{sev_c.get('low',0)}</b>낮음</div>
     <div class="stat"><b>{n_new}</b>새로 나온 것</div>
     <div class="stat"><b>{routes_c}</b>화면</div>
     <div class="stat" id="tally"><b>–</b>내 표시</div>
     <div class="stat export"><button id="btnCopy">결과 복사</button> <button id="btnSave">파일로 저장</button> <button id="btnClear">표시 지우기</button>
      <div class="hint">복사한 글을 대화에 붙여 넣거나, 저장한 파일을 첨부해 주세요.</div></div>
    </div>
    {f'<h2>야간 UI 트랙이 놓치는 것 (방법의 빈틈)</h2><table class="gaps"><tr><th>빈틈</th><th>왜 못 잡나</th><th>고칠 방향</th><th>이번에 걸린 예</th></tr>{gap_rows}</table>' if GAPS else ''}
    <h2>지적 목록</h2>
    <div class="filters">
     <label><input type="checkbox" class="fsev" value="high" checked> 높음</label>
     <label><input type="checkbox" class="fsev" value="medium" checked> 중간</label>
     <label><input type="checkbox" class="fsev" value="low" checked> 낮음</label>
     <span>|</span>{cat_filters}
     <span>|</span><label><input type="checkbox" id="onlyMissed"> 새로 나온 것만</label>
     <label class="zoom">스크린샷 배율 <select id="zoom"><option value="1">100%</option><option value="0.75" selected>75%</option><option value="0.5">50%</option></select></label>
    </div>
    {''.join(cards)}
    </div>
    <script>
    const KEY={json.dumps('quvi-ux-review:' + title)};
    const st=JSON.parse(localStorage.getItem(KEY)||'{{}}');
    function save(){{localStorage.setItem(KEY,JSON.stringify(st));tally();}}
    function tally(){{const v=Object.values(st).map(x=>x.v).filter(Boolean);const c=k=>v.filter(x=>x===k).length;
     document.querySelector('#tally b').textContent=v.length?`${{c('same')}}/${{c('minor')}}/${{c('no')}}`:'–';
     document.querySelector('#tally').lastChild.textContent=' 나도 불편/사소/못 느낌';}}
    document.querySelectorAll('.vote').forEach(box=>{{const id=box.dataset.id;const s=st[id]||{{}};
     box.querySelectorAll('button').forEach(b=>{{if(s.v===b.dataset.v)b.classList.add('on');
      b.onclick=()=>{{st[id]=st[id]||{{}};st[id].v=st[id].v===b.dataset.v?null:b.dataset.v;box.querySelectorAll('button').forEach(o=>o.classList.toggle('on',o.dataset.v===st[id].v));save();}};}});
     const inp=box.querySelector('input');inp.value=s.note||'';inp.oninput=()=>{{st[id]=st[id]||{{}};st[id].note=inp.value;save();}};}});
    function filt(){{const sev=[...document.querySelectorAll('.fsev:checked')].map(i=>i.value);const cat=[...document.querySelectorAll('.fcat:checked')].map(i=>i.value);
     const om=document.getElementById('onlyMissed').checked;
     document.querySelectorAll('.card').forEach(c=>{{c.style.display=(sev.includes(c.dataset.sev)&&cat.includes(c.dataset.cat)&&(!om||c.dataset.st!=='still'))?'':'none';}});}}
    document.querySelectorAll('.fsev,.fcat,#onlyMissed').forEach(i=>i.onchange=filt);
    function zoom(){{const z=+document.getElementById('zoom').value;document.querySelectorAll('.frame').forEach(f=>{{f.style.transform=`scale(${{z}})`;const img=f.querySelector('img');
     const w=img.naturalWidth||img.width,h=img.naturalHeight||img.height;f.parentElement.style.height=(h*z+24)+'px';f.style.width=w+'px';}});}}
    document.getElementById('zoom').onchange=zoom;
    const LBL={{same:'나도 불편',minor:'알지만 사소',no:'못 느낌'}};
    function exportText(){{const titles={{}};document.querySelectorAll('.card').forEach(c=>titles[c.id]=c.querySelector('h3').textContent.trim());
     const ids=Object.keys(titles);const lines=[{json.dumps(title + ' — 피드백')}];
     for(const k of ['same','minor','no']){{const g=ids.filter(i=>st[i]&&st[i].v===k);if(!g.length)continue;lines.push('','['+LBL[k]+'] '+g.length);
      g.forEach(i=>lines.push(i+(st[i].note?' — '+st[i].note:'')));}}
     const noteOnly=ids.filter(i=>st[i]&&!st[i].v&&st[i].note);if(noteOnly.length){{lines.push('','[메모만]');noteOnly.forEach(i=>lines.push(i+' — '+st[i].note));}}
     const none=ids.filter(i=>!st[i]||(!st[i].v&&!st[i].note));lines.push('','[표시 안 함] '+none.length+(none.length?': '+none.join(' '):''));
     return lines.join(String.fromCharCode(10));}}
    document.getElementById('btnCopy').onclick=async()=>{{const t=exportText();try{{await navigator.clipboard.writeText(t);alert('복사했습니다. 대화에 붙여 넣어 주세요.');}}
     catch(e){{const ta=document.createElement('textarea');ta.value=t;document.body.appendChild(ta);ta.select();document.execCommand('copy');ta.remove();alert('복사했습니다. 대화에 붙여 넣어 주세요.');}}}};
    document.getElementById('btnSave').onclick=()=>{{const a=document.createElement('a');a.href=URL.createObjectURL(new Blob([exportText()],{{type:'text/plain'}}));
     a.download='quvi-ux-feedback.txt';a.click();}};
    document.getElementById('btnClear').onclick=()=>{{if(confirm('표시와 메모를 모두 지울까요?')){{localStorage.removeItem(KEY);location.reload();}}}};window.addEventListener('load',zoom);tally();
    </script></body></html>"""
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(page, encoding="utf-8")
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("ux_dir"); ap.add_argument("out")
    ap.add_argument("--title", default="quvi UI/UX 리뷰"); ap.add_argument("--lead", default="")
    a = ap.parse_args()
    p = build(a.ux_dir, a.out, a.title, a.lead)
    print(p, f"{p.stat().st_size / 1e6:.1f}MB")


if __name__ == "__main__":
    main()
