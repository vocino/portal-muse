#!/bin/sh
# One-command control for the whole Portal Lucy experience.
#   portal-lucy.sh start|stop|restart|status
set -u
REPO=/home/zeta/Code/portal-muse

case "${1:-status}" in
    start)
        sudo systemctl start lucyd.service
        systemctl --user start portal-watchdog.service 2>/dev/null \
            || (cd "$REPO" && sh tools/portal-watchdog.sh)
        adb shell am start -n com.vocino.embercharm/.MainActivity >/dev/null 2>&1 || true
        echo "Lucy started (daemon + watchdog + Portal app)."
        ;;
    stop)
        systemctl --user stop portal-watchdog.service 2>/dev/null || true
        sudo systemctl stop lucyd.service
        echo "Lucy stopped (daemon + watchdog). Portal app idles offline and relinks on start."
        ;;
    restart)
        "$0" stop
        "$0" start
        ;;
    status)
        echo "lucyd:    $(systemctl is-active lucyd.service 2>/dev/null || echo unknown)"
        echo "watchdog: $(systemctl --user is-active portal-watchdog.service 2>/dev/null || echo 'not a user service (run portal-watchdog.sh by hand)')"
        adb devices 2>/dev/null | awk '$2=="device"{print "portal:   " $1 " attached"}'
        adb shell "dumpsys window windows | grep mCurrentFocus" 2>/dev/null | head -1 || true
        ;;
    *)
        echo "usage: $0 start|stop|restart|status" >&2
        exit 2
        ;;
esac
