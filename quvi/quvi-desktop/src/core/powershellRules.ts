// Which PowerShell scripts for this PC are asked about (PCU-I6). PowerShell itself reads the script into its parts without running
// it (READER); what those parts may do is judged here. A cmdlet is let run by name, so one nobody thought of is asked about; of
// other programs those are asked about that delete, install, change settings or run code this does not see.
import type { CommandJudgement, VerdictReason } from "@contracts/remote";
import { judgeCommand } from "./commandRules";
import { say } from "./i18n";
import { runs, secretPlace } from "./pcAsks";

export interface PsWord {
  /** As written. */
  t: string;
  /** Its value when the script says it outright; null when it is only known as the script runs. */
  v: string | null;
}
export interface PsCommand {
  t: string;
  /** Null: which program it is is decided as the script runs. */
  n: string | null;
  /** `&`, `.` or neither. */
  op: string;
  a: PsWord[];
}
export interface PsParts {
  errors: number;
  commands: PsCommand[];
  /** Files written by `>`. */
  writes: PsWord[];
  /** Methods called: the type or the value before it, the method's name (null: not said outright). */
  calls: { t: string; on: string; m: string | null }[];
  types: string[];
  /** What is assigned to that is more than a variable, as `$function:x`. */
  sets: string[];
  functions: string[];
}

/** Written to the reading PowerShell's standard input after READER's own line; it answers one line of JSON. */
export const READER = [
  "$ErrorActionPreference='Stop';$ProgressPreference='SilentlyContinue'",
  "[Console]::OutputEncoding=New-Object System.Text.UTF8Encoding $false",
  "$in=New-Object System.IO.StreamReader([Console]::OpenStandardInput(),(New-Object System.Text.UTF8Encoding $false))",
  "$tk=$null;$er=$null;$ast=[System.Management.Automation.Language.Parser]::ParseInput($in.ReadToEnd(),[ref]$tk,[ref]$er)",
  "function W($e){$v=$null;if($e -is [System.Management.Automation.Language.StringConstantExpressionAst]){$v=[string]$e.Value}elseif($e -is [System.Management.Automation.Language.ConstantExpressionAst]){$v=[string]$e.Value}elseif($e -is [System.Management.Automation.Language.CommandParameterAst] -and $null -eq $e.Argument){$v=$e.Extent.Text};@{t=$e.Extent.Text;v=$v}}",
  "$all=@($ast.FindAll({$true},$true))",
  "$c=@();$w=@();$m=@();$ty=@();$s=@();$f=@()",
  "foreach($x in $all){switch($x.GetType().Name){" +
    "'CommandAst'{$r=@();for($i=1;$i -lt $x.CommandElements.Count;$i++){$r+=,(W $x.CommandElements[$i])};$c+=,@{t=$x.Extent.Text;n=$x.GetCommandName();op=[string]$x.InvocationOperator;a=$r}}" +
    "'FileRedirectionAst'{$w+=,(W $x.Location)}" +
    "{$_ -in 'InvokeMemberExpressionAst','BaseCtorInvokeMemberExpressionAst'}{$n=$null;if($x.Member -is [System.Management.Automation.Language.StringConstantExpressionAst]){$n=$x.Member.Value};$m+=,@{t=$x.Extent.Text;on=$x.Expression.Extent.Text;m=$n}}" +
    "{$_ -in 'TypeExpressionAst','ConvertExpressionAst','TypeConstraintAst'}{if($x.TypeName){$ty+=[string]$x.TypeName.FullName}elseif($x.Type){$ty+=[string]$x.Type.TypeName.FullName}}" +
    "'AssignmentStatementAst'{foreach($y in $x.Left.FindAll({$args[0] -is [System.Management.Automation.Language.VariableExpressionAst]},$false)){if($y.VariablePath.IsDriveQualified){$s+=$y.VariablePath.UserPath}}}" +
    "'FunctionDefinitionAst'{$f+=$x.Name}}}",
  "[Console]::Out.Write((ConvertTo-Json -Compress -Depth 6 @{errors=@($er).Count;commands=$c;writes=$w;calls=$m;types=$ty;sets=$s;functions=$f}))",
].join("\n");

