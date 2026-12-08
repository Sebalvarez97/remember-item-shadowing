# RememberItemShadowing

> [English](README.md)

Mod Fabric para **Minecraft Java 26.3**: el *item shadowing* de antes, recordado y sin dupes
(camino B del proyecto "Cohetes inalámbricos").

Linkea slots de tu inventario (**mano secundaria** o **barra rápida 1–9**) con el **primer
slot de un cofre o barril**: los dos slots apuntan a la **misma instancia de `ItemStack`**.
La tolva que llena el cofre hace `grow()` sobre ese objeto, y usar el ítem hace `shrink()`
sobre el mismo objeto. Lo que entra en la base aparece en tu slot.

Podés tener **varios links a la vez** (por ejemplo cohetes en la mano secundaria y piedra en
la barra 9), cada uno con su propio cofre espejo y su tolva.

> Antes se llamó **Rocket Link** (id `rocketlink`) y **ItemShadows** (id `itemshadows`).
> `/rocketlink` e `/itemshadows` siguen andando como alias de `/ris`, y al arrancar se migran
> solos la config (`config/<nombre viejo>.json`) y los links guardados en cada mundo
> (`data/<nombre viejo>/links.dat`).
> No pongas los dos jars juntos en `mods`: Fabric no arranca (`breaks`).
>
> La versión 1.0 (solo cohetes en la mano secundaria) está guardada en el tag `v1.0` y en
> `releases/rocket-link-1.0.0.jar`.

```
 mano secundaria ──┐
                   ├──► [ ItemStack: 64 cohetes ]  ◄── la tolva hace grow() acá
 cofre espejo (1) ─┘
```

No crea ítems: solo los transporta. Si la base no está cargada, el slot conserva lo que tiene
y nada más.

## Requisitos

| | Versión |
|---|---|
| Minecraft | 26.3 |
| Fabric Loader | ≥ 0.20.1 |
| Fabric API | cualquiera para 26.3 (compilado contra `0.169.0+26.3`) |
| Mod Menu | opcional (botón *Configurar*) |
| Java | 25 |

## Instalar

1. `./gradlew build`
2. Copiá `build/libs/remember-item-shadowing-<versión>.jar` a `.minecraft/mods/` (sacá la versión anterior).
3. **Probalo primero en una copia del mundo.**

## Uso

### Menú (tecla **K**, o Mod Menu → RememberItemShadowing → Configurar)

- **Links**: una fila por slot (mano secundaria y barra 1–9) con su estado y cantidad.
  - *Linkear al cofre que miro*: mirá el cofre espejo de cerca, abrí el menú y tocá el botón
    en la fila del slot que querés.
  - *Desactivar* / *Activar*: corta el link o lo vuelve a conectar con el mismo cofre
    (aunque estés lejos: se conecta cuando cargue el chunk del cofre).
  - *Borrar*: corta el link y olvida el cofre.
- **Ítems permitidos**: la lista de ítems que se pueden linkear. *Agregar* suma el ítem que
  tenés en la mano principal; *Quitar* lo saca.

El menú no pausa el juego, así que ves las cantidades subir mientras la tolva trabaja.

### Comandos

| Comando | Qué hace |
|---|---|
| `/ris` mirando un cofre | Linkea la mano secundaria con ese cofre |
| `/ris link <offhand\|1-9>` mirando un cofre | Linkea ese slot con ese cofre |
| Shift + clic derecho a un cofre, mano principal vacía e ítem permitido en la secundaria | Linkea la mano secundaria |
| `/ris off [<offhand\|1-9>\|all]` | Desactiva (sin argumento: todos). Los ítems quedan con vos; el cofre queda recordado |
| `/ris on <offhand\|1-9>` | Vuelve a activar con el cofre recordado |
| `/ris unlink <offhand\|1-9>` | Desactiva y olvida el cofre |
| `/ris status` | Lista tus links: cofre, estado y cantidad |
| `/ris items` | Lista los ítems permitidos |
| `/ris items add <ítem>` / `addhand` / `remove <ítem>` | Agrega (por nombre o el de la mano principal) o quita un ítem permitido. **Solo operadores** (o el dueño de un mundo de un jugador) |
| `/ris reload` | Relee `config/ris.json`. **Solo operadores** |

