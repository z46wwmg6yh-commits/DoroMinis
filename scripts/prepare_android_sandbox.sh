#!/usr/bin/env bash
# Prepare the Android sandbox assets:
#   Ubuntu 24.04 (noble) arm64 base tarball  →  assets/ubuntu-base.tar.gz
#
# DoroMinis: single Ubuntu 24.04 PRoot rootfs (see project 议事会决议 #3/#5).
# Canonical's official ubuntu-base (glibc + apt + bash); arm64 packages live on
# ports.ubuntu.com. PRoot itself is still built by deps/build_proot.sh (NDK).
#
# Usage: ./deps/build_proot.sh && ./scripts/prepare_android_sandbox.sh
set -euo pipefail
[ -d "${TMPDIR:-}" ] || export TMPDIR=/tmp

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ASSETS="$ROOT/src/android/app/src/main/assets"
mkdir -p "$ASSETS"

UBUNTU_VERSION="${UBUNTU_VERSION:-24.04.3}"
UBUNTU_CODENAME="${UBUNTU_CODENAME:-noble}"
UBUNTU_URLS=(
  "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-${UBUNTU_VERSION}-base-arm64.tar.gz"
  "https://cdimage.ubuntu.com/ubuntu-base/releases/${UBUNTU_VERSION}/release/ubuntu-base-${UBUNTU_VERSION}-base-arm64.tar.gz"
  "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.2-base-arm64.tar.gz"
)

echo "==> Fetching Ubuntu ${UBUNTU_VERSION} (${UBUNTU_CODENAME}) arm64 base"
ROOTFS_FROM_CACHE=0
if [ -n "${DOROMINIS_ROOTFS_CACHE:-}" ] && [ -s "$DOROMINIS_ROOTFS_CACHE" ] && [ ! -s "$ASSETS/ubuntu-base.tar.gz" ]; then
  echo "    restoring preinstalled rootfs from cache: $DOROMINIS_ROOTFS_CACHE"
  cp "$DOROMINIS_ROOTFS_CACHE" "$ASSETS/ubuntu-base.tar.gz"
  ROOTFS_FROM_CACHE=1
fi
if [ -s "$ASSETS/ubuntu-base.tar.gz" ] && [ -z "${UBUNTU_FORCE_DOWNLOAD:-}" ]; then
  echo "    reusing $ASSETS/ubuntu-base.tar.gz (set UBUNTU_FORCE_DOWNLOAD=1 to refetch)"
else
  TMP_UBUNTU="$(mktemp)"
  downloaded=0
  for url in "${UBUNTU_URLS[@]}"; do
    echo "    trying $url"
    if curl -fL --retry 3 -o "$TMP_UBUNTU" "$url"; then
      downloaded=1
      echo "    got $url"
      break
    fi
  done
  if [ "$downloaded" -ne 1 ]; then
    echo "ERROR: failed to download ubuntu-base arm64 tarball" >&2
    rm -f "$TMP_UBUNTU"
    exit 1
  fi
  mv "$TMP_UBUNTU" "$ASSETS/ubuntu-base.tar.gz"
fi
# Drop the previous Alpine asset so a dirty tree cannot ship both.
rm -f "$ASSETS/alpine-minirootfs.tar.gz" "$ASSETS/alpine-minirootfs.tar"
ls -lh "$ASSETS/ubuntu-base.tar.gz"

# ── Preinstall the runtime essentials INTO the base rootfs ──
# Stock ubuntu-base ships only glibc + apt + bash. Bake python3/curl/etc into
# the tarball so the agent has its tools out of the box on first boot.
ROOTFS_PREINSTALL=(ca-certificates curl wget python3 python3-pip python3-venv python3-httpx unzip psmisc)
if [ "${ROOTFS_PREINSTALL_DISABLE:-}" = "1" ] || [ "$ROOTFS_FROM_CACHE" = "1" ]; then
  echo "==> preinstalled rootfs reused (cache or disabled) — skipping preinstall"
