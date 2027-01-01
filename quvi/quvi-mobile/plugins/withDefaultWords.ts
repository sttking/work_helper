// The lines `locales` translates, in the app's own default resources. The modules hold them as well, but the release build's
// lint reads only the app's own and stops at a translation whose default it does not find there.
import { AndroidConfig, type ConfigPlugin, withStringsXml } from "expo/config-plugins";

const withDefaultWords: ConfigPlugin<Record<string, string>> = (config, words) =>
  withStringsXml(config, (c) => {
    c.modResults = AndroidConfig.Strings.setStringItem(
      Object.entries(words).map(([name, _]) => ({ $: { name }, _ })),
      c.modResults,
    );
    return c;
  });

export default withDefaultWords;