También se aceptan en español: `mano` (= `offhand`), `todos` (= `all`) y `borrar` (= `unlink`),
y `/rememberitemshadowing`, `/itemshadows` y `/rocketlink` como alias de `/ris`.

Reglas:

- Un link por slot, y **un cofre por link** (no se pueden compartir cofres).
- Solo ítems que se apilan (más de 1 por slot); si no, la tolva no tiene a qué sumarle.
- Al linkear, si el slot y el cofre tienen el mismo ítem, se juntan en un stack. Si no entran
  en 64, lo que sobra se guarda en el resto del cofre o en tu inventario (nunca se pierde).
  Si tienen ítems distintos, no se linkea.

### Config

`config/ris.json` (se crea solo; el menú y los comandos lo editan):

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

Un link tiene tres estados:

- **ACTIVO**: estás online y el chunk del cofre está cargado. Tu slot y el cofre son el mismo objeto.
- **SUSPENDIDO**: falta una de las dos cosas. Cada lado tiene su propio objeto. El cofre se
  queda con una *sombra* (copia) de lo que tenías, y el mod anota cuántos ítems son sombra
  (`snapshot`) en `data/ris/links.dat` del mundo.
- **DESACTIVADO**: no hay link, pero el cofre queda recordado para activarlo de nuevo.

Al volver a estar las dos cosas, se **re-vincula**: el slot del jugador manda, la sombra del cofre se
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
| El stack llega a 0 | **El link sobrevive.** Cuando la tolva vuelve a meter ítems en el slot vacío del cofre, tu slot adopta ese stack nuevo |
| Entran ítems a tu slot vacío (los juntás del piso, shift+clic) | El cofre los adopta y el link sigue |
| Chunk del cofre descargado | Link SUSPENDIDO. Seguís usando lo que tenés; al volver se re-vincula sin dupe |
| Guardar y salir / recargar | Se re-vincula solo al entrar (cuando el chunk del cofre carga) |
| Desactivar (menú o `/ris off`) | Los ítems quedan con vos; el slot del cofre queda vacío |
| Activar estando lejos | Queda SUSPENDIDO y se conecta al cargar el cofre; lo que tenga el cofre se suma a tu slot |
| Morir | Los links activos **devuelven sus ítems al cofre** (no caen al piso). Los suspendidos se caen con el inventario. Todos quedan DESACTIVADOS |
| Romper el cofre | Antes de que el cofre suelte su contenido, los ítems linkeados quedan con vos. El link se borra |
| Clic en tu slot linkeado en el inventario, o tecla numérica / F que lo intercambia | Se desactiva; los ítems quedan con vos y el slot del cofre queda vacío |
| Clic en el slot linkeado del cofre | Se desactiva; los ítems quedan en el cofre y tu slot queda vacío |
| Tecla F fuera del inventario, clic del medio que cambia la barra | Se desactiva; los ítems quedan con vos |
| Tirar con Q | Lo que tirás sale del stack compartido (el cofre también baja); el link sigue |
| Inventario de creativo | Cualquier cambio desde el inventario de creativo desactiva tus links y vacía sus slots del cofre (el cliente manda copias de los stacks; así no se duplica) |
| Alguien reemplaza el slot del cofre (comando, otro mod) | Se desactiva; cada lado conserva su propio stack |
| Al re-vincular, el cofre tiene otro ítem en el slot 1 | Se desactiva; no se toca ese ítem |
| Sacás un ítem de la lista de permitidos | Los links con ese ítem se desactivan al re-vincular, sin duplicar |

### Desvío del brief: sin data component en el stack

