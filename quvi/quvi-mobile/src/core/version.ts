/** Android's own order of versions. Two digits short of its limit (2 100 000 000), and always growing with the version. */
export function versionCode(version: string): number {
  const m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(version);
  if (m === null) throw new Error(`not <major>.<minor>.<patch>, each up to 999: ${version}`);
  // Android refuses 0, which is what 0.0.0 would be.
  return Number(m[1]) * 1_000_000 + Number(m[2]) * 1_000 + Number(m[3]) || 1;
}