const strings = (v: unknown): string[] | null => (Array.isArray(v) && v.every((x) => typeof x === "string") ? (v as string[]) : null);
const isWord = (v: unknown): v is PsWord => typeof (v as PsWord)?.t === "string" && ((v as PsWord).v === null || typeof (v as PsWord).v === "string");

/** Null when what the reader answered is not all there. */
export function psParts(json: string): PsParts | null {
  let p: Partial<PsParts> | null;
  try {
    p = JSON.parse(json) as Partial<PsParts> | null;
  } catch {
    return null;
  }
  if (p === null || typeof p !== "object" || typeof p.errors !== "number") return null;
  const commands = Array.isArray(p.commands) && p.commands.every((c) => typeof c?.t === "string" && (c.n === null || typeof c.n === "string") && typeof c.op === "string" && Array.isArray(c.a) && c.a.every(isWord));
  const calls = Array.isArray(p.calls) && p.calls.every((c) => typeof c?.t === "string" && typeof c.on === "string" && (c.m === null || typeof c.m === "string"));
  const whole = commands && calls && Array.isArray(p.writes) && p.writes.every(isWord) && strings(p.types) && strings(p.sets) && strings(p.functions);
  return whole ? (p as PsParts) : null;
}

/** Reading these would load a module or a file: such a script is asked about unread. */
export const readsMore = (script: string): boolean =>
  (/\busing\b/i.test(script) && /\b(module|assembly)\b/i.test(script)) || /\bconfiguration\b|Import-DscResource/i.test(script);

const base = (part: string, why: string): VerdictReason => ({ part, why, source: "base" });

const ALIAS: Record<string, string> = {
  rm: "remove-item", del: "remove-item", erase: "remove-item", rd: "remove-item", ri: "remove-item", rmdir: "remove-item", clc: "clear-content", cli: "clear-item",
  clp: "clear-itemproperty", rp: "remove-itemproperty", sp: "set-itemproperty", rnp: "rename-itemproperty", cpp: "copy-itemproperty", mp: "move-itemproperty", si: "set-item",
  iex: "invoke-expression", icm: "invoke-command", ii: "invoke-item", ihy: "invoke-history", r: "invoke-history", iwmi: "invoke-wmimethod", swmi: "set-wmiinstance", rwmi: "remove-wmiobject",
  saps: "start-process", start: "start-process", kill: "stop-process", spps: "stop-process", sasv: "start-service", spsv: "stop-service", sal: "set-alias", nal: "new-alias",
  ipmo: "import-module", ni: "new-item", mi: "move-item", mv: "move-item", move: "move-item", ci: "copy-item", cp: "copy-item", cpi: "copy-item", copy: "copy-item", rni: "rename-item", ren: "rename-item",
  sc: "set-content", ac: "add-content", iwr: "invoke-webrequest", irm: "invoke-restmethod", curl: "invoke-webrequest", wget: "invoke-webrequest", tee: "tee-object",
  "%": "foreach-object", foreach: "foreach-object", "?": "where-object", where: "where-object", sl: "set-location", cd: "set-location", chdir: "set-location", pushd: "push-location", popd: "pop-location",
  sv: "set-variable", nv: "new-variable", rv: "remove-variable", sajb: "start-job", cls: "clear-host", clear: "clear-host", ndr: "new-psdrive", mount: "new-psdrive", trcm: "trace-command",
  ls: "get-childitem", dir: "get-childitem", gci: "get-childitem", cat: "get-content", type: "get-content", gc: "get-content", echo: "write-output", write: "write-output", pwd: "get-location", gl: "get-location",
  ps: "get-process", gps: "get-process", gsv: "get-service", gi: "get-item", gp: "get-itemproperty", gpv: "get-itempropertyvalue", gm: "get-member", gcm: "get-command", gal: "get-alias", gv: "get-variable", gdr: "get-psdrive",
  gwmi: "get-wmiobject", gcim: "get-ciminstance", ghy: "get-history", h: "get-history", history: "get-history", gjb: "get-job", gu: "get-unique", man: "get-help", help: "get-help", select: "select-object", sort: "sort-object",
  group: "group-object", measure: "measure-object", compare: "compare-object", diff: "compare-object", sls: "select-string", ft: "format-table", fl: "format-list", fw: "format-wide", fc: "format-custom", oh: "out-host", ogv: "out-gridview",
  sleep: "start-sleep", ipcsv: "import-csv", epcsv: "export-csv", rvpa: "resolve-path", cvpa: "convert-path", wjb: "wait-job", rcjb: "receive-job", rjb: "remove-job", spjb: "stop-job",
};

