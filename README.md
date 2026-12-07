# Rocket Link

Mod Fabric para **Minecraft Java 26.3** (camino B del proyecto "Cohetes inalámbricos").

Linkea la **mano secundaria** con el **primer slot de un cofre o barril**: los dos slots
apuntan a la **misma instancia de `ItemStack`**. La tolva que llena el cofre hace `grow()`
sobre ese objeto, y usar un cohete hace `shrink()` sobre el mismo objeto. Lo que entra en la
base aparece en tu mano, sin ocupar inventario.

```
 mano secundaria ──┐
                   ├──► [ ItemStack: 64 cohetes ]  ◄── la tolva hace grow() acá
 cofre espejo (1) ─┘
```

No crea ítems: solo los transporta. Si la base no está cargada, la mano conserva lo que tiene
y nada más.

## Requisitos

| | Versión |
|---|---|
| Minecraft | 26.3 |
| Fabric Loader | ≥ 0.20.1 |
| Fabric API | cualquiera para 26.3 (compilado contra `0.169.0+26.3`) |
| Java | 25 |

## Instalar

1. `./gradlew build`
2. Copiá `build/libs/rocket-link-1.0.0.jar` a `.minecraft/mods/`.
3. **Probalo primero en una copia del mundo.**

## Uso

| Acción | Qué hace |
|---|---|
| `/rocketlink` mirando un cofre | Linkea la mano secundaria ⇄ slot 1 de ese cofre |
| Shift + clic derecho a un cofre, con la mano principal vacía y cohetes en la secundaria | Lo mismo |
| `/rocketlink off` | Corta el link. Los ítems quedan en tu mano; el slot del cofre queda vacío |
| `/rocketlink status` | Muestra el cofre, el estado (ACTIVO / SUSPENDIDO) y cuántos ítems tenés |
| `/rocketlink reload` | Relee `config/rocketlink.json` |

Al linkear, si la mano y el slot del cofre tienen el mismo ítem, se juntan en un solo stack
(si entran en 64). Si tienen ítems distintos, o algo fuera de la whitelist, no se linkea.

Un link por jugador: linkear otro cofre corta el anterior.

### Config

`config/rocketlink.json` (se crea solo):

```json
{ "whitelist": ["minecraft:firework_rocket"] }
```

## La estación en el mundo

```
Y+2  COFRE DE PROVISIÓN   ← cohetes
Y+1  TOLVA ↓              ← apuntando al cofre de abajo
Y    COFRE ESPEJO         ← slot 1 linkeado; slots 2–27 con relleno (para que la tolva solo use el 1)
```

El chunk del cofre espejo tiene que estar cargado para que el link esté ACTIVO (cargador de chunks).

## Cómo funciona

Un link tiene dos estados:

- **ACTIVO**: estás online y el chunk del cofre está cargado. Mano y cofre son el mismo objeto.
- **SUSPENDIDO**: falta una de las dos cosas. Cada lado tiene su propio objeto. El cofre se
  queda con una *sombra* (copia) de lo que tenías, y el mod anota cuántos ítems son sombra
  (`snapshot`) en `data/rocketlink_links.dat` del mundo.

Al volver a estar las dos cosas, se **re-vincula**: la mano manda, la sombra del cofre se
descarta, y solo se suman los ítems *reales* que hayan entrado al cofre mientras tanto
(`cantidad del cofre − snapshot`). Así nunca se duplica, aunque el juego guarde la mano y el
cofre por separado.

Detalles que sostienen eso:

- Mientras el link está activo, el chunk del cofre se marca "sin guardar" en cada tick. Así,
  cuando el juego guarda o descarga ese chunk, escribe la cantidad del momento, que es la misma
  que se anota como `snapshot`.
- Al desconectarte (o al cerrar el mundo), el cofre recibe una copia independiente para que la
  tolva no siga tocando tu stack.

### Casos borde (decisiones)

| Caso | Qué pasa |
|---|---|
| El stack llega a 0 | **El link sobrevive.** Cuando la tolva vuelve a meter cohetes en el slot vacío, la mano adopta ese stack nuevo |
| Chunk del cofre descargado | Link SUSPENDIDO. Seguís usando lo que tenés en la mano; al volver se re-vincula sin dupe |
| Guardar y salir / recargar | Se re-vincula solo al entrar (cuando el chunk del cofre carga) |
| `/rocketlink off` | Los ítems quedan en la mano; el slot del cofre queda vacío |
| Morir | Si el link está activo, los cohetes **vuelven al cofre** (no caen al piso). Si estaba suspendido, se caen con el resto del inventario. El link se corta |
| Romper el cofre | Se corta antes de que el cofre suelte su contenido: los cohetes quedan en tu mano, no caen al piso |
| Clic en la mano secundaria en el inventario (o tecla F sobre un slot) | Se corta; los ítems quedan con vos y el slot del cofre queda vacío |
| Clic en el slot linkeado del cofre | Se corta; los ítems quedan en el cofre y la mano queda vacía |
| Tecla F (intercambiar manos) fuera del inventario | Se corta; los ítems quedan con vos |
| Inventario de creativo | Cualquier cambio desde el inventario de creativo corta el link y vacía el slot del cofre (el cliente manda copias de los stacks; así no se duplica) |
| Alguien reemplaza el slot del cofre (comando, otro mod) | Se corta; cada lado conserva su propio stack |
| Al re-vincular, el cofre tiene otro ítem en el slot 1 | Se corta; no se toca ese ítem |

