// failure — whatever becomes of the helper that looks, a file it did not read whole is told as unreadable, and the next file is
// looked at by a new one.
//
// Rule: PCF-I6, PCF-I7
import { spawn } from "node:child_process";
import { describe, expect, it } from "vitest";
import { connect } from "../src/main/pcFiles/fileHelper";
import { LookTexts } from "../src/main/pcFiles/lookText";

// A helper that tells a file by its name: `die` ends it, `hang` never answers.
const HELPER = `const rl=require("node:readline").createInterface({input:process.stdin});const say=(o)=>console.log(JSON.stringify(o));let p;
say({ready:true});rl.on("line",l=>{const r=JSON.parse(l);if(r.do==="open"){p=r.path;return p==="gone"?say({n:r.n,ok:false,code:2}):say({n:r.n,ok:true,h:1})}
if(r.do==="look"){if(p==="die")process.exit(3);if(p==="hang")return;return say({n:r.n,ok:true,state:"text",text:"글",labels:[],partial:false,sha256:"s"})}say({n:r.n,ok:true})})`;

function texts(ms = 5_000) {
  let starts = 0;
  const t = new LookTexts(() => {
    starts++;
    return connect(spawn(process.execPath, ["-e", HELPER]), 10_000);
  }, ms);
  return { t, starts: () => starts };
}

describe("the words of a file", () => {
  it("come from one helper for one file after another", async () => {
    const { t, starts } = texts();
    const read = { state: "text", text: "글", labels: [], partial: false };
    expect(await Promise.all([t.of("a", "s"), t.of("b", "s")])).toEqual([read, read]);
    expect(await t.of("a", "other")).toEqual({ state: "changed" });
    expect(starts()).toBe(1);
    t.stop();
  });

  it.each(["die", "gone"])("are unreadable for one that makes it %s, and the next is read", async (path) => {
    const { t } = texts();
    expect(await t.of(path, "s")).toMatchObject({ state: "unreadable", partial: true });
    expect(await t.of("a", "s")).toMatchObject({ state: "text" });
    t.stop();
  });

  it("are unreadable when it takes too long, when no helper starts, and past the call's end", async () => {
    const slow = texts(1_500);
    expect(await slow.t.of("hang", "s")).toMatchObject({ state: "unreadable" });
    expect(await slow.t.of("a", "s", Date.now() - 1)).toMatchObject({ state: "unreadable" });
    slow.t.stop();
    const none = new LookTexts(() => Promise.reject(new Error("no")));
    expect(await none.of("a", "s")).toMatchObject({ state: "unreadable" });
  });
});
