// 보고서 iframe 과 부모 사이의 통로. 부모 → iframe 메시지와 데이터셋 요청·응답은 iframe 이 만든 MessageChannel
// 포트로만 오간다. iframe 은 sandbox 라 origin 이 'null' 이어서 window.postMessage 로 보내려면 대상 도메인을
// "모든 곳"으로 줄 수밖에 없고, 그러면 iframe 이 다른 곳으로 이동했을 때 그쪽이 받는다. 포트는 만든 문서에 묶여
// 문서가 바뀌면 끊긴다. iframe → 부모 단방향 신호는 부모 origin(__qvBridge.origin)을 명시해 보낸다.
//
// 서버가 심는 스크립트(quvi CanvasRenderer)도 __qvBridge 를 쓰므로 iframe 을 띄우는 쪽은 이것을 주입해야 데이터가 뜬다.

export const BRIDGE_HANDSHAKE_TYPE = 'qv-port';

export function newBridgeNonce() {
    // crypto.randomUUID 는 secure context 전용이라 http 배포에서 없다.
    const words = new Uint32Array(4);
    crypto.getRandomValues(words);
    return Array.from(words, w => w.toString(16).padStart(8, '0')).join('');
}

// 포트는 iframe 이 만들어 넘긴다 — 대상 도메인을 명시해 보낼 수 있는 방향이 iframe→부모(부모 origin 은 실재)뿐이라서.
// 포트로 온 메시지는 DOMContentLoaded 까지 버퍼한다: 포트는 onmessage 를 거는 순간 열리는데, 수신기(데이터셋
// 응답·화면 읽기 등)는 그 뒤의 head 스크립트가 등록하므로 그 사이 도착분을 놓칠 수 있다.
function bridgeScript(nonce, parentOrigin) {
    return '<script>(function(){' +
        "var ch=new MessageChannel(),port=ch.port1,fns=[],buf=[],open=false;" +
        "function rethrow(err){setTimeout(function(){throw err;});}" +
        "function emit(d){for(var i=0;i<fns.length;i++){try{fns[i](d);}catch(err){rethrow(err);}}}" +
        "port.onmessage=function(ev){if(open)emit(ev.data);else buf.push(ev.data);};" +
        "function flush(){open=true;var b=buf;buf=[];for(var i=0;i<b.length;i++)emit(b[i]);}" +
        "if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',flush);else flush();" +
        "var origin=" + JSON.stringify(parentOrigin) + ";" +
        "window.__qvBridge={origin:origin,send:function(m){port.postMessage(m);},on:function(fn){fns.push(fn);}};" +
        "parent.postMessage({type:'" + BRIDGE_HANDSHAKE_TYPE + "',nonce:" + JSON.stringify(nonce) + "},origin,[ch.port2]);" +
        '})();</script>';
}

/**
 * 다른 주입 스크립트와 서버·보고서 스크립트가 __qvBridge 를 쓰므로 head 맨 앞에 와야 한다 — head 앞쪽에
 * 끼우는 주입들 중 <b>마지막</b>에 부른다.
 */
export function injectBridge(html, nonce) {
    return injectAtHeadStart(html, bridgeScript(nonce, window.location.origin));
}

// <head> 여는 태그 바로 뒤에 끼운다. 없으면 문서 맨 앞 — 파서가 암묵 head 에 넣는다.
// 함정: /<head[^>]*>/ 는 <header> 에도 걸린다. head 없이 <header> 만 있는 보고서면 다리가 body 안, 서버가 심은
// fetch 덮개보다 뒤에 서서 데이터셋 요청이 전부 막힌다("데이터 없음").
const HEAD_OPEN_TAG = /<head(?:\s[^>]*)?>/i;

export function injectAtHeadStart(html, snippet) {
    if (HEAD_OPEN_TAG.test(html)) {
        return html.replace(HEAD_OPEN_TAG, m => m + snippet);
    }
    return snippet + html;
}

// 문서 맨 앞 — 보고서가 쓴 어떤 표시보다 먼저. CSP meta 의 자리다: head 뒤에 두면 head 앞의 script 가 정책보다 먼저 돌고,
// 주석 속 `<head>` 를 잡으면 정책이 주석에 갇힌다. 앞의 <!DOCTYPE> 만 건너뛴다 — 그 앞에 무엇이든 서면 doctype 이 무시돼
// quirks mode 로 그려진다.
const LEADING_DOCTYPE = /^\s*<!doctype\b[^>]*>/i;

export function injectAtDocumentStart(html, snippet) {
    const doctype = html.match(LEADING_DOCTYPE);
    return doctype ? doctype[0] + snippet + html.slice(doctype[0].length) : snippet + html;
}