### Desvío del brief: sin data component en el stack

El brief pedía guardar un `link_id` como data component en el stack. **No lo hice** porque
cualquier componente extra hace que el stack deje de ser "igual" a los cohetes normales:
la tolva no podría hacer `grow()` sobre él (vanilla solo junta stacks con los mismos
componentes) y el link dejaría de recibir cohetes. Además, si un día sacás el mod, los
cohetes quedarían con un componente desconocido.

La persistencia vive entera en `SavedData` (jugador ↔ dimensión + pos + slot + snapshot).

## Compilar

Necesita JDK 25 (`winget install EclipseAdoptium.Temurin.25.JDK`).

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-25.0.5.10002-hotspot"
./gradlew build
```

## Pruebas automáticas

```powershell
./gradlew runClientGameTest
```

Abre el juego real, crea un mundo de prueba en `build/run/clientGameTest` (no toca tus
saves) y recorre: linkear, tolva → mano, consumo, guardar/recargar, descarga de chunk,
recargar estando lejos, stack en 0 y relleno, clic en la mano, romper el cofre y morir.
Para probarlo junto a tus mods (por ejemplo Lithium, que optimiza las tolvas):

```powershell
./gradlew runClientGameTest -Pfabric_api_version=0.166.0+26.3 "-PextraRuntimeMods=<path/to/lithium.jar>"
```

Después de cada paso verifica que mano y cofre sean el mismo objeto y que el **total de
cohetes del mundo** sea el esperado (sin dupe y sin pérdida).

## Plan de pruebas manual (`./gradlew runClient`)

Mundo nuevo en creativo, trucos activados. Antes de cada prueba, `/gamemode survival`
(en creativo los cohetes no se gastan). Usá `/rocketlink status` para ver el estado.

1. **Armar**: cofre arriba, tolva apuntando abajo, cofre espejo abajo. Llená los slots 2–27
   del espejo con palitos. Poné 10 cohetes en la mano secundaria.
2. **Linkear**: mirá el espejo y `/rocketlink`. Esperado: mensaje "Linkeado…", el slot 1 del
   espejo muestra 10 cohetes.
3. **Tolva**: poné 30 cohetes en el cofre de arriba. Esperado: en unos 12 s la mano llega a 40.
4. **Uso**: con élitros, usá 5 cohetes volando. Esperado: el espejo baja a 35.
5. **Guardar y salir**: salí al menú y volvé a entrar. Esperado: mano 35, espejo 35, status ACTIVO.
6. **Alejarse**: volá a más de 1000 bloques. Esperado: status SUSPENDIDO. Gastá 5 (mano 30).
7. **Volver**: volvé a la base. Esperado: status ACTIVO, mano 30, espejo 30 (no 35).
8. **Salir estando lejos**: repetí 6, salí y entrá lejos, y volvé. Esperado: igual que 7.
9. **Stack en 0**: gastá todo. Status sigue ACTIVO. Cargá el cofre de arriba: la mano se vuelve a llenar.
10. **Clic en la mano**: abrí el inventario y agarrá los cohetes de la mano con el mouse.
    Esperado: mensaje de link cortado, el espejo queda vacío, no se duplica nada.
11. **Romper el cofre**: re-linkeá y rompé el espejo. Esperado: link cortado, los cohetes
    siguen en tu mano, los palitos caen al piso pero ningún cohete.
12. **Morir**: re-linkeá con otro cofre y `/kill`. Esperado: los cohetes aparecen en el espejo,
    no en el piso.
13. **Creativo**: re-linkeá, `/gamemode creative`, abrí el inventario y mové cualquier ítem.
    Esperado: link cortado, el slot del espejo queda vacío, el total no aumenta.
14. **Tecla F**: re-linkeá y apretá F. Esperado: link cortado, los cohetes quedan en tu mano
    principal y el espejo queda vacío.
15. **Cofre doble**: repetí 2–4 con un cofre doble (se linkea el slot 1 de la mitad que miraste).

## Limitaciones conocidas

- Solo un link por jugador, siempre al slot 1.
- Solo cofres (normales, trampa, dobles) y barriles.
- Pensado para un jugador (singleplayer). En LAN funciona, pero no se probó.
- Si el juego crashea entre dos autoguardados, vuelve al último guardado como en vanilla; el
  re-vínculo usa `max(0, cofre − snapshot)`, así que en el peor caso se pierden ítems, nunca se duplican.
