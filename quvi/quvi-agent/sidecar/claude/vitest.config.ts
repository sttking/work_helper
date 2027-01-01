import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    include: ['test/**/*.test.ts'],
    // The process tests start the built daemon and bridge (dist/) and wait on real sockets.
    testTimeout: 30_000,
  },
});
