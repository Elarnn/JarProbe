#!/bin/bash
# Runs as the current unprivileged user in Ubuntu. No sample path is evaluated by the shell.
set -euo pipefail
export PATH=/usr/bin:/bin
umask 077
fail() { echo "$*" >&2; exit 1; }
[[ $EUID != 0 && $(uname -m) == x86_64 ]] || fail 'Use an unprivileged Ubuntu x86_64 account'
for tool in systemd-run systemctl curl sha256sum dpkg-deb tar flock; do
    command -v "$tool" >/dev/null || fail "Missing $tool"
done
cache="$HOME/.cache/jarprobe"
mkdir -p "$cache"
runtime="$cache/temurin-21.0.13.1-bwrap-0.9.0-3"
prepare() (
    exec 9>"$cache/install.lock"
    flock -w 180 9
    if [[ ! -x "$runtime/jre/bin/java" || ! -x "$runtime/usr/bin/bwrap" ]]; then
        [[ ! -e "$runtime" ]] || fail "Incomplete cache: $runtime"
        tmp=$(mktemp -d "$cache/.setup-XXXXXXXX")
        trap 'rm -rf -- "$tmp"' EXIT
        cd "$tmp"
        fetch() {
            curl --fail --silent --show-error --location --retry 2 --max-time 180 --proto '=https' --proto-redir '=https' -o "$1" "$2"
            echo "$3  $1" | sha256sum --status -c - || fail "SHA-256 mismatch: $1"
        }
        fetch bwrap.deb https://archive.ubuntu.com/ubuntu/pool/main/b/bubblewrap/bubblewrap_0.9.0-1ubuntu0.3_amd64.deb 2461f1beee9cb04c8942739fe1a2b37e7b7c2a3d518f0779dc75f9245baa3094
        fetch jre.tar.gz 'https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jre_x64_linux_hotspot_21.0.13.1_2.tar.gz' 18f44fab9065217f3ba61d0eef8a7b5f3c3713aa7293001b0d4ac10ede3850f0
        dpkg-deb -x bwrap.deb runtime
        mkdir runtime/jre
        tar -xzf jre.tar.gz --strip-components=1 -C runtime/jre
        mv runtime "$runtime"
    fi
)
prepare
graphics=()
if [[ ${4:-} == client ]]; then
    # Keep X11 local to the private mount, PID and network namespaces.
    display="$cache/xvfb-v1"
    if [[ ! -x "$display/usr/bin/Xvfb" ]]; then
        (
            exec 9>"$cache/install.lock"
            flock -w 180 9
            [[ ! -x "$display/usr/bin/Xvfb" ]] || exit 0
            tmp=$(mktemp -d "$cache/.graphics-XXXXXXXX")
            trap 'rm -rf -- "$tmp"' EXIT
            cd "$tmp"
            for package in xvfb x11-xkb-utils libxfont2 libxkbfile1 libfontenc1; do
                metadata=$(apt-cache show --no-all-versions "$package")
                file=$(awk '/^Filename: / {print $2; exit}' <<< "$metadata")
                hash=$(awk '/^SHA256: / {print $2; exit}' <<< "$metadata")
                [[ $file == pool/* && $hash =~ ^[a-f0-9]{64}$ ]] || fail "Missing Ubuntu package metadata: $package"
                curl -fsSL --retry 2 --max-time 90 --proto '=https' --proto-redir '=https' \
                    -o package.deb "https://archive.ubuntu.com/ubuntu/$file"
                echo "$hash  package.deb" | sha256sum --status -c - || fail "Invalid $package"
                dpkg-deb -x package.deb display
            done
            mv display "$display"
        )
    fi
    graphics=(--ro-bind "$display/usr" /graphics --ro-bind "$display/usr/bin/xkbcomp" /usr/bin/xkbcomp
        --ro-bind /usr/share/X11/xkb /usr/share/X11/xkb --setenv DISPLAY :87
        --setenv LD_LIBRARY_PATH /graphics/lib/x86_64-linux-gnu --setenv LIBGL_ALWAYS_SOFTWARE 1
        --setenv LP_NUM_THREADS 2 --setenv ALSOFT_DRIVERS null --setenv XDG_RUNTIME_DIR /tmp/home)
fi
unit=$1
seconds=$2
shift 2
[[ $unit =~ ^jarprobe-[a-f0-9]+$ && $seconds =~ ^[0-9]+$ ]] || fail 'Invalid parameters'
# The host stops this exact transient unit on cancellation. RuntimeMaxSec also applies if the UI disappears.
exec systemd-run --user --pipe --wait --collect --quiet --unit="$unit" \
    -p RuntimeMaxSec="$seconds" -p TimeoutStopSec=3 -p KillMode=control-group \
    -p MemoryMax=3G -p MemorySwapMax=0 -p TasksMax=256 -p CPUQuota=200% -p LimitCORE=0 \
    -p NoNewPrivileges=yes -p 'RestrictAddressFamilies=AF_UNIX AF_INET AF_INET6 AF_NETLINK' \
    "$runtime/usr/bin/bwrap" --unshare-all --unshare-user --disable-userns --die-with-parent --new-session \
    --cap-drop ALL --clearenv --setenv PATH /jre/bin:/usr/bin --setenv HOME /tmp/home \
    --setenv LANG C.UTF-8 --hostname jarprobe --proc /proc --dev /dev \
    --ro-bind /usr/lib/x86_64-linux-gnu /usr/lib/x86_64-linux-gnu \
    --symlink usr/lib /lib --symlink usr/lib/x86_64-linux-gnu /lib64 \
    --ro-bind /usr/bin/bash /usr/bin/bash --symlink bash /usr/bin/sh --symlink usr/bin /bin \
    "${graphics[@]}" \
    --ro-bind "$runtime/jre" /jre --ro-bind "$PWD/input" /input \
    --size 1610612736 --tmpfs /tmp --chdir /tmp --remount-ro / \
    /jre/bin/java -Xmx512m -Duser.home=/tmp/home -cp /input/scanner.jar \
    io.github.elarnn.jarprobe.cli.SandboxWorker "$@"
