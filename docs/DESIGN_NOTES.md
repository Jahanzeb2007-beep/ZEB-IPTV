# Zeb IPTV design notes (v1.2)

Source of the look:
- shadcn/ui (React + Tailwind): dark "zinc" tokens - background #09090B, border/muted #27272A,
  muted text #A1A1AA, foreground #FAFAFA, rounded corners.
- Open WebUI (Svelte): neutral dark surfaces, soft borders, rounded search field.

Why not copy the code: both projects are web apps (React / Svelte). An Android app written in Kotlin/XML cannot
use them directly, and a WebView would cost far too much RAM for 3 GB phones. Only the design language was taken
and rebuilt natively.

Where things live:
- Colours: app/src/main/res/values/nazara_colors.xml (nz_* = neutrals, nazara_primary = brand red)
- Theme: values/nazara_themes.xml (Theme.Nazara, forced dark)
- Chips: layout/item_chip.xml + res/color/nz_chip_*.xml
- Channel card: layout/item_channel.xml + drawable/bg_card.xml
- Movie posters: layout/item_poster.xml + live/PosterAdapter.kt
