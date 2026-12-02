# MinuteMine Brand Guidelines

**Brand Philosophy:** *Every minute belongs to you. Scale your life, minute by minute.*  
**Campaign Tagline:** *Less scrolling. More living.*

---

## 1. Official Brand Mark (Time-Prism "M")
- **Concept:** A faceted geometric **"M"** formed by two ascending pillars and a central precision minute-prism wedge pointing upward and forward.
- **Meaning:** Combines the initial **M** (*MinuteMine*), the value of a cut **prism/mine**, and forward **time momentum**.
- **Rules:**
  - Icon-only launcher artwork (no text inside the launcher icon).
  - Always maintain clear space around the symbol (adaptive icon safe zone: `66dp` within `108dp` canvas).
  - Never stretch, skew, add drop shadows, or recolor outside the approved palette.

---

## 2. Color System (Material 3 DayNight)

### Light Mode
| Token | Hex | Usage |
| :--- | :--- | :--- |
| `mm_orange` | `#F58220` | Primary brand accent, primary buttons, brand mark |
| `mm_orange_dark` | `#C95B00` | Accessible orange text/links on light backgrounds |
| `mm_orange_container` | `#FFF2E6` | Subtle tonal button & pill backgrounds |
| `sg_background` | `#FAFAF8` | Window canvas |
| `sg_surface` | `#FFFFFF` | Cards, bottom sheets, dialogs |
| `sg_text_primary` | `#1C1B1F` | Primary headings and body |
| `sg_text_secondary` | `#5F6368` | Supporting text |
| `sg_border` | `#E5E5E0` | 1dp hairline dividers and outlined card strokes |

### Dark Mode
| Token | Hex | Usage |
| :--- | :--- | :--- |
| `mm_orange` | `#FF9638` | Accessible primary orange on dark surfaces |
| `mm_orange_dark` | `#FFAD61` | Secondary orange text/links |
| `mm_orange_container` | `#3B230E` | Subtle tonal container |
| `sg_background` | `#121214` | Deep neutral charcoal canvas |
| `sg_surface` | `#1C1C20` | Elevated dark surfaces |
| `sg_text_primary` | `#F2F2F5` | Primary off-white text |
| `sg_text_secondary` | `#A0A4AD` | Muted supporting text |
| `sg_border` | `#2E2E35` | Subtle dark dividers |

### Semantic Status Colors
- **Active / Connected / Success:** `#1E7E52` (Light) / `#34D399` (Dark)
- **Attention / Degraded:** `#B45309` (Light) / `#FBBF24` (Dark)
- **Error / Destructive:** `#C73E36` (Light) / `#F87171` (Dark)

---

## 3. Typography & Layout Principles
- **Font Family:** Native Android Roboto (`sans-serif`, `sans-serif-medium`).
- **Spacing:** `4dp` / `8dp` grid; minimum `48dp` interactive touch targets.
- **Restraint:** Prefer native lists, hairline dividers, and `1dp` outlined `12dp` cards over stacked shadows, gradients, or decorative illustrations.
