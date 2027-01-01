// The small window that takes the picture, and is what the person sees while the camera is on (main/pcUse/camera.ts).
import type { MotorAxis, MotorTurn, Points } from "../core/cameraMove";
import type { Move } from "../core/pcUse";

/** `list`: the window stays out of sight and no camera is turned on. */
export type CameraJob = { do: "list" } | { do: "photo"; camera: string; conversation: string; move: Move };

export interface Photo {
  jpeg: Uint8Array;
  width: number;
  height: number;
  points: Record<string, { at: number; min: number; max: number }>;
  cannot: (keyof Points)[];
  atEnd: (keyof Points)[];
  /** Only of a camera turned by its motor. `changed`: the picture after it is another than before. */
  motor?: MotorTurn & { changed: boolean };
}

/** `why`: the name Chromium gives the failure, or `gone` when no camera has that name now. */
export type CameraDone = { names: string[] } | { photo: Photo } | { failed: string };

export interface CameraApi {
  job(): Promise<CameraJob | null>;
  /** Runs the motors of the camera Chromium calls `label`, in milliseconds. Null: this app has nothing to run them with. */
  turn(label: string, times: Record<MotorAxis, number>): Promise<MotorTurn | null>;
  done(result: CameraDone): void;
  stop(): void;
}

export const CameraChannel = { job: "camera:job", turn: "camera:turn", done: "camera:done", stop: "camera:stop" } as const;
