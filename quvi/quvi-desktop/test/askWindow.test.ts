import { describe, expect, it } from "vitest";
import { buttonCalled } from "../src/core/askButton";
import { shownOf } from "../src/core/askWindow";

// invariant: of a window of the app the voice is told no secret and no typed value, whatever its page answers, and a button is meant
// only when one alone is called so.
// Rule: QAP-C36

const page = { lines: ["Run on dev1"], buttons: [{ name: "Cancel", answers: "reject" }, { name: "Run", answers: "approve", disabled: true }] };

describe("what the voice is told of a window of the app", () => {
  it("masks what has the shape of a secret and shows characters that hide", () => {
    const told = shownOf({ ...page, lines: ["curl -H 'Authorization: Bearer abcdefgh12345678' x", "deploy --token=abcd1234efgh5678", "a\u202eb"] })!;
    expect(told.lines.join("\n")).not.toMatch(/abcdefgh12345678|abcd1234efgh5678|\u202e/);
  });

  it("masks a private key of several lines", () => {
    const key = "cat > k <<E\n-----BEGIN RSA PRIVATE KEY-----\nMIIEabcd1\nQUJDabcd2\n-----END RSA PRIVATE KEY-----\nE";
    expect(shownOf({ ...page, lines: [key] })!.lines).toEqual(["cat > k <<E\n***\nE"]);
    expect(shownOf({ ...page, lines: [key.slice(0, 60)] })!.lines.join()).not.toContain("MIIE");
  });

  it("says once of each kind what is told on asking and what never", () => {
    expect(shownOf({ ...page, onAsking: ["names", "names"], withheld: ["why"] })).toMatchObject({ onAsking: ["names"], withheld: ["why"] });
  });

  it("takes from the page only what it knows, so a field's value never comes along", () => {
    const told = shownOf({ ...page, fields: [{ name: "Code", writable: "yes", value: "123456" }], extra: "123456" })!;
    expect(told).toEqual({ lines: ["Run on dev1"], buttons: [{ name: "Cancel", answers: "reject" }, { name: "Run", answers: "approve", disabled: true }], fields: [{ name: "Code", writable: false }] });
  });

  it("is nothing when the page did not answer as one does", () => {
    for (const raw of [null, undefined, "x", {}, { lines: "x" }]) expect(shownOf(raw)).toBeNull();
  });
});

describe("the button that is meant", () => {
  it("is called by its words or by what it answers", () => {
    expect(buttonCalled(page.buttons, "run")?.name).toBe("Run");
    expect(buttonCalled(page.buttons, "approve")?.name).toBe("Run");
  });
  it("is none when none or several are called so", () => {
    expect(buttonCalled(page.buttons, "")).toBeNull();
    expect(buttonCalled(page.buttons, "Delete")).toBeNull();
    expect(buttonCalled([...page.buttons, { name: "RUN" }], "run")).toBeNull();
  });
});
