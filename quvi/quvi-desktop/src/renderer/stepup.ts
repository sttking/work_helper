import type { StepUpInput } from "../shared/local";
import { byId, local } from "./dom";
import { say } from "../core/i18n";

void local.input().then((raw) => {
  const v = raw as StepUpInput;
  const browser = byId<HTMLButtonElement>("browser");
  if (v.kind === "login") {
    byId("issuer").textContent = v.host;
    byId("login").hidden = false;
    browser.textContent = say("stepUp.open");
  } else {
    byId("host").textContent = v.host;
    byId("principal").textContent = v.principal;
    byId("step-up").hidden = false;
  }
  browser.onclick = async () => {
    const problem = (await local.request("browser", null)) as string | null;
    byId("problem").textContent = problem ?? "";
    byId("problem").hidden = problem === null;
    if (problem !== null) return;
    byId("opened").hidden = false;
    browser.textContent = say("stepUp.openAgain");
  };
  byId("cancel").onclick = () => local.submit(null);
});
