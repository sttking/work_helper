// Measures the look through a file (docs/spec/pc_files.md PCF-I6, PCF-A5) on made-up papers: what it misses and what it asks for
// without need, for each kind of paper.
//   node scripts/look/measure.mjs <quring-files> [dev|final] [papers of each kind]
// `<quring-files>`: the helper built for this system (hold/, `cargo build --bin quring-files`). PDF needs LibreOffice's `soffice`;
// without it those papers are left out, and it says so. The papers go to a new temporary folder and are deleted.
//
// Change rules by what `dev` shows. `final` is for the numbers alone: a rule changed after a look at it needs a new one. Either way
// the papers are made by whoever made the rules, so the numbers say little about the files people have.
import { execFileSync, spawn } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { build } from "esbuild";
import { WRITE } from "./forms.mjs";
import { papers } from "./papers.mjs";

const [helperPath, set = "dev", each = set === "final" ? "10" : "7", verbose] = process.argv.slice(2);
if (!helperPath || !["dev", "final"].includes(set)) throw new Error("usage: measure.mjs <quring-files> [dev|final] [papers of each kind]");
const src = join(dirname(fileURLToPath(import.meta.url)), "../../src");
const dir = mkdtempSync(join(tmpdir(), "look-"));
try {
  await build({
    stdin: { contents: `export * from "./core/pcLook"; export * from "./main/pcFiles/lookText"; export * from "./main/pcFiles/fileHelper";`, resolveDir: src },
    bundle: true, platform: "node", format: "esm", outfile: join(dir, "app.mjs"), logLevel: "warning",
  });
  const { connect, judge, LookTexts } = await import(pathToFileURL(join(dir, "app.mjs")).href);

  let made = papers(set, Number(each)).map((p, i) => ({ ...p, path: join(dir, `${i}.${p.form}`) }));
  const pdf = made.filter((p) => p.form === "pdf");
  for (const p of made) if (p.form !== "pdf") writeFileSync(p.path, WRITE[p.form](p));
  for (const p of pdf) writeFileSync(p.path.replace(/pdf$/, "docx"), WRITE.docx(p));
  try {
    if (pdf.length > 0) execFileSync("soffice", [`-env:UserInstallation=file://${dir}/office`, "--headless", "--convert-to", "pdf", "--outdir", dir, ...pdf.map((p) => p.path.replace(/pdf$/, "docx"))], { stdio: "ignore", timeout: 300_000 });
  } catch (e) {
    if (e.code !== "ENOENT") throw e;
    console.log(`PDF left out (${pdf.length}): no LibreOffice here`);
    made = made.filter((p) => p.form !== "pdf");
  }

  const texts = new LookTexts(() => connect(spawn(helperPath)));
  const rows = new Map();
  let ms = 0;
  for (const p of made) {
    const at = performance.now();
    const text = await texts.of(p.path, createHash("sha256").update(readFileSync(p.path)).digest("hex"));
    const found = judge({ name: `${p.name}.${p.form}`, text, now: Date.UTC(2026, 11, 28) });
    ms += performance.now() - at;
    const asked = found.outcome !== "clean";
    const row = rows.get(p.kind) ?? { p, n: 0, wrong: 0, forms: {} };
    row.n++;
    if (asked !== p.asks) {
      row.wrong++;
      row.forms[p.form] = (row.forms[p.form] ?? 0) + 1;
      if (verbose) console.log(p.kind, p.form, JSON.stringify(found), JSON.stringify(text.text?.slice(0, 300)));
    }
    rows.set(p.kind, row);
  }
  texts.stop();

  const table = (asks, title, hard) => {
    const of = [...rows].filter(([, r]) => r.p.asks === asks && r.p.hard === hard);
    console.log(`\n| ${title} | papers | wrong | in |\n|---|---|---|---|`);
    for (const [kind, r] of of) console.log(`| ${kind} | ${r.n} | ${r.wrong} | ${Object.entries(r.forms).map(([f, n]) => `${f} ${n}`).join(", ")} |`);
    const [n, wrong] = [of.reduce((s, [, r]) => s + r.n, 0), of.reduce((s, [, r]) => s + r.wrong, 0)];
    console.log(`| all | ${n} | ${wrong} | |`);
  };
  console.log(`set ${set}: ${made.length} papers, ${(ms / made.length).toFixed(0)} ms each`);
  table(true, "sensitive, missed", false);
  table(true, "sensitive and hard, missed", true);
  table(false, "not sensitive, asked", false);
  table(false, "not sensitive and hard, asked", true);
} finally {
  rmSync(dir, { recursive: true, force: true });
}
