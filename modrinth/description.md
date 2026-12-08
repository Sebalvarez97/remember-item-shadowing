**Item shadowing, remembered and made safe. Endless rockets for your elytra, fed straight from your base.**

RememberItemShadowing links your **offhand** or a **hotbar slot** to the first slot of a **chest or barrel**.
Both hold the very same item stack: whatever a hopper puts into that chest shows up in your hand,
and every rocket you use is taken from the chest. It works from anywhere, as long as the chest's
chunk is loaded.

![Links menu](menu-links.png)

## Features

- **Offhand and hotbar 1–9**: several links at once, each with its own chest.
- **Any stackable item** you allow: rockets by default, building blocks, food…
- **In-game menu** (K key or Mod Menu) to link, enable, disable and unlink, and to manage the allowed items.
- **No duplication.** Clicking the slot, breaking the chest, dying, the creative inventory, number-key
  swaps… every way the two sides could diverge cuts the link so the items end up on one side only.
- **Survives restarts and unloaded chunks.** If the chest's chunk unloads, your slot keeps what it
  has; when it loads again the link reconnects without duplicating.
- **Server-friendly**: only operators can change the allowed items list. Players without the mod
  on their client can still use the commands.

## How to use it

1. Build a station: supply chest → hopper → **mirror chest**. Fill slots 2–27 of the mirror chest
   with junk so the hopper only uses slot 1.
2. Look at the mirror chest and press **K** → *Link to targeted chest* on the slot you want
   (or `/ris link <offhand|1-9>`).
3. Keep the chest's chunk loaded (`/forceload add ~ ~` or a chunk loader) and fly.

![Allowed items](menu-items.png)

## Commands

`/ris` is short for `/rememberitemshadowing`.

`/ris link | on | off | unlink | status | items` (see the [source repository](https://github.com/Sebalvarez97/remember-item-shadowing) for details).
`/ris items add|addhand|remove` and `/ris reload` are operator-only.

## Notes

- Requires **Fabric API**. **Mod Menu** is optional.
- Install it on the server; clients need it only for the menu.
- This is inspired by the *item shadowing* technique (Carpet, AntiShadowPatch) but shares no code
  with them and does **not** duplicate items: it only moves them.
- Formerly *Rocket Link* / *ItemShadows*: old configs and saved links migrate automatically.
