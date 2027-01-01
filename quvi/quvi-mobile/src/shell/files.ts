import { Directory, File, Paths } from "expo-file-system";
import * as Sharing from "expo-sharing";
import { safeName, type Sink } from "../core/incoming";
import { saveToDownloads } from "../../modules/downloads";

const folder = () => new Directory(Paths.cache, "saving");

/** What an earlier run left behind. */
export function clearSaving(): void {
  const dir = folder();
  if (dir.exists) dir.delete();
}

function place(id: string, name: string): File {
  const dir = new Directory(folder(), id);
  dir.create({ intermediates: true, idempotent: true });
  return new File(dir, name);
}

export function openSink(run: string): (id: string, name: string) => Sink {
  return (id, name) => {
    const file = place(`${run}-${safeName(id)}`, name);
    file.create({ overwrite: true });
    return {
      write: (base64) => file.write(base64, { encoding: "base64", append: true }),
      discard: () => { if (file.exists) file.delete(); },
    };
  };
}

/** Puts a whole file where the person finds it. True when it is in Downloads; otherwise the share sheet was shown. */
export async function deliver(run: string, id: string, name: string, mime: string): Promise<boolean> {
  const file = place(`${run}-${safeName(id)}`, safeName(name));
  try {
    if (await saveToDownloads(file.uri, file.name, mime)) return true;
    await Sharing.shareAsync(file.uri, mime === "" ? {} : { mimeType: mime });
    return false;
  } finally {
    if (file.exists) file.delete();
  }
}
