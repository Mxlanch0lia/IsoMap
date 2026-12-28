# Task: IsoMap navigator, step 4 — drawing the route

You are a worker. Do the task yourself. Code/comments in English, UI strings in 8 languages. Project `C:\Projects\IsoMap`.
Read first: `docs/navigator-plan.md` (step 4 + "Решения": the world hologram is OFF by default and switched on in settings), then `client/nav/` (`RouteManager.target()/route()`, `Route`, `RoutePoint(x,y,z,leg)`, `Leg {WALK, BOAT, RIDE, UNEXPLORED}`), `client/render/MarkerRenderer.java` (how markers/pings are projected with `MapView.project` and drawn with `g.fill`, `limitToCut`), `client/render/HudOverlay.java` (minimap + info lines), `client/ui/screen/MapScreen.java` (render order on the big map), `client/ping/PingWorldRenderer.java` (world hologram), `config/IsoMapConfig.java` + `client/ui/screen/SettingsScreen.java` (how `SHOW_COMPASS` is declared and shown as a toggle, and its lang keys `isomap.setting.general.showCompass` + `.hint`).

## Code trees — change EVERY copy, copy the local style of each file
- 1.21.1: `common/src/main/java/dev/isomap/...`; smoke `common/src/smoke/.../SmokeTest.java`; langs `common/src/main/resources/assets/isomap/lang/`.
- 26.x shared: `mc26/src/common/main/java/dev/isomap/...` (MarkerRenderer, MapScreen, ClientEvents, PingWorldRenderer, IsoMapConfig, nav/); smoke `mc26/src/common/smoke/...`; langs `mc26/src/common/main/resources/assets/isomap/lang/`.
- 26.x per line (separate copies in `mc26/src/common-26.1/`, `common-26.3/`, `common-26.4/`): `render/HudOverlay.java`, `ui/screen/SettingsScreen.java`, `gpu/WorldOverlay.java` (do not change WorldOverlay, only use it).
- 26.x differs from 1.21.1: `GuiGraphicsExtractor` instead of `GuiGraphics`, `Compat.clamp` instead of `Mth.clamp`, world drawing through `WorldOverlay.quads(modelView, consumer)` with labels collected and drawn later in the HUD (`PingWorldRenderer.drawLabels(g)` called from each HudOverlay). Look at how the mc26 `PingWorldRenderer` does it and mirror that exactly. Note for 26.4: world overlays must be drawn where the ping is drawn (Fabric 26.4 registers on `AFTER_RENDER_PASS`); just call your renderer right next to `PingWorldRenderer.render(...)` in `ClientEvents` and you get the same timing.
Keep each file's line endings.

## 1. `client/nav/RouteProgress` (pure Java, no Minecraft imports; identical in both trees)
`static Progress of(List<RoutePoint> points, double px, double pz)` → `record Progress(int segment, double alongX, double alongZ, double remaining, double offRoute)`:
- `segment` = index i of the segment points[i]→points[i+1] nearest to (px,pz) in 2D (if 1 point: segment 0);
- `alongX/Z` = the nearest point on that segment;
- `remaining` = distance from that nearest point to the end of the route along the polyline;
- `offRoute` = distance from the player to that nearest point.
Also `static int nextTurn(List<RoutePoint> points, Progress p, double px, double pz)` = index of the first point after the segment start that is farther than 4 blocks from the player (or the last point).
Add a few checks for it to `PathFinderSelfCheck` (straight line, L shape, player before start, player past the end).

## 2. Route on the minimap and the big map — `client/render/RouteRenderer` (one per tree: 1.21.1 uses GuiGraphics, mc26 GuiGraphicsExtractor)
`public static void draw(G g, MapView view, int cx, int cy, int halfW, int halfH, float alpha)`:
- Nothing if `RouteManager.route()` is null, has < 2 points, or the player is null.
- Draw only the part still ahead: from `RouteProgress` (player position) to the end.
- Walk each remaining segment in world space in steps of 2 blocks; for each sample column take `y = MapRuntime.terrain().floorAt(x,z) + 1` (fall back to `heightAt + 1`, then to the segment's interpolated y), apply `limitToCut`-style clamping (make MarkerRenderer's `limitToCut` package-visible or duplicate), project with `view.project(x + 0.5, y, z + 0.5, out)`.
- Between consecutive projected samples, place dots every 4 GUI pixels (interpolate in screen space). Skip dots outside the rectangle `|x - cx| <= halfW, |y - cy| <= halfH`.
- Dot = a dark outline square 4x4 (`g.fill(x-2, y-2, x+2, y+2, 0x000000 at 60% alpha)`) with a 2x2 coloured square inside (`g.fill(x-1, y-1, x+1, y+1, colour)`). Colours by leg: BOAT `0x3FA9F5`, WALK `0x7BD35A`, RIDE `0xE0B040`, UNEXPLORED `0xB0B0B0` (and only every second dot for UNEXPLORED → dashed look). Multiply alpha by the given `alpha`.
- At the route's last point draw a small target marker: 6x6 dark square with a 4x4 leg-coloured square and a 2x2 white centre.
- If `route.partial()` and the target from `RouteManager.target()` is farther: continue with sparse grey dots (every 8 px) on a straight line from the last point to the real target (y = last point y), "the rest will be built on the way".
- Keep a `public static int lastDotCount` (dots drawn in the last call; for the QA harness).
- Call it in each HudOverlay (minimap) and in MapScreen (big map) right BEFORE `MarkerRenderer.drawWaypoints(...)`, with the same cx/cy/half arguments and fade/alpha those calls use.

