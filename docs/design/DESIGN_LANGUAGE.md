# SQLab design language

A calm, precise look for tools people study and work in: **deep green ink on warm paper, with one amber accent**.
It is Material 3 underneath, so every standard Compose component picks it up. The code is in
[`LabTheme.kt`](LabTheme.kt): copy it into another app, change the package, wrap the UI in `LabTheme { … }`.

## Principles

1. **Content first.** Surfaces are quiet: paper and near-black, no gradients, no heavy shadows. Color marks
   meaning (an action, a key, an error), not decoration.
2. **One accent.** Amber appears only on the thing to do next (Run, the current match, a warning). If two things
   are amber on a screen, one of them shouldn't be.
3. **Monospace for what the user typed.** Names, code, identifiers and values use the monospace family; everything
   else uses the system sans-serif.
4. **Help that gets out of the way.** Tips are small, tinted with the tertiary indigo, and close for good.
5. **Same meaning in light and dark.** Every role has a light and a dark value; never hard-code a color in a screen.

## Color

### Core roles

| Role | Light | Dark | Use for |
|---|---|---|---|
| `primary` | `#1C5B4C` | `#9FD5C3` | Selected tab, icons in rows, links, focus |
| `onPrimary` | `#FFFFFF` | `#123B32` | Text on primary |
| `primaryContainer` | `#CDE9DF` | `#1C5B4C` | Selected chip, tonal buttons |
| `secondary` (accent) | `#9A5B00` | `#F2A541` | The main action (Run), warnings, highlights |
| `secondaryContainer` | `#FFE2BC` | `#5C3B00` | Background of an accent banner |
| `tertiary` | `#5A5F99` | `#BEC2FF` | Tips, hints, secondary information |
| `background` / `surface` | `#F6F4EE` (paper) | `#101614` (night) | Screens |
| `onSurface` | `#1B2421` (ink) | `#E1E5E1` | Body text |
| `onSurfaceVariant` | `#434A46` | `#B9C2BC` | Secondary text |
| `outline` | `#737A75` | `#85908A` | Captions, section labels, borders that must be seen |
| `outlineVariant` | `#C6CCC6` | `#3B4540` | Dividers, quiet borders |
| `error` | `#B3261E` | `#FFB4AB` | Errors only |

