# Cómo publicar RememberItemShadowing en Modrinth

Todo lo de esta carpeta está listo para copiar. La cuenta y la subida las hacés vos.

## 1. Código en GitHub

Listo: https://github.com/Sebalvarez97/remember-item-shadowing (rama `master`, tag `v1.0`).
El mod ya tiene los links al repo y a los issues en `fabric.mod.json`.

## 2. Crear el proyecto en Modrinth

En modrinth.com → *Create a project*:

| Campo | Valor |
|---|---|
| Name | RememberItemShadowing |
| URL / slug | `rememberitemshadowing` (libre al 2026-12-08; `remember-item-shadowing` también) |
| Summary | Item shadowing, remembered and made safe: link your offhand or hotbar to a chest and hoppers fill your hand. |
| Project type | Mod |
| Visibility | Empezá en *Draft* hasta revisar todo |

Después, en el proyecto:

- **Icon**: `modrinth/icon.png`
- **Description**: el contenido de `modrinth/description.md`. Las imágenes (`menu-links.png`,
  `menu-items.png`) subilas a la *Gallery* y reemplazá los links del texto por las URLs que te da
  Modrinth.
- **Categories**: Utility, Transportation (o Storage), Technology.
- **Environment**: Client *optional*, Server *required*.
- **License**: MIT.
- **Source code**: https://github.com/Sebalvarez97/remember-item-shadowing
- **Issues**: https://github.com/Sebalvarez97/remember-item-shadowing/issues

## 3. Subir la versión

*Versions → Create a version*:

| Campo | Valor |
|---|---|
| Archivo | `releases/remember-item-shadowing-2.2.0.jar` |
| Version number | 2.2.0 |
| Version title | RememberItemShadowing 2.2.0 |
| Channel | Release (o Beta si querés prudencia) |
| Loaders | Fabric |
| Game versions | 26.3 |
| Dependencies | Fabric API (*required*), Mod Menu (*optional*) |

Changelog sugerido:

```
First public release.
- Link your offhand or hotbar slots 1–9 to chests (several links at once).
- In-game menu (K) and Mod Menu integration.
- Operator-only allowed items list on servers.
- English and Spanish translations.
```

## 4. Antes de pasar de Draft a público

- El nombre y los slugs `rememberitemshadowing` / `remember-item-shadowing` estaban libres al
  2026-12-08; si alguien los toma antes, elegí el otro.
- Buscando "item shadowing" en Modrinth salen Carpet Shadow Legacy y Hex Shadowing: el resumen y
  la descripción mencionan "item shadowing" para aparecer en esa búsqueda.
- Modrinth revisa cada proyecto nuevo a mano; puede tardar unos días.
