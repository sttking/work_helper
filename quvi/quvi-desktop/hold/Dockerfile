# Builds the five programs of this folder for Windows on Linux: `docker buildx build --output type=local,dest=out .`
# Debian and not Alpine: Rust's own release for it is the one the Windows target is tested from.
FROM docker.io/library/rust:1.93-bookworm AS build
RUN apt-get update && apt-get install -y --no-install-recommends python3-pip && rm -rf /var/lib/apt/lists/* \
    && pip3 install --no-cache-dir --break-system-packages ziglang==0.15.1 cargo-zigbuild==0.25.1 \
    && rustup target add x86_64-pc-windows-gnu
WORKDIR /hold
COPY Cargo.toml Cargo.lock build.rs ./
COPY src ./src
COPY tests ./tests
RUN cargo test --locked --bin quring-hold-try --bin quring-files --bin quring-type --bin quring-hands --bin quring-camera --test look --test keep
# Empty: without it a release build sends MXC's diagnostic data to Microsoft, with no setting to stop it (PCF-I7).
ENV MXC_TELEMETRY_COMPONENT_PATH=
RUN cargo zigbuild --locked --release --target x86_64-pc-windows-gnu

FROM scratch
COPY --from=build /hold/target/x86_64-pc-windows-gnu/release/quring-hold.exe /hold/target/x86_64-pc-windows-gnu/release/quring-hold-try.exe /hold/target/x86_64-pc-windows-gnu/release/quring-files.exe /hold/target/x86_64-pc-windows-gnu/release/quring-type.exe /hold/target/x86_64-pc-windows-gnu/release/quring-hands.exe /hold/target/x86_64-pc-windows-gnu/release/quring-camera.exe /
