import * as Crypto from "expo-crypto";
import Constants from "expo-constants";
import { StatusBar } from "expo-status-bar";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Alert, AppState, BackHandler, Linking, Platform, ToastAndroid, useColorScheme, View } from "react-native";
import { SafeAreaProvider, useSafeAreaInsets } from "react-native-safe-area-context";
import { WebView, type WebViewMessageEvent } from "react-native-webview";
import { PLACEHOLDER_SERVER } from "./core/address";
import { Incoming } from "./core/incoming";
import { destinationOf } from "./core/navigation";
import { goCall, heldCall, nextPieceCall, openCall, pageScript, phoneCall, readMessage, sessionCall } from "./core/pageScript";
import { productOf } from "./core/product";
import { readOpened } from "./core/push";
import { languageOf, wordsFor } from "./core/strings";
import { clearSaving, deliver, openSink } from "./shell/files";
import { firstPress, HAS_PUSH, holdLink, leaveLink, phoneFor } from "./shell/push";
import { AddressScreen, DARK, LIGHT, type Look, OfflineScreen, SignInScreen, Waiting } from "./shell/Screens";
import { openSignIn, signedIn, takeCallback } from "./shell/signIn";
import { keepLanguage, keepServer, keptLanguage, keptServer } from "./shell/store";
import { push } from "../modules/push";
import { update } from "../modules/update";
import { useKeyboardHeight } from "./shell/useKeyboardHeight";

const BUILT_FOR = (Constants.expoConfig?.extra?.server as string | undefined) ?? PLACEHOLDER_SERVER;
const VERSION = Constants.expoConfig?.version ?? "0.0.0";
const BUILT_AS = Constants.expoConfig?.extra?.product as string | undefined;
const LOCALE = Intl.DateTimeFormat().resolvedOptions().locale;
// Read when a line is shown, not held by the callbacks: a callback made anew for a new name would take the address that
// opened the app a second time.
const say = { product: productOf(null, BUILT_AS), language: languageOf(LOCALE), words: wordsFor(languageOf(LOCALE), productOf(null, BUILT_AS)) };
// Whose language the shell speaks: the person's, as the page last had it, then the deployment's, then the phone's.
const asked: { person: string | null; deployment: unknown } = { person: null, deployment: null };
function retell(): void {
  say.language = languageOf(asked.person, asked.deployment, LOCALE);
  say.words = wordsFor(say.language, say.product);
}
const RETRY_MS = 10_000;
// The page is loaded anew at every sign-in and return; the phone is told of at most this often.
const PUSH_EVERY_MS = 30_000;

export function App() {
  return (
    <SafeAreaProvider>
      <Shell />
    </SafeAreaProvider>
  );
}

