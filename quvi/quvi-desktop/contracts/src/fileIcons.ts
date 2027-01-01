// A file's or folder's icon by its name, as VS Code's Material Icon Theme picks it (fileIcons.generated.ts, MIT), for the
// 작업 공간's files pane. The icon is a data URL of the theme's own SVG, drawn as an image: nothing of a file's name reaches
// markup.
import { EXTENSIONS, FILE, FILE_NAMES, FOLDER, FOLDER_NAMES, FOLDER_NAMES_OPEN, FOLDER_OPEN, SVG } from "./fileIcons.generated.js";

/** The theme's icon name for a file (`kind` file) or a folder (`kind` dir, `open` when it is expanded). */
export function fileIconName(name: string, kind: "file" | "dir", open = false): string {
  const n = name.toLowerCase();
  if (kind === "dir") return (open ? FOLDER_NAMES_OPEN[n] : FOLDER_NAMES[n]) ?? (open ? FOLDER_OPEN : FOLDER);
  const exact = FILE_NAMES[n];
  if (exact) return exact;
  // The longest known extension wins: `a.d.ts` is `d.ts` before `ts`, `x.tar.gz` falls to `gz`.
  for (let i = n.indexOf("."); i >= 0; i = n.indexOf(".", i + 1)) {
    const hit = EXTENSIONS[n.substring(i + 1)];
    if (hit) return hit;
  }
  return FILE;
}

const urls = new Map<string, string>();

/** The icon as a `data:image/svg+xml` URL, for an `<img>`. */
export function fileIconUrl(name: string, kind: "file" | "dir", open = false): string {
  const icon = fileIconName(name, kind, open);
  let u = urls.get(icon);
  if (u === undefined) {
    u = "data:image/svg+xml;charset=utf-8," + encodeURIComponent(SVG[icon] ?? SVG[kind === "dir" ? FOLDER : FILE]!);
    urls.set(icon, u);
  }
  return u;
}
