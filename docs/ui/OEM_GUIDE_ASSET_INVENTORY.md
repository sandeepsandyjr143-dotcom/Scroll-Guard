# OEM Guide & Visual Asset Inventory

Branch: `feature/mm-ui-final-20261228` (base `278201c`).

## Verified Manufacturer Screenshots (`app/src/main/assets/guides/`)
| Family | Asset Files | Source Status |
|---|---|---|
| Xiaomi / Redmi / POCO (HyperOS / MIUI) | `guides/poco/poco_01_accessibility.webp`, `poco_02_downloaded_apps.webp`, `poco_03_service_off.webp`, `poco_04_system_warning.webp` | Preserved (owner-verified screenshots) |
| OnePlus (OxygenOS) | `guides/oneplus/07_oneplus_accessibility.jpeg`, `09_oneplus_service_off.jpeg`, `10_oneplus_system_warning.jpeg`, `11_oneplus_downloaded_apps.jpeg`, `13_oneplus_service_on.jpeg` | Preserved (owner-verified screenshots) |
| Motorola | `guides/moto/01_moto_accessibility_off.jpeg`, `02_moto_restricted_setting.jpeg`, `03_moto_service_off.jpeg`, `04_moto_service_on.jpeg`, `05_moto_accessibility_on.jpeg` | Preserved (owner-verified screenshots) |
| Samsung / OPPO / Realme / Pixel / Vivo / iQOO / Other | Textual walkthrough via `DeviceGuideCatalog.stepsFor()` & checklist via `DeviceGuideCatalog.reliabilitySteps()` | Honest textual guidance (no fabricated system screenshots) |

## Original Sleep Mode Artwork (`app/src/main/res/drawable-nodpi/`)
| Asset | Resolution | Size | Screen |
|---|---|---|---|
| `sleep_art_night.webp` | 1200×420 | 10.3 KB | Sleep Mode configuration |
| `sleep_art_night_hero.webp` | 1200×760 | 14.3 KB | Active Sleep blocker |
| `sleep_art_night_exhausted.webp` | 1200×720 | 9.2 KB | Free time exhausted blocker |
| `sleep_art_sunrise.webp` | 1200×420 | 16.7 KB | Good morning report |

## Brand Marks
- Official shield-hourglass vector `ic_minutemine_mark.xml` preserved across toolbar, blocker, final trust screen, and About dialog.
