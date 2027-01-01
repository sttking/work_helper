import { requireOptionalNativeModule } from "expo";

interface Downloads {
  save(fileUri: string, name: string, mime: string): Promise<boolean>;
}

const native = requireOptionalNativeModule<Downloads>("QuringDownloads");

/** Whether the file now is in the phone's Downloads. False where the platform has no such place for an app (iOS, Android 9). */
export async function saveToDownloads(fileUri: string, name: string, mime: string): Promise<boolean> {
  return native === null ? false : native.save(fileUri, name, mime);
}
