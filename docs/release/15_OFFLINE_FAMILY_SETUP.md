# 15 — Nearby (offline) Family

Transports implemented: **LAN/Wi-Fi** (mDNS `NsdManager` + TCP; works on a phone hotspot without internet) and **Bluetooth Classic** (RFCOMM). Wi-Fi Direct and BLE: **not implemented**.

Pairing: in person, shared secret from pairing → HKDF session keys → AES-256-GCM, per-direction counters (replay protection). Policy uses the same `PolicySnapshot` → `PolicyApplier` path as Remote (version gate, idempotent, durable). Disconnected: the child enforces the last applied policy; parent changes stay pending until delivery.

Setup: both phones on the same Wi-Fi (or child joins parent's hotspot) → Family > Nearby on both → follow pairing → keep both apps installed. For Bluetooth, pair the phones in Android Bluetooth settings first.

Device validation of every transport: **NOT TESTED** in this cycle (requires two authorised devices).