function Shell() {
  // undefined: not read yet. null: the person is to write one.
  const [server, setServer] = useState<string | null | undefined>(undefined);
  const [asking, setAsking] = useState(false);
  const [page, setPage] = useState<{ dark: boolean; ground: string | null } | null>(null);
  const [, setSaid] = useState("");
  const insets = useSafeAreaInsets();
  const keyboard = useKeyboardHeight(insets.bottom);
  const systemDark = useColorScheme() === "dark";
  const dark = page?.dark ?? systemDark;
  const look: Look = { ...(dark ? DARK : LIGHT), ...(page?.ground ? { ground: page.ground } : {}) };

  useEffect(() => {
    clearSaving();
    void Promise.all([keptServer(), keptLanguage()]).then(([kept, language]) => {
      asked.person = language;
      retell();
      setServer(kept ?? (BUILT_FOR === PLACEHOLDER_SERVER ? null : BUILT_FOR));
    });
  }, []);

  const onLook = useCallback((l: { dark: boolean; ground: string | null; lang: string }) => {
    setPage(l);
    if (l.lang === "" || l.lang === asked.person) return;
    asked.person = l.lang;
    retell();
    setSaid(say.product + say.language);
    void keepLanguage(l.lang);
    push?.speak(say.language);
  }, []);

  useEffect(() => {
    if (!server) return;
    let gone = false;
    const named = (branding: { productName?: unknown; language?: unknown } | null) => {
      if (gone) return;
      say.product = productOf(branding?.productName, BUILT_AS);
      asked.deployment = branding?.language;
      retell();
      setSaid(say.product + say.language);
    };
    // Open before the sign-in. Asked again when the person comes back: the name may have changed, or the server was away.
    const ask = () => void fetch(`${server}/api/branding`, { credentials: "omit" })
      .then(async (r) => { if (r.ok) named((await r.json()) as { productName?: unknown; language?: unknown } | null); }).catch(() => {});
    ask();
    const state = AppState.addEventListener("change", (s) => { if (s === "active") ask(); });
    return () => { gone = true; state.remove(); };
  }, [server]);

  const choose = (origin: string) => {
    if (origin !== server) leaveLink();
    void keepServer(origin);
    setPage(null);
    setServer(origin);
    setAsking(false);
  };

  return (
    <View style={{ flex: 1, backgroundColor: look.ground, paddingTop: insets.top, paddingLeft: insets.left, paddingRight: insets.right,
      paddingBottom: keyboard > 0 ? keyboard : insets.bottom }}>
      <StatusBar style={dark ? "light" : "dark"} />
      <View style={{ flex: 1 }}>
        {server === undefined ? <Waiting look={look} />
          : server === null || asking ? <AddressScreen look={look} words={say.words} now={server ?? ""} onOpen={choose} />
            : <Console key={server} server={server} look={look} onLook={onLook} onAddress={() => setAsking(true)} />}
      </View>
    </View>
  );
}

type Over = { kind: "loading" } | { kind: "page" } | { kind: "signIn"; chosen: boolean } | { kind: "offline" };

