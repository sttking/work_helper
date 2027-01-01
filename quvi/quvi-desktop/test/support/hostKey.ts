import { utils } from "ssh2";

/**
 * A key for an ssh2 test server. ssh2 1.17's generator cuts every leading zero byte off the public key (lib/keygen.js), so one key in
 * 256 is short and ssh2 cannot read it back: such a key is made again.
 */
export function hostKey(): string {
  for (;;) {
    const key = utils.generateKeyPairSync("ed25519").private;
    if (!(utils.parseKey(key) instanceof Error)) return key;
  }
}
