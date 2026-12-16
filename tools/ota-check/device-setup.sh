#!/system/bin/sh
# Runs on the emulator as root (after adb root), from tools/ota-check/run.sh:
#
#   sh /data/local/tmp/ota/device-setup.sh <hash>
#
# Points GitHub's host names at the runner and makes the test CA a system CA, so that the
# release build, which trusts system CAs only, talks to the stand-in for GitHub as it would to
# GitHub. /data/local/tmp/ota must hold ca.pem (the CA) and hosts (the host names to serve);
# <hash> is the CA's subject_hash_old, the name Android looks a CA up by.
#
#   - Names: netd answers every app's lookups, and reads /system/etc/hosts first. The file is
#     replaced by a bind mount, in netd's mount namespace.
#   - Trust: Android 14 reads its system CAs from the conscrypt APEX's cacerts. Every app is
#     forked from a zygote and starts with a copy of its mount namespace, so the directory is
#     replaced there, by a tmpfs holding the system's CAs and the test CA; apps started from
#     then on trust it.
#
# Everything is in memory: a reboot of the emulator undoes it.
set -u
dir=/data/local/tmp/ota
hash=$1
apex=/apex/com.android.conscrypt/cacerts
fail() { echo "device-setup: $*" >&2; exit 1; }

[ -f "$dir/ca.pem" ] && [ -f "$dir/hosts" ] || fail "missing $dir/ca.pem or $dir/hosts"

chmod 644 "$dir/hosts"
chcon u:object_r:system_file:s0 "$dir/hosts" || fail "cannot label the hosts file"
if ! grep -q "api.github.com" /system/etc/hosts; then
    mount --bind "$dir/hosts" /system/etc/hosts || fail "cannot replace /system/etc/hosts"
fi

store=$dir/store
rm -rf "$store"
mkdir -p "$store"
cp "$apex"/* "$store"/ || fail "cannot copy the system's CAs"
cp "$dir/ca.pem" "$store/$hash.0"
chmod 755 "$store"
chmod 644 "$store"/*
echo "device-setup: $(ls "$store" | wc -l) CAs in the store"

zygotes=$(pidof zygote64 zygote)
[ -n "$zygotes" ] || fail "no zygote is running"
for z in $zygotes; do
    nsenter --mount="/proc/$z/ns/mnt" -- /system/bin/sh -c "
        if [ ! -f $apex/$hash.0 ]; then
            mount -t tmpfs tmpfs $apex || exit 1
            cp $store/* $apex/ || exit 1
        fi
        chown root:root $apex $apex/*
        chmod 755 $apex
        chmod 644 $apex/*
        chcon u:object_r:system_file:s0 $apex $apex/*
        if ! grep -q api.github.com /system/etc/hosts; then mount --bind $dir/hosts /system/etc/hosts; fi
        [ -f $apex/$hash.0 ] && echo \"device-setup: zygote $z sees \$(ls $apex | wc -l) CAs, the test CA among them\"
    " || fail "cannot replace the CAs in zygote $z's namespace"
done

ping -c 1 -W 2 api.github.com 2>&1 | head -1