El brief pedía guardar un `link_id` como data component en el stack. **No lo hice** porque
cualquier componente extra hace que el stack deje de ser "igual" a los cohetes normales:
la tolva no podría hacer `grow()` sobre él (vanilla solo junta stacks con los mismos
componentes) y el link dejaría de recibir cohetes. Además, si un día sacás el mod, los
cohetes quedarían con un componente desconocido.

La persistencia vive entera en `SavedData` (jugador + slot del jugador ↔ dimensión + pos +
slot del cofre + snapshot + activado). Los mundos de la v1.0 cargan igual: un link viejo se
toma como de la mano secundaria.

## Créditos

La idea viene del *item shadowing* que la comunidad técnica conoce de Carpet y de
AntiShadowPatch. RememberItemShadowing no usa código de ninguno de los dos: es una implementación propia y
acotada (no duplica ítems).

## Licencia

MIT (ver `LICENSE`).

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
saves) y recorre 16 pasos en un jugador y 4 en un servidor dedicado: linkear, tolva → mano, consumo, migración desde un save de
Rocket Link y otro de ItemShadows + guardar/recargar, descarga de
chunk, recargar estando lejos, stack en 0 y relleno, clic en la mano, romper el cofre, morir,
activar desde lejos, dos links a la vez, un cofre por link, ítems que entran al slot vacío,
tecla numérica, y el menú (con capturas en `build/run/clientGameTest/screenshots`). En el
servidor dedicado: link con sincronización por red, y que solo los operadores cambien la lista
(un jugador común sí puede usar sus links). El servidor de prueba acepta el EULA de Minecraft
(`eula = true` en `build.gradle`).
Para probarlo junto a tus mods (por ejemplo Lithium, que optimiza las tolvas):

```powershell
./gradlew runClientGameTest -Pfabric_api_version=0.166.0+26.3 "-PextraRuntimeMods=<path/to/lithium.jar>"
```

Después de cada paso verifica que tu slot y el cofre sean el mismo objeto y que el **total
de cada ítem en el mundo** sea el esperado (sin dupe y sin pérdida).

## Plan de pruebas manual (`./gradlew runClient`)

Mundo nuevo en creativo, trucos activados. Antes de cada prueba, `/gamemode survival`
(en creativo los cohetes no se gastan). Usá `/ris status` para ver el estado.

1. **Armar**: cofre arriba, tolva apuntando abajo, cofre espejo abajo. Llená los slots 2–27
   del espejo con palitos. Poné 10 cohetes en la mano secundaria.
2. **Linkear**: mirá el espejo y `/ris`. Esperado: mensaje "Mano secundaria linkeada…", el slot 1 del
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
16. **Menú**: apretá K. Mirá un segundo cofre espejo, abrí el menú y linkeá la barra 9 con
    bloques (agregalos antes en *Ítems permitidos*). Esperado: las dos filas en ACTIVO y las
    cantidades subiendo mientras las tolvas trabajan.
17. **Barra rápida**: con la barra 9 linkeada, colocá bloques (el espejo baja), vaciala y
    juntá bloques del piso (el link sigue), tirá uno con Q (el espejo también baja), y apretá 9 sobre otro slot del inventario
    (se desactiva sin duplicar).
18. **Activar desde lejos**: desactivá un link, alejate más de 1000 bloques, activalo desde
    el menú (queda SUSPENDIDO) y volvé (pasa a ACTIVO).

## Limitaciones conocidas

- Un link por slot del jugador y un cofre por link; siempre el slot 1 del cofre.
- Solo la mano secundaria y la barra rápida (no el resto del inventario ni la armadura).
- Solo cofres (normales, trampa, dobles) y barriles.
- Probado en un jugador y en servidor dedicado con un cliente con el mod. Un cliente sin el mod
  puede usar los comandos (ve los mensajes en inglés) pero no el menú; eso no está probado.
- Si el juego crashea entre dos autoguardados, vuelve al último guardado como en vanilla; el
  re-vínculo usa `max(0, cofre − snapshot)`, así que en el peor caso se pierden ítems, nunca se duplican.
