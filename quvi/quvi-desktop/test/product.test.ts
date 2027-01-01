import { afterEach, describe, expect, it } from "vitest";
import { recentLabel } from "../src/core/recent";
import { productName, readName, said, setServerName } from "../src/core/product";

// invariant — the app says the name the connected server's setting has, from the next sentence on, and never changes a word
// that is not its own. Rule: QRG-I7

afterEach(() => void setServerName(null));

describe("the product's name in the app's own sentences", () => {
  it("follows the server's setting, with the particle that fits, and goes back when it is cleared", () => {
    const sentence = () => [said`{product|이|가} 받지 않았어요`, said`{product|과의|와의} 연결`, said`{product|으로|로}`];
    expect(sentence()).toEqual(["QUVI가 받지 않았어요", "QUVI와의 연결", "QUVI로"]);
    expect(setServerName("데이터봇")).toBe(true);
    expect(sentence()).toEqual(["데이터봇이 받지 않았어요", "데이터봇과의 연결", "데이터봇으로"]);
    expect(recentLabel({ id: "1", server: "s", command: "ls", outcome: "handed", at: 0, flag: "none" } as never)).toContain("데이터봇이 실행");
    expect(setServerName("데이터봇")).toBe(false);
    setServerName(null);
    expect(productName()).toBe("QUVI");
  });

  it("leaves a value as it is, even one that looks like the name's place", () => {
    setServerName("Acme");
    expect(said`${"echo {product}"} · {product}`).toBe("echo {product} · Acme");
  });

  it("takes no name that is not one line of up to 40 characters", () => {
    for (const bad of [undefined, 3, "", "  ", "a\nb", "<b>", "{product}", "x".repeat(41)]) expect(readName(bad)).toBeNull();
    expect(readName(" Acme AI ")).toBe("Acme AI");
  });
});
