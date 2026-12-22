#!/system/bin/sh
# Keeps BSG's Google Camera port off the internet. The system forgets this block at every reboot.
# To allow internet again: create the file allow_internet in this folder and reboot.
MODDIR=${0%/*}
[ -f "$MODDIR/allow_internet" ] && exit 0
block() {
    cmd connectivity set-chain3-enabled true >/dev/null 2>&1
    N=0
    for P in $(pm list packages --user 0 com.android.MGC_ 2>/dev/null | sed 's/^package://'); do
        cmd connectivity set-package-networking-enabled false "$P" >/dev/null 2>&1
        case $(cmd connectivity get-package-networking-enabled "$P" 2>/dev/null) in *:deny) N=$((N + 1)) ;; *) return 1 ;; esac
    done
    [ $N -gt 0 ]
}
# As early as the system accepts it, and once more after boot in case something reset it.
I=0; until block || [ $I -ge 120 ]; do I=$((I + 1)); sleep 1; done
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done
sleep 10; block && log -t GCamBridge "port internet blocked" || log -p w -t GCamBridge "port internet NOT blocked"