/** Verbs that only look, or only make text of what they are given. */
const READS = /^(get|select|where|sort|group|measure|compare|test|resolve|split|join|convert|convertto|convertfrom|format|write|read|find|search|show|foreach|wait|receive|import|export|trace|tee|debug|assert)-/;
const READS_NOT = new Set(["format-volume", "import-module", "import-pssession", "import-alias", "import-certificate", "import-pfxcertificate", "export-pfxcertificate", "trace-command", "get-credential", "receive-pssession", "show-command", "convertto-securestring"]);
/** What else runs without a question: it stays in the script, or makes and writes files. */
const HARMLESS = new Set([
  "set-location", "push-location", "pop-location", "set-variable", "new-variable", "remove-variable", "clear-variable", "set-strictmode", "set-clipboard", "set-content", "add-content", "new-item", "set-item", "new-object",
  "new-guid", "new-timespan", "new-temporaryfile", "add-member", "copy-item", "move-item", "rename-item", "clear-host", "remove-job", "stop-job", "remove-module", "start-job", "start-sleep", "start-process", "invoke-item", "start-transcript",
  "stop-transcript", "compress-archive", "expand-archive", "invoke-webrequest", "invoke-restmethod", "out-file", "out-string", "out-null", "out-host", "out-default", "out-gridview", "update-list",
]);
const WRITES = new Set(["set-content", "add-content", "new-item", "set-item", "copy-item", "move-item", "rename-item", "out-file", "expand-archive", "export-csv", "export-clixml", "invoke-webrequest", "invoke-restmethod", "tee-object", "start-transcript"]);
/** Run or asked about by their options: these handed over in a variable (`@p`) leave nothing to judge by. */
const BY_OPTIONS = new Set(["start-job", "start-process", "invoke-item", "new-object", "foreach-object", "invoke-webrequest", "invoke-restmethod"]);
/** Options of Start-Job: code kept in a file, code given as `-Option:value` that is no block, and those whose next word is no code. */
const JOB_FILE = /^-(f|l|psp|def)/i;
const JOB_CODE = /^-(s|ini|com)\w*:(?!\s*\{)/i;
const JOB_VALUE = /^-(n|a|inp|cr|psv|wo|wa|e|o|pi)\w*$/i;
const SPLAT = /^@[^({"']/;
const DELETES = /^(remove|clear)-/;
const INSTALLS = /^(install|uninstall|update|save|publish|register|unregister|add)-/;

/** Places a program starts from by itself, settings are kept in, or secrets lie in. */
const WEIGHTY =
  /\\Start Menu\\|\\Startup\b|GetFolderPath\(.?(Common)?Startup|shell:(common )?startup|[\\/]Windows[\\/]|\$env:(windir|systemroot|programfiles|programdata)|%(windir|systemroot|programdata)%|[\\/]Program ?Files|[\\/]ProgramData[\\/]|\$PROFILE\b|WindowsPowerShell[\\/]|[\\/]PowerShell[\\/]|[\\/]\.(ssh|aws|kube|gnupg|docker)\b|\.gitconfig|[\\/]drivers[\\/]etc|authorized_keys/i;
const OTHER_PROVIDER = /^["']?(?:[\w.]+\\)?(hk(lm|cu|cr|u|cc)|registry|env|cert|wsman|function|alias|variable|hkey_\w+)(::?|\\)/i;
const SETTINGS_PROVIDER = /(^|["'\s(])(hk(lm|cu|cr|u|cc):|registry::|hkey_\w+|cert:|wsman:|function:|alias:)/i;

const METHODS = new Set([
  "delete", "deletefile", "deletefolder", "deletedirectory", "deletevalue", "deletesubkey", "deletesubkeytree", "deleteall", "recycle", "kill", "terminate", "send", "uninstall", "install", "run", "exec", "shellexecute", "regwrite", "regdelete", "setvalue",
  "createsubkey", "setenvironmentvariable", "setaccesscontrol", "setsecuritydescriptor", "invokeverb", "invokeverbex", "invokescript", "invokecommand", "invokemethod", "invoke", "invokereturnasis", "begininvoke", "dynamicinvoke", "invokemember", "invokewithcontext",
  "addscript", "addcommand", "createinstance", "loadfrom", "loadfile", "unsafeloadfrom", "loadwithpartialname", "getdelegateforfunctionpointer", "reboot", "shutdown", "win32shutdown", "encrypt", "decrypt", "uploadfile", "uploadstring", "uploaddata", "uploadvalues",
  "postasync", "putasync", "deleteasync", "sendasync", "sendmailasync",
]);
const DELETING = /^(delete|recycle)/;
const TYPES = /(^|\.)(scriptblock|powershell|appdomain|activator|marshal|registry|registrykey|process|processstartinfo|assembly|runspace\w*|csharpcodeprovider|dllimport\w*|wmiclass|wmi|managementclass)(\[\])?$|reflection\.|interopservices|codedom|management\.automation\.(?!language|pscustomobject|pscredential|switch|errorrecord)/i;
const TYPED_AS_ONLY = /^scriptblock$/i;

/** Programs by name; `reads`: the arguments with which one only tells. No `reads`: always asked. */
const PROGRAMS: Record<string, { reads?: RegExp; why: () => string }> = {
  reg: { reads: /^(query|compare|\/\?)/i, why: () => say("shell.settings") },
  regedit: { why: () => say("shell.settings") },
  "sc.exe": { reads: /^(query|queryex|qc|qdescription|getdisplayname|getkeyname|sdshow)\b/i, why: () => say("shell.settings") },
  net: { reads: /^(view|statistics|config|user|localgroup|start|share|use|accounts|time)?\s*$|^(view|statistics|config)\b/i, why: () => say("shell.settings") },
  net1: { why: () => say("shell.settings") },
  netsh: { reads: /\bshow\b(?!.*\b(add|set|delete)\b)/i, why: () => say("shell.settings") },
  schtasks: { reads: /^\/query\b/i, why: () => say("shell.settings") },
  at: { why: () => say("shell.settings") },
  bcdedit: { reads: /^(\/enum\b.*)?$/i, why: () => say("shell.settings") },
  setx: { why: () => say("shell.settings") },
  icacls: { reads: /^[^/]*$/, why: () => say("shell.settings") },
  cacls: { reads: /^[^/]*$/, why: () => say("shell.settings") },
  takeown: { why: () => say("shell.settings") },
  powercfg: { reads: /^[/-](l|list|q|query|a|availablesleepstates|getactivescheme|batteryreport|devicequery)\b/i, why: () => say("shell.settings") },
  gpupdate: { why: () => say("shell.settings") },
  dism: { reads: /\/(get|list)-?\w*/i, why: () => say("shell.settings") },
  fsutil: { reads: /^(fsinfo|volume diskfree|file queryfileid)\b/i, why: () => say("shell.settings") },
  wmic: { reads: /^(?!.*\b(call|delete|create|set)\b)/i, why: () => say("shell.settings") },
  cmdkey: { reads: /^\/list\b/i, why: () => say("shell.secrets") },
  vaultcmd: { reads: /^\/list\w*/i, why: () => say("shell.secrets") },
  "manage-bde": { reads: /^-status\b/i, why: () => say("shell.settings") },
  control: { why: () => say("shell.settings") },
  diskpart: { why: () => say("shell.deletes") },
  format: { why: () => say("shell.deletes") },
  vssadmin: { reads: /^list\b/i, why: () => say("shell.deletes") },
  wbadmin: { reads: /^get\b/i, why: () => say("shell.deletes") },
  cipher: { reads: /^(?!.*\/w)/i, why: () => say("shell.deletes") },
  robocopy: { reads: /^(?!.*\/(mir|purge|mov|move)\b)/i, why: () => say("shell.deletes") },
  shutdown: { why: () => say("shell.stops") },
  logoff: { why: () => say("shell.stops") },
  taskkill: { why: () => say("shell.stops") },
  tskill: { why: () => say("shell.stops") },
  msiexec: { why: () => say("shell.installs") },
  wusa: { why: () => say("shell.installs") },
  pnputil: { reads: /^\/enum/i, why: () => say("shell.installs") },
  winget: { reads: /^(list|ls|search|find|show|view|--version|-v|--info)\b/i, why: () => say("shell.installs") },
  choco: { reads: /^(list|search|find|info|outdated|--version)\b/i, why: () => say("shell.installs") },
  scoop: { reads: /^(list|search|info|status|which)\b/i, why: () => say("shell.installs") },
  cmd: { why: () => say("shell.runsCode") },
  powershell: { why: () => say("shell.runsCode") },
  pwsh: { why: () => say("shell.runsCode") },
  wsl: { reads: /^(-l|--list|--status)\b/i, why: () => say("shell.runsCode") },
  bash: { why: () => say("shell.runsCode") },
  sh: { why: () => say("shell.runsCode") },
  forfiles: { why: () => say("shell.runsCode") },
  wscript: { why: () => say("shell.runsCode") },
  cscript: { why: () => say("shell.runsCode") },
  mshta: { why: () => say("shell.runsCode") },
  rundll32: { why: () => say("shell.runsCode") },
  regsvr32: { why: () => say("shell.runsCode") },
  regasm: { why: () => say("shell.runsCode") },
  installutil: { why: () => say("shell.runsCode") },
  msbuild: { why: () => say("shell.runsCode") },
  runas: { why: () => say("shell.admin") },
  certutil: { reads: /^-(dump|hashfile|store)\b/i, why: () => say("shell.settings") },
  bitsadmin: { reads: /^\/list\b/i, why: () => say("shell.runsCode") },
};
const INTERPRETER = /^(python[\d.]*w?|py|node|deno|bun|ruby|perl|php|java|javaw)$/;
/** A file that runs when it is opened. An .exe is judged by which program it is. */
const scriptFile = (name: string): boolean => !/\.exe$/i.test(name) && runs(name, null);
const FROM_ANYWHERE = /[\\/](downloads|temp|tmp)[\\/]|(setup|install)[^\\/]*\.exe$|^\.{0,2}[\\/]/i;

const unquoted = (s: string): string => s.replace(/^(["'])(.*)\1$/, "$2");
/** What an argument says, as far as the script tells. */
const said = (w: PsWord): string => w.v ?? unquoted(w.t);
const isFlag = (w: PsWord, name: string): boolean => /^-./.test(w.t) && name.startsWith(w.t.slice(1).split(":")[0]!.toLowerCase());

function plainName(n: string): string {
  const last = /^[\w.]+\\[\w-]+$/.test(n) && !/\.\w+$/.test(n) ? n.slice(n.lastIndexOf("\\") + 1) : n;
  return last.toLowerCase();
}

/** A program by its file name, without the extension Windows finds by itself. `sc` is a cmdlet's other name, `sc.exe` is not. */
function programOf(n: string): string {
  const file = n.slice(Math.max(n.lastIndexOf("\\"), n.lastIndexOf("/")) + 1).toLowerCase();
  return file === "sc.exe" ? file : file.replace(/\.(exe|cmd|bat|com)$/, "");
}

const shellQuoted = (w: PsWord): string => (w.v === null ? '"$x"' : `'${w.v.replaceAll("'", `'\\''`)}'`);

function program(c: PsCommand, name: string): VerdictReason[] {
  const byPath = /[\\/]/.test(name);
  if (scriptFile(name) && (byPath || !/\.(cmd|bat)$/i.test(name))) return [base(name, say("shell.scriptFile"))];
  if (byPath && FROM_ANYWHERE.test(name)) return [base(name, say("shell.scriptFile"))];
  const p = programOf(name);
  const known = Object.hasOwn(PROGRAMS, p) ? PROGRAMS[p] : undefined;
  if (known) {
    // An argument only known as it runs could be an option, unless it is written as a path.
    const open = c.a.some((w) => w.v === null && !/[\\/.]/.test(w.t));
    return !open && known.reads?.test(c.a.map(said).join(" ")) ? [] : [base(name, known.why())];
  }
  if (INTERPRETER.test(p)) return c.a.length === 1 && /^(--?version|-V|-v|--help)$/.test(said(c.a[0]!)) ? [] : [base(name, say("shell.scriptFile"))];
  // What every system has — git, npm, pip, docker, ssh, curl.exe — is judged as on the person's servers.
  const j = judgeCommand([p, ...c.a.map(shellQuoted)].join(" "), { kind: "fleet", alwaysAsk: [], remembered: false });
  const box = [say("shell.wordBox"), say("shell.wordPc")] as const;
  return j.reasons.map((r) => ({ ...r, part: c.t.includes(r.part) ? r.part : name, why: r.why.replaceAll(...box) }));
}

function cmdlet(c: PsCommand, name: string): VerdictReason[] {
  const shown = c.n ?? c.t;
  const ask = (why: string): VerdictReason[] => [base(shown, why)];
  if (DELETES.test(name) && !HARMLESS.has(name)) return ask(say("shell.deletes"));
  if (name === "invoke-expression" || name === "invoke-command" || name === "add-type" || name === "import-alias") return ask(say("shell.runsCode"));
  if (name === "import-module") return c.a.some((w) => w.v === null || /[\\/]|\.(psm1|psd1|dll)$/i.test(w.v)) ? ask(say("shell.runsCode")) : [];
  if (name === "stop-process" || /^(stop|restart|suspend|resume)-(computer|service|process|vm)/.test(name)) return ask(say("shell.stops"));
  if (INSTALLS.test(name) && !HARMLESS.has(name)) return ask(say("shell.installs"));
  if (!(READS.test(name) && !READS_NOT.has(name)) && !HARMLESS.has(name)) return ask(say("shell.settings"));

  if (BY_OPTIONS.has(name) && c.a.some((w) => SPLAT.test(w.t))) return ask(say("shell.dynamic"));
  const words = c.a.map(said);
  if (name === "start-process" || name === "invoke-item") {
    if (c.a.some((w, i) => isFlag(w, "verb") && /^-v/i.test(w.t) && !/^(open|print|edit)$/i.test(words[i + 1] ?? ""))) return ask(say("shell.admin"));
    const at = c.a.findIndex((w) => /^-(f|filepath|p|path|literalpath|lp)/i.test(w.t));
    const target = at >= 0 ? c.a[at + 1] : c.a.find((w) => !/^-/.test(w.t));
    if (!target || target.v === null) return ask(say("shell.dynamic"));
    if (/^(https?:|mailto:|ms-settings:)/i.test(target.v)) return [];
    // A folder is shown, and a document opens in its own program.
    if (!scriptFile(target.v) && (/\.\w{1,5}$/.test(target.v) ? !/\.exe$/i.test(target.v) : /[\\/]/.test(target.v))) return [];
    return program({ ...c, n: target.v, a: c.a.filter((w) => w !== target && !/^-(f|filepath|a|argumentlist|args|wait|passthru|nonewwindow)/i.test(w.t)) }, target.v);
  }
  if (name === "start-job") {
    if (c.a.some((w) => JOB_FILE.test(w.t))) return ask(say("shell.scriptFile"));
    // What stands in a block written here is among the parts; any other code for the job is not.
    const unread = c.a.some((w, i) => (/^-/.test(w.t) ? JOB_CODE.test(w.t) : !w.t.startsWith("{") && !JOB_VALUE.test(c.a[i - 1]?.t ?? "")));
    return unread ? ask(say("shell.dynamic")) : [];
  }
  if (name === "new-object") {
    if (c.a.some((w) => isFlag(w, "comobject") && /^-c/i.test(w.t))) return /\b(Excel|Word|PowerPoint|HWPFrame|Scripting\.Dictionary)\b/i.test(words.join(" ")) ? [] : ask(say("shell.runsCode"));
    return words.some((w) => TYPES.test(w)) ? ask(say("shell.runsCode")) : [];
  }
  if (name === "foreach-object") {
    const m = c.a.find((w) => w.v !== null && METHODS.has(w.v.toLowerCase()));
    if (m) return [base(m.t, DELETING.test(m.v!.toLowerCase()) ? say("shell.deletes") : say("shell.method"))];
  }
  if ((name === "invoke-webrequest" || name === "invoke-restmethod") && c.a.some((w, i) => (/^-m/i.test(w.t) && !/^(get|head)$/i.test(words[i + 1] ?? "")) || /^-(b|inf|form)/i.test(w.t))) return ask(say("shell.sends"));
  if (/^(set|new|copy|move|rename|push)-(item|location)$/.test(name) && words.some((w) => OTHER_PROVIDER.test(w) && !/^["']?env:/i.test(w) && !/^["']?variable:/i.test(w))) return ask(say("shell.settings"));
  return [];
}

export function judgePowershell(script: string, p: PsParts | null): CommandJudgement {
  if (p === null || p.errors > 0) return { verdict: "ask", reasons: [base("", say("shell.unread"))] };
  const own = new Set(p.functions.map((f) => f.toLowerCase()));
  const reasons: VerdictReason[] = [];
  let writes = p.writes.some((w) => !/^\$null$/i.test(w.t));
  for (const c of p.commands) {
    if (c.n === null) {
      // `& { … }`: what is in it is among the parts.
      if (!/^[&.]\s*\{/.test(c.t)) reasons.push(base(c.t, say("shell.dynamic")));
      continue;
    }
    const n = plainName(c.n);
    // A function of the script's own; one that takes the name of something asked about may not be what runs.
    if (own.has(n) && !Object.hasOwn(ALIAS, n) && !Object.hasOwn(PROGRAMS, n) && !DELETES.test(n) && !INSTALLS.test(n) && !/^(stop|restart)-/.test(n)) continue;
    const name = Object.hasOwn(ALIAS, n) ? ALIAS[n]! : n;
    if (/^[a-z]+-[a-z][\w]*$/.test(name)) {
      if (WRITES.has(name)) writes = true;
      reasons.push(...cmdlet(c, name));
    } else reasons.push(...program(c, c.n));
  }
  for (const m of p.calls) {
    if (m.m === null) reasons.push(base(m.t, say("shell.dynamic")));
    else if (METHODS.has(m.m.toLowerCase())) reasons.push(base(m.m, DELETING.test(m.m.toLowerCase()) ? say("shell.deletes") : say("shell.method")));
    else if (/^\[(system\.)?io\.\w+\]$/i.test(m.on) && /^(write|append|create|copy|move|replace|open)/i.test(m.m)) writes = true;
  }
  for (const t of p.types) if (TYPES.test(t) && !TYPED_AS_ONLY.test(t)) reasons.push(base(t, say("shell.runsCode")));
  for (const m of p.calls) if (/^\[scriptblock\]$/i.test(m.on)) reasons.push(base(m.t, say("shell.runsCode")));
  for (const s of p.sets) if (!/^env:/i.test(s)) reasons.push(base(`$${s}`, say("shell.settings")));
  const settings = SETTINGS_PROVIDER.exec(script);
  if (settings && p.commands.some((c) => c.n !== null && /^(set|push|new|copy|move|rename)-(item|location)$/.test(ALIAS[plainName(c.n)] ?? plainName(c.n)))) reasons.push(base(settings[2]!, say("shell.settings")));
  if (writes) {
    const place = WEIGHTY.exec(script);
    if (place) reasons.push(base(place[0], say("shell.weighty")));
  }
  const secret = secretPlace(script);
  if (secret !== null) reasons.push(base(secret, say("shell.secrets")));
  const seen = new Set<string>();
  const told = reasons.filter((r) => !seen.has(r.part + r.why) && (seen.add(r.part + r.why), true));
  return told.length === 0 ? { verdict: "auto", reasons: [], autoBecause: "internal" } : { verdict: "ask", reasons: told };
}