## 3. HUD line under the minimap (each HudOverlay copy)
When `RouteManager.route()` has points: one more info line (count it in `infoLines` so the panel grows) below coords/biome: `isomap.route.hud` = "Route: %s of %s blocks left" with remaining (rounded) and total `route.length()` (rounded); colour = leg colour of the current segment; for PARTIAL use `isomap.route.hud_partial` = "Route: %s blocks left in this part". When `RoutePlanner.busy()` and a target is set: `isomap.route.hud_searching` = "Route: searching…" (dim). Keep `public static String lastRouteLine` (last text drawn, or null) for the QA harness — put it in a shared place both trees have (e.g. a field in `RouteRenderer`).

## 4. World hologram at the next turn — `client/render/RouteWorldRenderer` (1.21.1 version mirrors the 1.21.1 PingWorldRenderer; mc26 version mirrors the mc26 one, shared by all 26.x lines).
- Only if the new setting is on (see 5), a route with ≥ 2 points exists, the HUD is not hidden (same check PingWorldRenderer uses) and the player exists.
- Position: point `nextTurn(...)` (x+0.5, y+1, z+0.5).
- Look: a camera-facing diamond like the ping's (`faceDiamond`), radius 0.45, plus a flat ring on the ground (`flatRing`) radius 0.8, in the colour of the leg that leads TO that point, gently bobbing (±0.15 over 1.6 s). Beyond 64 blocks keep it at 64 blocks in the same direction scaled so it stays readable (like the ping does for far pings, if it does; otherwise just draw it at its real position).
- Label above it: `isomap.route.next_turn` = "%s m" (distance, rounded) — in 1.21.1 draw it in the world as PingWorldRenderer draws its label; in mc26 collect it and draw it from each HudOverlay through a `drawLabels(g)` method like `PingWorldRenderer.drawLabels`.
- Keep `public static boolean lastDrawn` (true if the hologram was drawn in the last frame) for the QA harness.
- Call `RouteWorldRenderer.render(camera, modelView)` in `ClientEvents` right after `PingWorldRenderer.render(camera, modelView);` (both trees) and, in mc26, `RouteWorldRenderer.drawLabels(g)` next to `PingWorldRenderer.drawLabels(g)` in each HudOverlay.

## 5. Setting
`IsoMapConfig.ROUTE_HOLOGRAM = bool("general.routeHologram", false)` (both trees), shown as a toggle in the GENERAL tab right after `SHOW_COMPASS` (all 4 SettingsScreen copies). Lang: `isomap.setting.general.routeHologram` = "Route hologram", `.hint` = "A marker in the world at the next turn of your route, with the distance to it." Russian: "Голограмма маршрута" / "Метка в мире на следующем повороте маршрута и расстояние до неё." Make sure the config file round-trips the new key like other settings (check how bool settings are saved/loaded; no extra code should be needed).

## 6. Languages
New keys in all 8 lang files in both trees: `isomap.route.hud`, `isomap.route.hud_partial`, `isomap.route.hud_searching`, `isomap.route.next_turn`, `isomap.setting.general.routeHologram`, `.hint`. Russian: hud "Маршрут: осталось %s из %s бл.", hud_partial "Маршрут: осталось %s бл. в этой части", hud_searching "Маршрут: ищу…", next_turn "%s м". Keep `%s` order the same in every language (if a language needs another order use `%1$s`/`%2$s`). Validate JSON.

## 7. Smoke test (both SmokeTest.java)
Add `planRouteDrawing()` called right after each `planRouteUi();`:
- Build a flat platform at y=240 in a free area (e.g. x 110..150, z 20..40) with a water channel like `planRouteFinder`; stand on the platform start; `RouteManager.start(targetX, targetZ, Mode.BOAT, null)`; wait for the route.
- HUD: after a few ticks check `RouteRenderer.lastDotCount > 0` and `RouteRenderer.lastRouteLine != null` containing the total length number; `shot("40_route_minimap")`.
- Big map: open `new MapScreen(null)`, sleep, check dots > 0, `shot("41_route_bigmap")`, close.
- Hologram: with the setting off (default) check `!RouteWorldRenderer.lastDrawn`; set it on (`IsoMapConfig.ROUTE_HOLOGRAM` set(true) the way other plans change settings), sleep, check `lastDrawn`, `shot("42_route_hologram")` looking along the route (set player yaw toward the next turn); set it back off.
- `RouteManager.clear()`, check `lastDotCount == 0` after a few ticks and `lastRouteLine == null`. Clean up blocks.

## Do NOT touch
PathFinder search logic, RouteManager behaviour (except tiny accessors if really needed), WorldOverlay, gpu/ classes. No new dependencies. Don't commit.

## Checks (all must pass, from `C:\Projects\IsoMap`)
1. Fast: `javac -d build/navcheck common/src/main/java/dev/isomap/client/map/Surface.java common/src/main/java/dev/isomap/client/nav/{SurfaceSource,Mode,Leg,RoutePoint,Route,PathFinder,PathFinderSelfCheck,RouteProgress}.java && java -cp build/navcheck dev.isomap.client.nav.PathFinderSelfCheck` → no failures.
2. `./gradlew.bat build` → BUILD SUCCESSFUL (8 jars).
3. `./gradlew.bat :neoforge:runSmokeTest` and `./gradlew.bat :fabric-26.4:runSmokeTest`: new checks PASS (reports `run-smoke/isomap-smoke/report.txt`, `run26-26.4/fabric-smoke/isomap-smoke/report.txt`; screenshots in `.../screenshots/`). Known flaky, ignore if only they fail: frame-time / smoothness checks, "old tiles are evicted while travelling". A crash "Close the existing render pass" on 26.4 means the hologram is drawn at the wrong moment — fix it.
4. Lang JSON valid; every new key in all 8 files of each tree.

## Report
STATUS, SUMMARY, FILES, CHECKS (commands, results, new smoke lines, screenshot paths), NOTES.