else
  echo "==> Preinstalling essentials into the rootfs: ${ROOTFS_PREINSTALL[*]}"
  WORK="$(mktemp -d)"
  if ! tar -xzf "$ASSETS/ubuntu-base.tar.gz" -C "$WORK"; then
    echo "ERROR: ubuntu-base.tar.gz failed to unpack for preinstall" >&2
    rm -rf "$WORK"
    exit 1
  fi
  install_ok=0
  sudo apt-get update -qq || true
  sudo apt-get install -y -qq qemu-user-static binfmt-support || echo "WARN: qemu-user-static install failed"
  ls -l /usr/bin/qemu-aarch64-static || echo "WARN: qemu-aarch64-static binary missing"
  if sudo cp /usr/bin/qemu-aarch64-static "$WORK/usr/bin/"; then
    sudo cp /etc/resolv.conf "$WORK/etc/resolv.conf"
    sudo mount --bind /dev "$WORK/dev" 2>/dev/null || true
    sudo mount -t proc proc "$WORK/proc" 2>/dev/null || true
    sudo mount --bind /sys "$WORK/sys" 2>/dev/null || true
    if sudo chroot "$WORK" /bin/sh -c '
        set -e
        export DEBIAN_FRONTEND=noninteractive
        apt-get update
        apt-get install -y --no-install-recommends '"${ROOTFS_PREINSTALL[*]}"'
        # Runtime-useless bulk, python3 left intact.
        rm -rf /usr/lib/python3*/test /usr/lib/python3*/idlelib /usr/lib/python3*/turtledemo
        rm -rf /usr/share/doc/* /usr/share/man /usr/share/info
        find /usr/share/locale -mindepth 1 -maxdepth 1 -type d \
          ! -name "zh_CN*" ! -name "en*" -exec rm -rf {} + 2>/dev/null || true
        python3 -c "import httpx, ssl, venv; import sys; assert sys.version_info >= (3, 10)"
        apt-get clean
        rm -rf /var/lib/apt/lists/* /tmp/* /var/tmp/*
    '; then
      install_ok=1
    fi
    sudo umount -f "$WORK/dev" "$WORK/proc" "$WORK/sys" 2>/dev/null || true
    sudo rm -f "$WORK/etc/resolv.conf" "$WORK/usr/bin/qemu-aarch64-static"
  fi
  if [ "$install_ok" -ne 1 ]; then
    echo "WARNING: rootfs preinstall FAILED; shipping the stock ubuntu-base." >&2
    sudo rm -rf "$WORK"
  else
    sudo tar -czf "$ASSETS/ubuntu-base.tar.gz" -C "$WORK" .
    sudo chown "$(id -un):$(id -gn)" "$ASSETS/ubuntu-base.tar.gz"
    sudo rm -rf "$WORK"
  fi
fi

# Cache the preinstalled tarball for the next CI run (skips the 15-min qemu chroot).
if [ -n "${DOROMINIS_ROOTFS_CACHE:-}" ] && [ ! -s "$DOROMINIS_ROOTFS_CACHE" ]; then
  mkdir -p "$(dirname "$DOROMINIS_ROOTFS_CACHE")"
  cp "$ASSETS/ubuntu-base.tar.gz" "$DOROMINIS_ROOTFS_CACHE"
  echo "==> cached preinstalled rootfs at $DOROMINIS_ROOTFS_CACHE"
fi

# --- gzip integrity gate ---
if ! gzip -t "$ASSETS/ubuntu-base.tar.gz" 2>/dev/null; then
  echo "ERROR: $ASSETS/ubuntu-base.tar.gz is not a valid gzip stream" >&2
  exit 1
fi

# --- PRoot binary ---
if [ -f "$ASSETS/proot-aarch64" ]; then
  echo "✓ PRoot binary present: $ASSETS/proot-aarch64"
else
  echo "Error: $ASSETS/proot-aarch64 is missing — run ./deps/build_proot.sh first." >&2
  exit 1
fi

echo "==> Android sandbox assets ready (Ubuntu ${UBUNTU_CODENAME})"
ls -lh "$ASSETS"
