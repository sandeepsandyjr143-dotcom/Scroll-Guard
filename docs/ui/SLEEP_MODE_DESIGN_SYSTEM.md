# Sleep Mode Design System

Visual benchmark: approved 3-screen Sleep Mode design (Configuration, Active Blocker, Good Morning Report).

## Dark Theme Tokens (`res/values-night/colors.xml`)
| Token | Hex | Usage |
|---|---|---|
| `sg_background` / `sleep_bg` | `#14171B` | Primary canvas & opaque blocker background |
| `sg_background_secondary` / `sleep_bg_secondary` | `#191D22` | Subtle inset surfaces & stepper background |
| `sg_surface` / `sleep_surface` | `#20242A` | Cards |
| `sg_surface_elevated` / `sleep_surface_elevated` | `#272C33` | Elevated surfaces |
| `sg_border` / `sleep_border` | `#343A43` | 1dp hairline card strokes & dividers |
| `mm_orange` / `sleep_accent` | `#FF8A20` | Primary accent, active toggles, primary buttons, progress arcs |
| `mm_orange_secondary` / `sleep_accent_soft` | `#FFA348` | Subtle warm highlights |
| `sg_text_primary` / `sleep_text_primary` | `#F7F6F3` | Primary headlines & values |
| `sg_text_secondary` / `sleep_text_secondary` | `#BDC1C8` | Subtitles & labels |
| `sg_text_muted` / `sleep_text_muted` | `#959BA4` | Captions & footer copy |
| `mm_on_orange` | `#14171B` | High-contrast dark text on orange buttons & selected weekday pills |

## Light Theme Tokens (`res/values/colors.xml`)
| Token | Hex | Usage |
|---|---|---|
| `sg_background` | `#F7F8FA` | Primary light canvas |
| `sg_surface` | `#FFFFFF` | Cards |
| `sg_background_secondary` | `#F0F2F5` | Inset / stepper surfaces |
| `sg_text_primary` | `#171A20` | Primary text |
| `sg_text_secondary` | `#606773` | Secondary text |
| `mm_orange` | `#F47A16` | Primary brand accent |
| `mm_orange_container` | `#FFF0E2` | Soft orange highlight surface |
| `sg_border` | `#E3E6EB` | 1dp hairline border |

## Original Offline Artwork (`res/drawable-nodpi/`)
All 4 illustrations share identical Catmull-Rom alpine ridge geometry, pine clusters, and right-hillside cabin placement, rendered with 2× supersampling to compact WebP:
- `sleep_art_night.webp` (`1200×420`, **10.3 KB**) — Sleep Mode main screen banner.
- `sleep_art_night_hero.webp` (`1200×760`, **14.3 KB**) — Active Sleep blocker hero (fades into `#14171B`).
- `sleep_art_night_exhausted.webp` (`1200×720`, **9.2 KB**) — Darker crescent-moon, dimmed-cabin exhausted screen.
- `sleep_art_sunrise.webp` (`1200×420`, **16.7 KB**) — Matching peach/lavender/gold sunrise Good Morning Report banner.
- **Total asset footprint:** ~50.5 KB (zero network calls, zero Lottie overhead).
