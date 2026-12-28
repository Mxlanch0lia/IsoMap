# Task: IsoMap navigator, step 3 — setting, keeping and clearing a route (no drawing yet)

You are a worker. Do the task yourself. Code/comments in English; UI strings in 8 languages (see below). Project `C:\Projects\IsoMap`.
Read first: `docs/navigator-plan.md` (step 3), then `common/src/main/java/dev/isomap/client/nav/` (step 2, done: `RoutePlanner.request/current/busy/clear`, `Route`, `Mode`, `Leg`), `client/ui/screen/MapScreen.java` (context menu `openMenu`), `client/ui/screen/WaypointListScreen.java` (row buttons), `client/input/KeyBindings.java`, `client/ClientEvents.java`, `client/waypoint/WaypointStore.java` (how a per-world JSON file is kept: `worldKey`, temp file + `.bak`).

## Code trees — make the change in EVERY copy
- 1.21.1: `common/src/main/java/dev/isomap/...`, smoke `common/src/smoke/java/dev/isomap/smoke/SmokeTest.java`, langs `common/src/main/resources/assets/isomap/lang/*.json`.
- 26.x shared: `mc26/src/common/main/java/dev/isomap/...` (MapScreen, KeyBindings, ClientEvents, nav/ live here), smoke `mc26/src/common/smoke/...`, langs: find them (`find mc26 -name en_us.json -not -path "*/build/*"`).
- 26.x per line: `WaypointListScreen.java` exists separately in `mc26/src/common-26.1/`, `common-26.3/`, `common-26.4/` — edit all three (they differ from 1.21.1 in MC API: `GuiGraphicsExtractor`, `MouseButtonEvent`, `Compat.setScreen`, `minecraft.execute`). Copy the style of the file you edit.
Keep each file's line endings. New files are identical in all trees.

## 1. `client/nav/RouteManager` (new, client thread only)
Holds the active route TARGET and asks `RoutePlanner` for the route.
- State: `@Nullable Target target` = `record Target(int x, int z, Mode mode, @Nullable String name)` for the current dimension.
- `static void start(int x, int z, Mode mode, @Nullable String name)`: sets target, saves, and calls `RoutePlanner.request(playerX, playerZ, x, z, mode)` (player block position). Shows "searching…" in the action bar.
- `static void clear()`: target = null, `RoutePlanner.clear()`, saves, action bar "Route cleared". Does nothing (no message) if there is no target.
- `static @Nullable Target target()`, `static @Nullable Route route()` (= `RoutePlanner.current()` when a target is set).
- `static void tick(Minecraft mc)` (call it in `ClientEvents` right after `RoutePlanner.tick(mc)`):
  - when a new result arrives (track the last `Route` instance you reported), show one action-bar message with `player.displayClientMessage(component, true)`:
    - FOUND: `isomap.route.found` — "Route by %s: %s blocks" (mode name from `isomap.route.mode.boat`/`isomap.route.mode.horse`, length rounded). If mode is BOAT and no point has leg BOAT: `isomap.route.no_water` — "No water on the way: walking route, %s blocks".
    - PARTIAL: `isomap.route.partial` — "Route by %s: first %s blocks, the rest is built on the way".
    - NOT_FOUND / TIMEOUT: `isomap.route.not_found` — "No route found". Keep the target (the map may still be explored later).
    - CANCELLED: nothing.
  - after joining a world: once the player exists and 40 ticks have passed, if a target is saved for the current dimension, request it again (silently, no "searching" message; the result message is still shown).
- Persistence: file `<gameDir>/isomap/routes/<worldKey>.json` (same `Platform.get().gameDir()` and `WaypointStore.worldKey(mc)` as waypoints; write via temp file then move, like WaypointStore; use Gson like WaypointStore does). Content: object keyed by dimension id (use whatever `Dimensions.current(mc)` / WaypointStore uses for dimension ids) → `{ "x", "z", "mode": "BOAT"|"HORSE", "name"? }`. Only the target is saved, never the points. `open(worldKey)` / `close()` called in `ClientEvents` next to `WaypointStore.get().open(...)` / `close()`. On close: `RoutePlanner.clear()`, forget the target in memory.
- Dimension change while playing is NOT handled yet (step 5). Just make `target()` read the entry of the current dimension.

## 2. Map context menu (`MapScreen.openMenu`, both trees)
Add after the existing items:
- `isomap.map.menu.route_boat` — "Route by boat here", `isomap.map.menu.route_horse` — "Route by horse here": `RouteManager.start(pos.getX(), pos.getZ(), mode, name)` and close the map screen (`minecraft.setScreen(null)` — in mc26 use the same call style the file already uses). `name` = name of a waypoint of the current dimension within 4 blocks horizontally of `pos`, else null (look at how MapScreen/WaypointStore list waypoints).
- If `RouteManager.target() != null`: `isomap.map.menu.route_clear` — "Clear route".

