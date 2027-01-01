# The programs that stand in for a Mac's own while the macOS app is built on Linux (`npm run dist:mac:linux`):
# `docker buildx build --output type=local,dest=scripts/linux/mac-tools/out scripts/linux/mac-tools`. Only the build runs them; none of
# them is in the app.
#   rcodesign       codesign  the ad-hoc signature                      github.com/indygreg/apple-platform-rs   MPL-2.0
#   mkfs.hfsplus    hdiutil   an empty volume (Apple's own newfs_hfs)   Ubuntu's hfsprogs                       APSL-2.0
#   hfsplus, dmg    hdiutil   the files into it, and the .dmg of it     github.com/mozilla/libdmg-hfsplus       GPL-3.0
#   file            file      what @electron/universal tells programs by Ubuntu's                                BSD-2-Clause
# hfsplus, dmg and mkfs.hfsplus are what Firefox's macOS builds use on Linux. lipo is scripts/linux/lipo.
FROM docker.io/library/ubuntu:24.04 AS build
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl git g++ cmake make \
      libbz2-dev zlib1g-dev liblzma-dev liblzfse-dev libssl-dev hfsprogs file && rm -rf /var/lib/apt/lists/*
RUN mkdir -p /out/lib /src

# By commit: the repository makes no releases.
RUN git init -q /src && cd /src && git fetch -q --depth 1 https://github.com/mozilla/libdmg-hfsplus fa1f1561cad074f5bd75811d3914a4d6191679e1 \
    && git checkout -q FETCH_HEAD && cmake -B /build -DCMAKE_BUILD_TYPE=Release /src && make -C /build -j"$(nproc)" dmg-bin hfsplus
RUN curl -fsSL --retry 3 -o /tmp/rcodesign.tgz \
      https://github.com/indygreg/apple-platform-rs/releases/download/apple-codesign%2F0.29.0/apple-codesign-0.29.0-x86_64-unknown-linux-musl.tar.gz \
    && echo "dbe85cedd8ee4217b64e9a0e4c2aef92ab8bcaaa41f20bde99781ff02e600002  /tmp/rcodesign.tgz" | sha256sum -c - \
    && tar -xzf /tmp/rcodesign.tgz -C /out --strip-components=1 --wildcards '*/rcodesign'

# With the libraries they were built against beside them, since the runner's may be others.
RUN set -e; cp /build/dmg/dmg /build/hfs/hfsplus "$(command -v mkfs.hfsplus)" "$(command -v file)" /out/lib/; \
    cp -L /usr/share/misc/magic.mgc /out/lib/; \
    for f in dmg hfsplus mkfs.hfsplus file; do \
      ldd "/out/lib/$f" | grep -oE '/[^ ]+' | xargs -I{} cp -Ln {} /out/lib/; \
      printf '#!/bin/sh\nlib=$(dirname "$0")/lib\nexport MAGIC="$lib/magic.mgc"\nexec "$lib/ld-linux-x86-64.so.2" --library-path "$lib" "$lib/%s" "$@"\n' "$f" > "/out/$f"; \
      chmod +x "/out/$f"; \
    done

FROM scratch
COPY --from=build /out /
