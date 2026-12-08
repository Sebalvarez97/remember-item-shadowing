# RememberItemShadowing

> [Español](README.es.md)

A Fabric mod for **Minecraft Java 26.3**: *item shadowing*, remembered and made safe.

Link your **offhand** or a **hotbar slot (1–9)** to the **first slot of a chest or barrel**.
Both slots then hold the **very same `ItemStack` instance**: when a hopper fills the chest it
grows that stack, and when you use the item it shrinks the same stack. Whatever enters your base
shows up in your slot, from anywhere, as long as the chest's chunk is loaded.

```
 offhand ──────────┐
                   ├──► [ ItemStack: 64 rockets ]  ◄── the hopper grows it here
 mirror chest (1) ─┘
```

Typical use: an elytra flight with endless firework rockets, fed by a rocket farm at home.
You can have **several links at once** (e.g. rockets in the offhand and building blocks in hotbar 9),
each with its own mirror chest and hopper.

**It never creates items.** It only moves them. If the chest isn't loaded, your slot keeps what
it has and nothing more. Every way the two sides can diverge (clicking the slot, breaking the
chest, dying, the creative inventory, number-key swaps…) cuts the link so items end up on one
side only.

## Requirements

| | Version |
|---|---|
| Minecraft | 26.3 |
| Fabric Loader | ≥ 0.20.1 |
| Fabric API | any for 26.3 |
| Java | 25 |
| Mod Menu | optional (*Configure* button) |

Install it on the **server** (or in singleplayer). Clients need it only for the **K menu**:
without it, players can still use the commands and see messages in English.

## Usage

### The station

```
Y+2  SUPPLY CHEST      ← your rocket farm output
Y+1  HOPPER ↓          ← pointing into the chest below
Y    MIRROR CHEST      ← slot 1 is linked; fill slots 2–27 with junk so the hopper only uses slot 1
```

The mirror chest's chunk must be loaded (and ticking, for the hopper) for the link to be
**ACTIVE**. Use `/forceload add ~ ~` or a chunk loader if you want it to work from anywhere.

### Menu (K key, or Mod Menu → RememberItemShadowing → Configure)

- **Links**: one row per slot with its state and item count.
  *Link to targeted chest*, *Disable* / *Enable* (works from far away: it connects when the
  chest's chunk loads) and *Unlink* (forgets the chest).
- **Allowed items**: the list of items that can be linked. Operators can add the item in their
  main hand or remove items.

The menu doesn't pause the game, so you can watch the counts go up.

### Commands

| Command | What it does |
|---|---|
| `/ris` looking at a chest | Links your offhand to that chest (`/rememberitemshadowing` also works) |
| `/ris link <offhand\|1-9>` looking at a chest | Links that slot to that chest |
| Shift + right-click a chest with an empty main hand and an allowed item in the offhand | Links your offhand |
| `/ris off [<offhand\|1-9>\|all]` | Disables (no argument: all). Items stay with you; the chest is remembered |
| `/ris on <offhand\|1-9>` | Enables it again with the remembered chest |
| `/ris unlink <offhand\|1-9>` | Disables and forgets the chest |
| `/ris status` | Lists your links: chest, state and count |
| `/ris items` | Lists the allowed items |
| `/ris items add <item>` / `addhand` / `remove <item>` | Edits the allowed list. **Operators only** (or the owner of a singleplayer world) |
| `/ris reload` | Reloads `config/ris.json`. **Operators only** |

Rules: one link per slot, **one chest per link**, only stackable items. When linking, if your
slot and the chest hold the same item they merge into one stack; anything over 64 goes to the
rest of the chest or your inventory (never lost).

### Config

`config/ris.json` (created automatically; the menu and commands edit it):

```json
{ "whitelist": ["minecraft:firework_rocket"] }
```

## How it works

A link has three states:

- **ACTIVE**: you're online and the chest's chunk is loaded. Your slot and the chest are the same object.
- **SUSPENDED**: one of the two is missing. Each side has its own object; the chest keeps a
  *shadow* copy and the mod records how many items are shadow (`snapshot`) in
  `data/ris/links.dat`.
- **DISABLED**: no link, but the chest is remembered.

When both sides are back it **relinks**: your slot wins, the chest's shadow is discarded, and only
items that really entered the chest meanwhile are added: `extra = chest − min(chest, snapshot)`.
The worst case after a crash loses items; it never duplicates them.

There's no data component on the stack: it would stop hoppers from merging into it.

## Credits

Inspired by the *item shadowing* technique known from Carpet and AntiShadowPatch. RememberItemShadowing
uses no code from either: it's an independent, narrower implementation that doesn't duplicate items.

Formerly called **Rocket Link** and **ItemShadows**: `/rocketlink` and `/itemshadows` still work, and old configs and saved links are
migrated automatically.

## Building and tests

Needs JDK 25.

```
./gradlew build
./gradlew runClientGameTest
```

`runClientGameTest` starts the real game and runs 16 singleplayer steps (link, hopper → hand,
consumption, save/reload, chunk unload, relink from far away, breaking the chest, dying,
two links, number-key swaps, the menu…) plus 4 on a dedicated server (network sync, operator-only
list). After every step it checks that your slot and the chest are the same object and that the
**total count of each item in the world** is what it should be. The test server accepts the
Minecraft EULA (`eula = true` in `build.gradle`).

## License

MIT
