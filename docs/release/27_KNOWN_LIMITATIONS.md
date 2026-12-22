# 27 — Known limitations (verified, not hidden)

1. **HyperOS Clear all stops the blocker.** Evidence: adb exit-info `OneKeyClean`/`SwipeUpClean`, dumpsys "Crashed services". Android does not rebind; only the user can re-enable. Mitigation: detection on next process start, notification, parent report, lock-in-Recents guidance (`website/support/`).
2. **Full-screen reminders** appear full screen only on the lock screen / idle display and only with user permission (Android 14+). While another app is in use Android shows a heads-up; tapping it opens the reminder screen.
3. **Wi-Fi Direct and BLE transports are not implemented** (enum values only). Nearby = LAN/hotspot and Bluetooth Classic.
4. **Uninstall protection is not absolute** (08).
5. **Remote acknowledgement** depends on the child phone being online; the parent sees "Latest change not yet applied" until then.
6. **Usage after process death** is reconstructed from Usage Access events only if granted; otherwise that window is not charged.
7. **Battery** has not been measured with profiling tools in this release (16).
8. **Local Network permission** (Play, effective 2027-08-25) will affect Nearby LAN mode; not yet adapted.
9. Firestore TTL is not configured; 7-day history trimming happens on the child's next push.