## 3. Waypoint list rows (all 4 WaypointListScreen copies)
Two small row buttons before the teleport button: `isomap.waypoints.route_boat` — "Boat", `isomap.waypoints.route_horse` — "Horse" (reuse `rowButtonWidth`). Click → `RouteManager.start(wp.x, wp.z, mode, wp.name)` and close the screen (to the game). Only for waypoints of the current dimension (otherwise don't create the buttons — mirror how `teleport` is nullable: add/remove/render/place them the same way everywhere `teleport` is handled). Add tooltips `isomap.waypoints.route_boat.tooltip` "Build a boat route to this waypoint" / `..route_horse.tooltip` "Build a horse route to this waypoint" if IsoButton supports tooltips the way other buttons in the project do; skip tooltips if it does not.

## 4. Key "Clear route"
`KeyBindings.CLEAR_ROUTE = key("clear_route", GLFW.GLFW_KEY_UNKNOWN)` (unbound by default), add to `ALL` (registration then happens automatically on both loaders). In `ClientEvents`, handle it like `CAMERA_RESET` (`while (consumeClick()) RouteManager.clear();`). Lang: `key.isomap.clear_route` — "Clear route".

## 5. Languages — add every new key to ALL 8 lang files in every tree
en_us, ru_ru, uk_ua, de_de, fr_fr, es_es, pt_br, zh_cn. Natural, short game-UI wording. Russian (use exactly): route_boat "Маршрут на лодке сюда", route_horse "Маршрут на лошади сюда", route_clear "Сбросить маршрут", waypoints.route_boat "Лодка", waypoints.route_horse "Лошадь", tooltips "Построить маршрут на лодке до метки" / "Построить маршрут на лошади до метки", key "Сбросить маршрут", mode.boat "на лодке", mode.horse "на лошади", found "Маршрут %s: %s бл.", no_water "По пути нет воды: маршрут пешком, %s бл.", partial "Маршрут %s: первые %s бл., дальше построится в пути", not_found "Маршрут не найден", searching "Ищу маршрут…", cleared "Маршрут сброшен". English: mode "by boat"/"by horse", found "Route %s: %s blocks" etc. — keep `%s` order identical in every language. Keep the JSON files' existing formatting and key order style (append near related keys). Validate every edited JSON parses.

## 6. Smoke test (both SmokeTest.java)
Add `planRouteUi()`, called right after each `planRouteFinder();` call:
- Reuse the platform idea of `planRouteFinder` (build a small flat grass platform at y=240 in a free area, e.g. x 70..100, z 20..40), stand on it (creative/spectator as the other plans do).
- Open `new MapScreen(null)`, open the context menu on a platform column the same way `planMapMenu` does (look how it opens the menu and finds buttons by label), check the two route items exist, click "Route by boat here"; `waitFor` `RouteManager.route() != null && !RoutePlanner.busy()`; check target equals the clicked column (x,z) and mode BOAT; check the routes JSON file exists and contains the target x.
- Re-open the menu: check "Clear route" is present; click it; check `RouteManager.target() == null` and the file no longer has that dimension's entry.
- Waypoint list: create a waypoint on the platform through `WaypointStore` API (as other plans do), open `new WaypointListScreen(null)`, find the "Horse" button (by translated label), click; check `RouteManager.target()` has the waypoint's x/z, mode HORSE and name; then `RouteManager.clear()`; delete that waypoint.
- `check("clear route key registered", KeyBindings.ALL.contains(KeyBindings.CLEAR_ROUTE))`.
- Clean up blocks, close screens.

## Do NOT touch
Rendering of the route (step 4), PathFinder logic, settings screen, config. No new dependencies. Don't commit.

## Checks (all must pass, from `C:\Projects\IsoMap`)
1. `./gradlew.bat build` → BUILD SUCCESSFUL (8 jars).
2. `./gradlew.bat :neoforge:runSmokeTest` and `./gradlew.bat :fabric-26.4:runSmokeTest` → reports `run-smoke/isomap-smoke/report.txt`, `run26-26.4/fabric-smoke/isomap-smoke/report.txt`: your new checks PASS. Known flaky (ignore if only they fail): frame-time / smoothness checks, "old tiles are evicted while travelling".
3. Every lang JSON parses (e.g. `python -c "import json,sys;[json.load(open(f,encoding='utf-8')) for f in sys.argv[1:]]" <files>`), and every new key is in all 8 files of each tree.

## Report
STATUS, SUMMARY, FILES, CHECKS (commands + results + your new smoke lines), NOTES.