Surface containers (light → dark): `surfaceContainerLow` `#F2F2EC` / `#141B18` for rows,
`surfaceContainer` `#EDEEE7` / `#172019` for panels, `surfaceContainerHigh` `#E6E8E1` / `#1E2823` for headers
(a table's header row, a toolbar).

### Status (`LabTheme.status`)

| Role | Light | Dark |
|---|---|---|
| success | `#2E7D32` | `#81C995` |
| warning | `#9A5B00` | `#F2B33D` |
| tip background | indigo at 10 % | indigo at 10 % |

### Code (`LabTheme.code`)

For editors, logs and snippets. The background is white / `#0C110F`, a step brighter or darker than the screen.

| Token | Light | Dark |
|---|---|---|
| keyword | `#17695A` | `#7FD1B9` |
| type | `#2F62A8` | `#8DB7FF` |
| function | `#9C3D74` | `#F2A0C8` |
| string | `#B0501A` | `#E8B278` |
| number | `#6B47B8` | `#C0A9FF` |
| comment | `#8A918C` | `#6E7A73` |
| variable / bind | `#A06A00` | `#F2C46E` |
| current line | green at 5 % | white at 6 % |
| search match | amber at 33 % | amber at 33 % |
| error line / mark | `#D93025` at 13 % / solid | `#FF5A4F` at 20 % / `#FF6B5E` |

### Categorical (`LabTheme.chart`)

Four hues that stay distinct in both themes, for diagrams and charts. In SQLab's MCD:
**green** = entities (filled header, dark text on it), **orange** = associations (orange outline on `orangeFill`),
**blue** = counts and labels (outlined pills), **purple** = special nodes (filled circle, white letter).

| | Light | Dark |
|---|---|---|
| green / onGreen | `#2E8B3E` / white | `#89D185` / `#14261A` |
| orange / fill | `#C06A00` / `#FFF0DC` | `#D18616` / `#3A2A12` |
| blue | `#1667D9` | `#5AA9FF` |
| purple | `#8A4FBF` | `#B180D7` |

Each category is also told apart by **shape** (card, oval, pill, circle), so the meaning survives color blindness.

## Type

Material 3's scale with the system sans-serif, plus:

- **Titles are SemiBold** (`titleLarge`, `titleMedium`, `titleSmall`).
- **`labelSmall`** has 0.6 sp letter spacing.
- **Section labels**: 12 sp, SemiBold, UPPERCASE, 1 sp letter spacing, `outline` color (`SectionLabel`).
- **Monospace** (`LabMono`) for code and identifiers: 13 sp in grids and editors, line height 1.5× (`labCodeStyle`).
  Row titles that are names (a table, a file) are 15 sp SemiBold monospace.
- Body text 14 sp; captions and subtitles 12 sp in `outline`.

## Shape

| Token | Radius | Use |
|---|---|---|
| `extraSmall` | 4 dp | Tags, code chips |
| `small` | 8 dp | Small boxes, legend, grid cells |
| `medium` | 12 dp | List rows, cards |
| `large` | 16 dp | Sheets, dialogs content |
| `extraLarge` | 28 dp | Bottom sheet top corners |
| `PillShape` | 50 % | Status pills, association ovals, chips |

Tips use 10 dp.

## Spacing

A 4 dp grid: `xxs` 2 · `xs` 4 · `s` 8 · `m` 12 · `l` 16 · `xl` 24 · `xxl` 32.

- Screen gutter: **16 dp** left and right.
- List rows: **14 dp × 12 dp** padding, **6–8 dp** between rows, no dividers.
- Icon to text: 10 dp in rows, 8 dp in compact places.
- Touch targets: at least 48 dp (icon buttons in dense bars may be 36 dp if spaced).

## Components

| Component | Spec |
|---|---|
| **LabRow** | `surfaceContainerLow`, 12 dp corners, 20 dp icon in `primary` (or `error`), monospace title, 12 sp subtitle |
| **SectionLabel** | See Type; sits 12 dp above its group |
| **TipCard** | Indigo 10 % background, 10 dp corners, 16 dp info icon, 13 sp text, ✕ that hides it for good; expands and fades in over 200 ms |
| **StatusPill** | Pill shape, color at 14 % behind the same color text, 12 sp SemiBold |
| **Main action** | `FilledTonalButton` (the one action), `OutlinedButton` for its alternative, text buttons for the rest |
| **Navigation** | Bottom `NavigationBar` on phones; `NavigationRail` in landscape and on tablets, on the side away from the camera |
| **Sheets** | `ModalBottomSheet` for details (a source, a row editor), not new screens |
| **Results grid** | Header row `surfaceContainerHigh`, 13 sp monospace cells, numbers right-aligned, NULL shown as a muted "(null)" |
| **Empty states** | One sentence in `outline`, centred, with the action that fills the screen |

## Motion

Short and functional: **200 ms** for things appearing (expand + fade), **150–220 ms** for leaving. No bounces.
A running task shows a slim strip for at least half a second, so even an instant one is seen to happen.

## Icons

Material Symbols, **Filled** style, 20 dp in rows and 16 dp inline. Icons go with a label unless the meaning is
universal (close, search, more).

## Dark mode

Follow the system by default; offer Light / Dark / System in settings. Dark is not inverted light: surfaces are
green-tinted near-black, primary turns to mint `#9FD5C3`, the accent to a brighter amber. Dynamic (wallpaper)
color is off on purpose, so the brand stays recognisable.

## Language

Plain, short, second person, like SQLab's hints: say what happened and what to do next ("There's no table called
CLIENT. Create it first."). Sentence case for buttons and titles. Errors keep the system's own code (for example
`ORA-00942`) with a plain explanation under it.

## Using it in another app

```kotlin
setContent {
    LabTheme {                    // or LabTheme(darkTheme = userPrefersDark)
        Scaffold { padding ->
            Column(Modifier.padding(padding).padding(horizontal = LabSpace.l)) {
                SectionLabel("Projects")
                LabRow(Icons.Filled.Folder, "inventory.db", "4 tables") { /* open */ }
                TipCard("Long-press a project to rename it.", visible = showTip, onClose = { showTip = false })
                Text("SELECT * FROM t;", style = labCodeStyle(color = LabTheme.code.keyword))
            }
        }
    }
}
```

`Icons.Filled.Folder` needs `material-icons-extended`. `LabTheme.kt` itself only uses icons from the core set.
