// What the app and quring say to each other about a package delivery (`ship_send`): a registered server's packager
// creates the call, quring lists it to an app that says `ship`, and the app sends the package to the domain's target
// directory and reports each stage. The package's address is never in the call: the app reads the bytes from quring's own
// origin, which fetches them from the packager.

/** The relay call a delivery makes. */
export const SHIP_SEND_TOOL = "ship_send";
/** The capability on `GET /relay/pending` (`RELAY_CAPS_HEADER`) without which quring lists no `ship_send`. */
export const SHIP_RELAY_CAP = "ship";

/**
 * `args` of a `ship_send` (`GET /relay/pending`), beside the call's `target` (`{host, dir, jumpHost}`), `auth` (`key` or
 * `password`) and `conversation`. `name` is a plain file name — it is written under the target directory as it is.
 */
export interface ShipSendArgs {
  name: string;
  /** Bytes. */
  size: number;
  /** Lower- or upper-case hex, 64 characters. */
  sha256: string;
  /** The release the package carries, for display. */
  tag?: string;
}

export type ShipStage = "DOWNLOADING" | "DOWNLOADED" | "UPLOADING" | "VERIFYING" | "DONE" | "FAILED";
/** Once quring took one of these, it takes no other stage for the call (409). */
export const SHIP_FINAL_STAGES: readonly ShipStage[] = ["DONE", "FAILED"];

/** `POST /relay/:id/report`. */
export interface ShipReport {
  stage: ShipStage;
  device: string;
  error?: string;
  /** DONE: the target's sha256sum matched (false: it had none, and only the size was checked). */
  remoteVerified?: boolean;
  /** Where on the target the bytes stand, counting the part a resume kept — the package's size once it is all sent. */
  sentBytes?: number;
  /** A resumed upload: the byte it began at. */
  resumedFrom?: number;
}

/** `POST /relay/:id/report` → this; 409 once a final stage was taken, 404 when it is not this person's approved `ship_send`. */
export interface ShipReportAnswer {
  ok: true;
  stage: ShipStage;
  final: boolean;
}

/**
 * The package's bytes, on quring's own origin, served while the call is approved and the person may use the domain. A
 * `Range: bytes=<from>-` is honoured: 206 with `Content-Range: bytes <from>-<to>/<total>`, 416 when `from` is past the end.
 */
export const shipPackagePath = (id: string): string => `/relay/${encodeURIComponent(id)}/package`;
export const shipReportPath = (id: string): string => `/relay/${encodeURIComponent(id)}/report`;
