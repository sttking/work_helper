import { sftpPath } from "./remoteTools";
import { say } from "./i18n";

/** The three SFTP calls the package's directory needs — `ssh2`'s `SFTPWrapper` has them, and a test gives them in memory. */
export interface DirSftp {
  stat(path: string, cb: (err?: Error | null) => void): void;
  mkdir(path: string, cb: (err?: Error | null) => void): void;
  realpath(path: string, cb: (err: Error | null | undefined, absolute: string) => void): void;
}

/**
 * The directory a package goes to — made as `mkdir -p` makes it, and returned as the target's own absolute path.
 *
 * `dir` is the domain's target directory as it was written, so it may start with `~`. SFTP is not a shell and does not
 * expand it: given as it is, `~/qv` becomes a folder named `~` in the home ({@link sftpPath} is the home as SFTP names it).
 * The absolute path comes from the target's `realpath` after the folder exists, so what is uploaded, checked and told to
 * the person is one place — never a path that only reads the same.
 */
export async function ensureShipDir(s: DirSftp, dir: string): Promise<string> {
  const asked = sftpPath(dir).replace(/\/+$/, "") || "/";
  let at = asked.startsWith("/") ? "" : ".";
  for (const part of asked.split("/").filter(Boolean)) {
    at = `${at}/${part}`;
    const exists = await new Promise<boolean>((resolve) => s.stat(at, (err) => resolve(!err)));
    if (!exists) await new Promise<void>((resolve, reject) => s.mkdir(at, (err) => (err ? reject(new Error(`mkdir ${at}: ${err.message}`)) : resolve())));
  }
  return new Promise<string>((resolve, reject) =>
    s.realpath(asked, (err, absolute) => (err ? reject(new Error(say("ship.remotePath", { error: err.message }))) : resolve(absolute))),
  );
}
