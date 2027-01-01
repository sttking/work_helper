// Android refuses plain http to every host but the phone itself (core/address.ts asks the same of a typed address), whatever
// the target SDK's default is.
import fs from "node:fs";
import path from "node:path";
import { AndroidConfig, type ConfigPlugin, withAndroidManifest, withDangerousMod } from "expo/config-plugins";

const RULES = `<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
  <base-config cleartextTrafficPermitted="false" />
  <domain-config cleartextTrafficPermitted="true">
    <domain includeSubdomains="false">localhost</domain>
    <domain includeSubdomains="false">127.0.0.1</domain>
  </domain-config>
</network-security-config>
`;

const withLoopbackCleartext: ConfigPlugin = (config) => {
  const withFile = withDangerousMod(config, [
    "android",
    async (c) => {
      const dir = path.join(c.modRequest.platformProjectRoot, "app/src/main/res/xml");
      await fs.promises.mkdir(dir, { recursive: true });
      await fs.promises.writeFile(path.join(dir, "network_security_config.xml"), RULES);
      return c;
    },
  ]);
  return withAndroidManifest(withFile, (c) => {
    AndroidConfig.Manifest.getMainApplicationOrThrow(c.modResults).$["android:networkSecurityConfig"] = "@xml/network_security_config";
    return c;
  });
};

export default withLoopbackCleartext;
