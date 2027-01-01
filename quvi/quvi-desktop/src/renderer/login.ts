import type { LoginInput, LoginRequest, SignInLogos } from "../shared/local";
import { type SignInOptions, type SignInWay, signInWays } from "../core/signIn";
import { byId, local } from "./dom";
import { say } from "../core/i18n";
import { productName } from "../core/product";

const ask = <T>(what: LoginRequest) => local.request(what, null) as Promise<T | null>;

byId<HTMLImageElement>("logo-light").alt = productName();

void local.input().then((raw) => {
  const v = raw as LoginInput;
  byId("server").textContent = v.server;
  if (v.signedOut) byId("title").textContent = say("login.signedOut");
});

void ask<SignInLogos>("logos").then((own) => {
  if (own?.light) byId<HTMLImageElement>("logo-light").src = own.light;
  if (own?.dark) byId<HTMLSourceElement>("logo-dark").srcset = own.dark;
});

// No button takes the keyboard by itself: the screen can come up while the person types, and an Enter meant for the page under it
// would open the browser.
void ask<SignInOptions>("options").then((o) => {
  const ways = signInWays(o);
  if (o?.idpName) byId("idp").textContent = say("login.idp", { name: o.idpName });
  for (const way of ways) {
    const button = byId<HTMLButtonElement>(way);
    button.hidden = false;
    button.onclick = () => press(way);
  }
  byId(ways[0]!).classList.add("primary");
  byId("no-account").hidden = !ways.includes("signup");
  byId("ways").removeAttribute("aria-busy");
});

function press(way: SignInWay): void {
  local.action(way);
  byId("opened").textContent = say("login.opened");
  byId("opened").hidden = false;
  byId("why").hidden = true;
}
