# The system of the box (Debian 13) with what the Python packages need to compile.
# Rust comes from rustup: the one of Debian 13 (1.85) is too old for hf-xet.
FROM debian:trixie
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends \
    python3 python3-pip python3-dev python3-venv gcc g++ make cmake ninja-build pkg-config binutils git \
    ca-certificates curl libc6-dev libffi-dev libyaml-dev libxml2-dev libxslt1-dev libssl-dev libpq-dev \
    libicu-dev >/dev/null
ENV RUSTUP_HOME=/opt/rustup CARGO_HOME=/opt/cargo PATH=/opt/cargo/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
RUN case "$(dpkg --print-architecture)" in armhf) t=armv7-unknown-linux-gnueabihf ;; arm64) t=aarch64-unknown-linux-gnu ;; esac \
 && u="https://static.rust-lang.org/rustup/dist/$t/rustup-init" \
 && cd /tmp && curl -fsSL --retry 5 -O "$u" && curl -fsSL --retry 5 "$u.sha256" | sed 's/ .*/  rustup-init/' | sha256sum -c - \
 && chmod +x rustup-init && ./rustup-init -y -q --profile minimal --default-toolchain stable --no-modify-path && rm rustup-init \
 && rustc --version