function Console({ server, look, onLook, onAddress }: {
  server: string; look: Look; onLook: (l: { dark: boolean; ground: string | null; lang: string }) => void; onAddress: () => void;
}) {
  const web = useRef<WebView<object>>(null);
  const run = useMemo(() => Crypto.randomUUID(), []);
  const script = useMemo(() => pageScript(server, run), [server, run]);
  const incoming = useMemo(() => new Incoming(openSink(run)), [run]);
  const [over, setOver] = useState<Over>({ kind: "loading" });
  // A new number makes a new web view: the old one's process is gone, or its page never came.
  const [life, setLife] = useState(0);
  const [start, setStart] = useState("/");
  const canGoBack = useRef(false);
  const pageReady = useRef(false);
  const failed = useRef(false);
  const returnTo = useRef("/");
  const lastUrl = useRef("/");
  // The browser's answer, held until a page of the server is there to trade it.
  const handed = useRef<{ state: string; code: string; verifier: string } | null>(null);
  const trading = useRef(false);
  // The browser was opened for the sign-in the page lost; the page may ask again before anything on the screen has changed.
  const browserOpened = useRef(false);

  // The conversation of a pressed notification, held until a page of the server is there to open it.
  const opening = useRef<string | null>(null);
  const pushAt = useRef(0);
  // Files of the page on their way to Downloads.
  const saving = useRef(new Set<string>());

  const restart = useCallback((path: string) => {
    pageReady.current = false;
    failed.current = false;
    incoming.dropAll();
    saving.current.clear();
    setStart(path);
    setOver({ kind: "loading" });
    setLife((n) => n + 1);
  }, [incoming]);

  const trade = useCallback(() => {
    const h = handed.current;
    if (h === null || !pageReady.current) return;
    handed.current = null;
    web.current?.injectJavaScript(sessionCall(run, h.state, h.code, h.verifier));
  }, [run]);

  const openHeld = useCallback(() => {
    const path = opening.current;
    if (path === null || !pageReady.current || trading.current) return;
    opening.current = null;
    returnTo.current = path;
    web.current?.injectJavaScript(openCall(path));
  }, []);

  const onCallback = useCallback((url: string) => {
    const opened = readOpened(url);
    if (opened !== null) {
      void firstPress(opened.n).then((first) => {
        if (!first) return;
        opening.current = opened.path;
        // Where a page that cannot be reached yet, or a sign-in that is under way, comes back to.
        lastUrl.current = opened.path;
        returnTo.current = opened.path;
        openHeld();
      });
      return;
    }
    void takeCallback(url, server).then((h) => {
      if (h.kind === "foreign") Alert.alert(say.product, say.words.foreignSignIn);
      if (h.kind !== "ours") return;
      trading.current = true;
      handed.current = h;
      trade();
    });
  }, [server, trade, openHeld]);

  const signIn = useCallback(() => {
    openSignIn(server, onCallback).catch(() => Alert.alert(say.product, say.words.noBrowser));
  }, [server, onCallback]);

  useEffect(() => {
    void Linking.getInitialURL().then((url) => { if (url) onCallback(url); });
    const link = Linking.addEventListener("url", (e) => onCallback(e.url));
    return () => link.remove();
  }, [onCallback]);

  const tellPhone = useCallback(() => {
    if (!HAS_PUSH || !pageReady.current || trading.current || Date.now() - pushAt.current < PUSH_EVERY_MS) return;
    pushAt.current = Date.now();
    void phoneFor(server).then((phone) => { if (phone) web.current?.injectJavaScript(phoneCall(run, phone)); }, () => {});
  }, [run, server]);

  /** Whether the app may be ended for its own update. Without a word the module takes it that it may not. */
  const askHeld = useCallback(() => {
    if (update !== null && pageReady.current) web.current?.injectJavaScript(heldCall(run, AppState.currentState !== "active"));
  }, [run]);

  const shown = over.kind === "page";
  useEffect(() => {
    if (!shown) return;
    tellPhone();
    askHeld();
    const state = AppState.addEventListener("change", (s) => {
      if (s === "active") tellPhone();
      if (s === "active" || s === "background") askHeld();
    });
    const asksPage = update?.addListener("askPage", askHeld);
    return () => { state.remove(); asksPage?.remove(); };
  }, [shown, tellPhone, askHeld]);

  const offline = over.kind === "offline";
  useEffect(() => {
    if (!offline) return;
    const again = () => { if (AppState.currentState === "active") restart(lastUrl.current); };
    const timer = setInterval(again, RETRY_MS);
    const state = AppState.addEventListener("change", (s) => { if (s === "active") again(); });
    return () => { clearInterval(timer); state.remove(); };
  }, [offline, restart]);

  useEffect(() => {
    const back = BackHandler.addEventListener("hardwareBackPress", () => {
      if (over.kind !== "page" || !canGoBack.current) return false;
      web.current?.goBack();
      return true;
    });
    return () => back.remove();
  }, [over.kind]);

  const unreachable = () => {
    failed.current = true;
    pageReady.current = false;
    setOver({ kind: "offline" });
  };

  const go = (url: string): boolean => {
    const d = destinationOf(url, server);
    if (d.to === "app") return true;
    if (d.to === "browser") void Linking.openURL(url).catch(() => {});
    if (d.to === "signIn") {
      returnTo.current = d.returnTo;
      // The page asks for a sign-in while the browser's answer is being traded: that answer is the sign-in.
      if (!trading.current) {
        setOver({ kind: "signIn", chosen: d.chosen });
        // After a sign-out the browser's own sign-in would sign the app straight back in.
        if (!d.chosen && !browserOpened.current) {
          browserOpened.current = true;
          signIn();
        }
      }
    }
    return false;
  };

  const onMessage = (e: WebViewMessageEvent) => {
    const m = readMessage(e.nativeEvent.data, run);
    if (m === null) return;
    if (m.t === "ready") {
      pageReady.current = true;
      incoming.dropAll();
      saving.current.clear();
      trade();
      openHeld();
    } else if (m.t === "look") {
      onLook(m);
    } else if (m.t === "session") {
      trading.current = false;
      if (!m.ok) {
        setOver({ kind: "signIn", chosen: false });
        Alert.alert(say.product, say.words.codeRefused);
        return;
      }
      browserOpened.current = false;
      opening.current = null;
      pushAt.current = 0;
      void signedIn();
      setOver({ kind: "loading" });
      web.current?.injectJavaScript(goCall(returnTo.current));
    } else if (m.t === "phone") {
      if (m.took === "yes") holdLink();
      else leaveLink();
      update?.look(server, m.user);
    } else if (m.t === "held") {
      update?.settled(!m.held && saving.current.size === 0);
    } else if (m.t === "piece") {
      const at = incoming.take(m);
      const saved = () => { if (saving.current.delete(m.id) && AppState.currentState !== "active") askHeld(); };
      saving.current.add(m.id);
      update?.settled(false);
      if (at === "more") web.current?.injectJavaScript(nextPieceCall(run, m.id));
      else if (at === "failed") {
        saved();
        Alert.alert(say.product, say.words.saveFailed + m.name);
      } else {
        deliver(run, m.id, m.name, m.mime).then(
          (inDownloads) => { if (inDownloads && Platform.OS === "android") ToastAndroid.show(say.words.saved + m.name, ToastAndroid.LONG); },
          () => Alert.alert(say.product, say.words.saveFailed + m.name),
        ).finally(saved);
      }
    } else {
      saving.current.delete(m.id);
      Alert.alert(say.product, say.words.saveFailed + m.name);
    }
  };

  return (
    <View style={{ flex: 1 }}>
      <WebView<object>
        key={life}
        ref={web}
        source={{ uri: server + start }}
        style={{ flex: 1, backgroundColor: look.ground }}
        // Every address is asked of `go`; a narrower list would hand the others to the system unasked.
        originWhitelist={["*"]}
        onShouldStartLoadWithRequest={(r) => r.isTopFrame === false || go(r.url)}
        onOpenWindow={(e) => {
          const url = e.nativeEvent.targetUrl;
          if (go(url) && url !== "about:blank") web.current?.injectJavaScript(`window.location.assign(${JSON.stringify(url)}); true;`);
        }}
        injectedJavaScriptBeforeContentLoaded={script}
        onMessage={onMessage}
        onNavigationStateChange={(n) => {
          canGoBack.current = n.canGoBack;
          if (n.url.startsWith(server + "/")) lastUrl.current = n.url.slice(server.length);
        }}
        onLoadEnd={() => { if (!failed.current) setOver((o) => (o.kind === "loading" && !trading.current ? { kind: "page" } : o)); }}
        onError={unreachable}
        // The page itself, not what it loads: the front answers 502 or 503 while a new version of the server starts.
        onHttpError={(e) => { if (e.nativeEvent.statusCode >= 500) unreachable(); }}
        renderError={() => <Waiting look={look} />}
        onRenderProcessGone={() => restart(lastUrl.current)}
        onContentProcessDidTerminate={() => restart(lastUrl.current)}
        onFileDownload={(e) => void Linking.openURL(e.nativeEvent.downloadUrl).catch(() => {})}
        applicationNameForUserAgent={`quring-mobile/${VERSION}`}
        mediaCapturePermissionGrantType="grantIfSameHostElseDeny"
        mediaPlaybackRequiresUserAction={false}
        allowsInlineMediaPlayback
        allowsBackForwardNavigationGestures
        setBuiltInZoomControls={false}
        overScrollMode="never"
        webviewDebuggingEnabled={__DEV__}
      />
      {over.kind === "loading" && <Waiting look={look} />}
      {over.kind === "signIn" && <SignInScreen look={look} words={say.words} server={server} chosen={over.chosen} onOpen={signIn} onAddress={onAddress} />}
      {over.kind === "offline" && <OfflineScreen look={look} words={say.words} server={server} onRetry={() => restart(lastUrl.current)} onAddress={onAddress} />}
    </View>
  );
}
