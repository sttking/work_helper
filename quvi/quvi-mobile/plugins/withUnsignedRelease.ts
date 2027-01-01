// The released app leaves Gradle with no signature: its key is not where it is built. The generated project would sign it with
// React Native's public debug key, and such a file installs, so one that slipped out would look like the real one.
import { type ConfigPlugin, withAppBuildGradle } from "expo/config-plugins";

const RELEASE_SIGNING = /(buildTypes\s*\{[\s\S]*?\brelease\s*\{[^}]*?)\n\s*signingConfig signingConfigs\.debug(?=\n)/;

export function unsignedRelease(gradle: string): string {
  const out = gradle.replace(RELEASE_SIGNING, "$1");
  if (out === gradle) throw new Error("build.gradle: the release build's signingConfig is not where it was");
  return out;
}

const withUnsignedRelease: ConfigPlugin = (config) =>
  withAppBuildGradle(config, (c) => {
    // A second prebuild over the same android/ finds it done.
    if (!c.modResults.contents.includes(MARK)) c.modResults.contents = `${MARK}\n${unsignedRelease(c.modResults.contents)}`;
    return c;
  });

const MARK = "// quvi-mobile: the release build is not signed here";

export default withUnsignedRelease;
