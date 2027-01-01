// boundary — the helper's process is believed only while it answers what it was asked; after that nothing is waited for.
//
// Rule: PCF-I4, PCF-I7
import { spawn } from "node:child_process";
import { describe, expect, it } from "vitest";
import { connect } from "../src/main/pcFiles/fileHelper";

const program = (js: string) => connect(spawn(process.execPath, ["-e", js]), 5_000);
const lines = `const rl=require("node:readline").createInterface({input:process.stdin});const say=(o)=>console.log(JSON.stringify(o));`;

describe("the helper's process", () => {
  it("answers each request by its number, and an error by the system's", async () => {
    const h = await program(`${lines}say({ready:true});rl.on("line",l=>{const r=JSON.parse(l);r.do==="read"?say({n:r.n,ok:true,data:"Zm9v"}):say({n:r.n,ok:false,code:5})})`);
    const [read, open] = await Promise.allSettled([h.read(1, 0, 3), h.open("C:\\a", true)]);
    expect(read).toMatchObject({ value: Buffer.from("foo") });
    expect(open).toMatchObject({ reason: { code: 5 } });
    h.stop();
    await expect(h.read(1, 0, 3)).rejects.toMatchObject({ code: null });
  });

  it.each([
    ["says it is not held", `${lines}say({ready:false,error:"x"})`],
    ["ends", `process.exit(0)`],
    ["speaks of something else", `console.log("hello");setInterval(()=>{},1000)`],
  ])("did not start when it %s", async (_what, js) => {
    await expect(program(js)).rejects.toThrow(/did not start/);
  });

  it("fails what waits when it dies", async () => {
    const h = await program(`${lines}say({ready:true});rl.on("line",()=>process.exit(1))`);
    await expect(h.list(1)).rejects.toMatchObject({ code: null });
    expect(h.ended).toBe(true);
  });
});
