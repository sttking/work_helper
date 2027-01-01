# m6r2vn. A camera that takes no position is turned by a program that always stops it, and told by time — Decision Record

> Date: 2026-12-31
> Decision: where Chromium cannot turn a camera, a small Windows program of the app starts the camera's motor and stops it after a
>   time, and stops it at once when the app is gone. The degrees asked for become a time at a guessed speed; the answer tells the time.
> Rejected: doing it in the app's own process — a crash of the app would leave the motor running; asking for seconds instead of
>   degrees — the agent does not know which kind of camera it is before it asks, and one word for both is simpler; going to an end before
>   every turn to have a reference — each picture would sweep the whole room, and how well it comes back is not measured; working out an
>   angle from the time — no camera tells its speed.
> 영향 도메인: pc_use

## 1. Context

ADR t4w8pc turns cameras with Chromium's pan and tilt. The conference camera this was wanted for (Logitech BCC950) was then tried on
Windows 11: its absolute pan and tilt are errors even to read, and only the relative ones work — a value other than 0 starts the motor
and 0 stops it. Chromium's Windows capture code asks for the ranges of `CameraControl_Pan` and `CameraControl_Tilt` only and never for
the relative properties, so it reports that this camera has neither, and the picture is taken without a turn.

Microsoft's `KSPROPERTY_CAMERACONTROL_PAN_RELATIVE` and `_TILT_RELATIVE` say the same of every such camera: the value is a speed, right
and up positive, and 0 stops.

## 2. Decision

1. **`quring-camera.exe`** beside the app's other Windows programs. It finds the one camera by the name and the USB maker and model
   Chromium shows, runs pan and then tilt, and stops each.
2. **The stop does not hang on the app.** The program stops when its standard input ends, which the system sees to when the app is gone.
   It is started apart from the app, for Windows ends the app's other programs with it. The app never kills it while it turns. When it breaks off without an answer, a second one sends the stop.
3. **Half of the camera's highest speed**; most have one speed.
4. **The answer tells what is known**: the way, the seconds, whether the picture changed. An unchanged picture is how an end shows.
5. **An end as a reference is a use, not a step**: a turn of 360 degrees goes to the end, and the agent goes on from there when it wants one.

## 3. Consequences

- **`pc_use.md`** — PCU-I11 new, PCU-C2 amended.
- **No microphone**: the program has no part in sound or picture, and the page that takes the picture asks for video only.
- **Not measured**: the speed of a real camera (40 degrees a second is a guess), how well it comes back from an end, and turning it from
  one program while another shows its picture.
- **A stop that a camera refuses** ends at the camera's own end, and the person is told.

## Appendix

### Changelog
- **2026-12-31** — Written.
