// The shell's own call kinds on the camera of this PC (docs/spec/pc_use.md): which there are, and one picture.
// The server asks for none of them to be asked: this PC asks for the camera itself, once for as long as the person says.
import type { CommandJudgement } from "@contracts/remote";
import {
  CAMERA_CAP, CAMERA_LIST_TOOL, CAMERA_PHOTO_TOOL, listPolicy, type Move, oneNamed, photoArgs, type PhotoArgs, type UseGrant,
} from "../../core/pcUse";
import type { PolicyArgs } from "../../core/pcFileArgs";
import { visible } from "../../core/visible";
import { dateTime, say } from "../../core/i18n";
import type { Photo } from "../../shared/camera";
import { type CallHandler, GoesOn, type PendingCall, type Prepared, Refused, type RelayResult } from "./callKinds";

export interface PcCameraCallsDeps {
  able: boolean;
  names(): Promise<string[]>;
  /** `mayStart` is asked when the turn of this picture comes, and throws when it is no longer to be taken. */
  photo(camera: string, conversation: string, move: Move, mayStart: () => void): Promise<Photo>;
  /** Ends the picture under way. */
  stop(): void;
  /** The grant for the camera, asked for when there is none. Throws when the person gives none. */
  grant(c: PendingCall, a: PhotoArgs, cameras: readonly string[], wanted: string | null): Promise<UseGrant>;
  /** What the conversation may use now. */
  grants(c: PendingCall, policy: PolicyArgs): readonly UseGrant[];
  holds(id: string): boolean;
}

const TOOLS = [CAMERA_LIST_TOOL, CAMERA_PHOTO_TOOL];
const done = (o: unknown): RelayResult => ({ ok: true, exitCode: 0, stdout: JSON.stringify(o) });
const listed = (names: readonly string[]): string => names.map(visible).join(", ");

export function pcCameraCalls(d: PcCameraCallsDeps): CallHandler {
  /** What the person granted while the call was planned, for the run that follows it. */
  const plans = new Map<string, { grant: UseGrant; camera: string; move: Move }>();

  const planPhoto = async (c: PendingCall): Promise<Prepared> => {
    const a = photoArgs(c.args);
    const cameras = await d.names();
    if (cameras.length === 0) throw new Refused(say("camera.none"));
    const wanted = a.camera === null ? null : oneNamed(cameras, a.camera);
    if (a.camera !== null && wanted === null) throw new Refused(say("camera.notThat", { names: listed(cameras) }));
    const grant = await d.grant(c, a, cameras, wanted);
    const camera = grant.name ?? cameras[0]!;
    plans.set(c.id, { grant, camera, move: a.move });
    // The relay says nothing of a call that ran out before it was run.
    setTimeout(() => plans.delete(c.id), Math.max(0, Date.parse(c.expiresAt) - Date.now())).unref();
    return plan(c, say("camera.photoLabel", { camera: visible(camera) }), [[say("use.camera"), visible(camera)]], [grant.id]);
  };

  return {
    judge: (): CommandJudgement => ({ verdict: "auto", reasons: [], autoBecause: "read-only" }),
    rememberable: () => null,
    caps: d.able ? [CAMERA_CAP] : [],
    claims: (c) => TOOLS.includes(c.tool),

    prepare: async (c) => {
      if (!d.able) throw new Refused(say("camera.windowsOnly"));
      if (c.tool === CAMERA_PHOTO_TOOL) return planPhoto(c);
      return plan(c, say("camera.listLabel"), [], []);
    },

    run: async (c, _p, ctx) => {
      if (c.tool === CAMERA_LIST_TOOL) {
        const granted = d.grants(c, listPolicy(c.args));
        const names = await d.names();
        return done({ cameras: names.map((name) => ({ name, granted: granted.find((g) => g.name === name)?.scope ?? null })) });
      }
      const p = plans.get(c.id);
      plans.delete(c.id);
      // Withdrawn while the call waited in the line.
      if (!p || !d.holds(p.grant.id)) throw new Refused(say("camera.ended"));
      ctx.onCancel(() => d.stop());
      const shot = await d.photo(p.camera, c.conversation.title ?? "", p.move, () => {
        // Stopped or withdrawn behind another picture: `stop` ends only the one under way.
        if (ctx.cancelled) throw new Refused(say("camera.stopped"));
        if (!d.holds(p.grant.id)) throw new Refused(say("camera.ended"));
      });
      const held = d.holds(p.grant.id);
      // The picture came through and does not go: what it would have told of the motor goes without it.
      if ((ctx.cancelled || !held) && shot.motor?.notStopped) {
        throw new GoesOn(`${say(held ? "camera.stopped" : "camera.ended")} ${say("camera.notStopped")}`);
      }
      if (!held) throw new Refused(say("camera.ended"));
      const { jpeg, ...told } = shot;
      return {
        ...done({ camera: p.camera, grant: p.grant.id, scope: p.grant.scope, size: jpeg.length, ...told }),
        contentBase64: Buffer.from(jpeg).toString("base64"),
      };
    },
  };
}

function plan(c: PendingCall, label: string, rows: [string, string][], by: readonly string[]): Prepared {
  return {
    approval: {
      heading: label,
      rows: [...rows, [say("common.conversation"), visible(c.conversation?.title ?? "")], [say("common.expires"), dateTime(c.expiresAt)]],
      accept: say("use.allow"),
      reject: say("common.decline"),
      terminal: false,
    },
    label,
    detached: true,
    ranBy: () => by,
  };
}
