import { describe, expect, it } from "vitest";
import { parseDomainMessage } from "../src/core/domainMessages";

// What the server asks the person over the relay link for a domain whose account it keeps: read as it came, a malformed
// one dropped rather than guessed at.
const parse = (text: string) => parseDomainMessage(JSON.parse(text));

describe("a domain's questions on the relay link", () => {
  it("reads a host key to confirm and keyboard-interactive prompts", () => {
    expect(parse('{"type":"hostkey_confirm","id":"h1","domain":"bank","host":"10.0.0.1","fingerprint":"SHA256:x"}')).toEqual({
      type: "hostkey_confirm", id: "h1", domain: "bank", host: "10.0.0.1", fingerprint: "SHA256:x",
    });
    expect(parse('{"type":"prompt","id":"p1","domain":"bank","title":"OTP","prompts":[{"text":"Code:","echo":false}]}')).toEqual({
      type: "prompt", id: "p1", domain: "bank", title: "OTP", prompts: [{ text: "Code:", echo: false }],
    });
  });

  it("drops a malformed one and leaves every other message to someone else", () => {
    expect(parse('{"type":"hostkey_confirm","id":5,"domain":"bank","host":"h","fingerprint":"SHA256:x"}')).toBeNull();
    expect(parse('{"type":"prompt","id":"p1","domain":"bank","prompts":"Code:"}')).toBeNull();
    expect(parse('{"type":"shell_output","shell":4,"data":"$ "}')).toBeNull();
    // A prompt's malformed entry is read as an empty, hidden one.
    expect(parse('{"type":"prompt","id":"p1","domain":"bank","prompts":[7]}')).toEqual({ type: "prompt", id: "p1", domain: "bank", title: "", prompts: [{ text: "", echo: false }] });
  });
});
