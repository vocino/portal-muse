#!/bin/sh
# Portal Lucy watchdog (Zetatech side). Keeps the unattended desk
# experience true after Portal reboots, app crashes, and daemon deaths:
#   - lucyd systemd service active (video mode)
#   - adb reverse tcp:18700 in place (dies on Portal reboot)
#   - LucyCharm is the preferred HOME and in the foreground
#     (install -r and Portal reboots clear the preference; the parked
#     kiosk re-takes foreground ~30 s after boot until force-stopped)
# Idempotent; safe to run in a loop. Logs one line per corrective act.
set -u
PKG=com.vocino.embercharm
KIOSK=com.vocino.emberportal

log() { echo "portal-watchdog: $*"; }

# Daemon owns the call; systemd owns the daemon. An explicit stop (or a
# start failure) defeats Restart=always, so the watchdog starts it back —
# via the NOPASSWD grant in /etc/sudoers.d/portal-lucy (start/restart/stop
# lucyd.service only), not a blanket privilege.
if ! systemctl is-active --quiet lucyd.service; then
    log "lucyd down; starting"
    sudo -n systemctl start lucyd.service 2>/dev/null || log "lucyd start refused; needs the sudoers grant"
fi

# Portal reachable?
SERIAL=$(adb devices 2>/dev/null | awk '$2=="device"{print $1; exit}')
if [ -z "${SERIAL:-}" ]; then
    exit 0  # Portal unplugged/rebooting; next tick retries.
fi

# adb reverse dies with the Portal's adbd; re-assert it.
if ! adb -s "$SERIAL" reverse --list 2>/dev/null | grep -q "tcp:18700"; then
    log "re-asserting adb reverse tcp:18700"
    adb -s "$SERIAL" reverse tcp:18700 tcp:18700 >/dev/null 2>&1 || true
fi

# Preferred HOME (cleared by installs; cheap to re-assert when wrong).
HOME_PKG=$(adb -s "$SERIAL" shell cmd package resolve-activity --brief \
    -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null \
    | tail -1 | cut -d/ -f1)
if [ "$HOME_PKG" != "$PKG" ]; then
    log "HOME was '$HOME_PKG'; setting $PKG"
    adb -s "$SERIAL" shell cmd package set-home-activity \
        $PKG/.MainActivity >/dev/null 2>&1 || true
fi

# Foreground: charm or nobody wins. The kiosk is parked, not deleted;
# force-stop frees the mic and the foreground (its data is untouched).
FOCUS=$(adb -s "$SERIAL" shell dumpsys window windows 2>/dev/null \
    | grep mCurrentFocus | head -1)
case "$FOCUS" in
    *"$PKG"*) : ;;  # Lucy is up. Done.
    *"$KIOSK"*)
        log "kiosk in foreground; parking it and raising Lucy"
        adb -s "$SERIAL" shell am force-stop $KIOSK >/dev/null 2>&1 || true
        adb -s "$SERIAL" shell am start -n $PKG/.MainActivity >/dev/null 2>&1 || true
        ;;
    *ResolverActivity*|*"No Activity"*)
        log "no HOME in foreground; raising Lucy"
        adb -s "$SERIAL" shell am start -a android.intent.action.MAIN \
            -c android.intent.category.HOME >/dev/null 2>&1 || true
        ;;
esac
exit 0
