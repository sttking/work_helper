// Stops a Windows installer that would go out without the programs of hold/ (hold/Dockerfile builds them into hold/out):
// such an app could not hold what it runs, and would say so only on a person's PC.
import { existsSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const out = join(dirname(fileURLToPath(import.meta.url)), "../hold/out");
const missing = ["quring-hold.exe", "quring-hold-try.exe", "quring-files.exe", "quring-type.exe", "quring-hands.exe", "quring-camera.exe"].filter((f) => !existsSync(join(out, f)));
if (missing.length > 0) {
  console.error(`hold/out has no ${missing.join(", ")} - build them first: docker buildx build --output type=local,dest=hold/out hold`);
  process.exit(1);
}
