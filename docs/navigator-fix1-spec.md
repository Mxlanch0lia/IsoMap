# Task: IsoMap navigator — fixes after the user's first in-game test

You are a worker. Do the task yourself. Code/comments in English. Project `C:\Projects\IsoMap`.
The navigator is done (see `docs/navigator-plan.md`, code in `client/nav/` and `client/render/RouteRenderer.java`, `RouteWorldRenderer.java`). The user tested it and asked for three changes:
1. a **solid line** instead of the dotted line;
2. the line must **not change shape or flicker** while the player moves;
3. **boat routes must use every stretch of water**: lakes/rivers separated by strips of land are linked by short walks; the route should save as much time as possible and walk on land as little as possible.

## Code trees
- 1.21.1: `common/src/main/java/dev/isomap/...` (RouteRenderer uses `GuiGraphics`), smoke `common/src/smoke/.../SmokeTest.java`.
- 26.x: `mc26/src/common/main/java/dev/isomap/...` (RouteRenderer uses `GuiGraphicsExtractor`), smoke `mc26/src/common/smoke/.../SmokeTest.java`; `client/gpu/GuiAccess.java` exists per line in `mc26/src/common-26.1/`, `common-26.3/`, `common-26.4/` and has `quads(GuiGraphicsExtractor g, float[] corners, int color, int boundsX, int boundsY, int boundsW, int boundsH)` — read it and use it (it clips to the bounds). Do not change GuiAccess unless it truly cannot draw what you need.
- `client/nav/*` must stay identical in both trees except the known `RouteManager.show` line.
Keep each file's line endings.

## 1. Solid, steady route line (`RouteRenderer.draw`, both trees)
Replace the dots with a continuous polyline.
- **Geometry cached per route, in world space.** When the `Route` instance changes (compare by reference), build a list of sample points ONCE: for every segment of the route, points at fixed positions from the segment START every 2 blocks plus the segment end (not from the player's position). For each sample: `y = floorAt + 1` (fall back to `heightAt + 1`, then to the interpolated segment y); then smooth the y values with a small moving average (window 5) so the line does not jitter over single-block bumps. Keep the leg of each sample. Do NOT re-read the terrain every frame.
- **Per frame:** find the player's position using the INTERPOLATED position (`Mth.lerp(partialTick, player.xOld, player.getX())`, same for z) — add a `float partialTick` parameter to `draw(...)` and pass it from every caller (HudOverlay copies have `partial`/`partialTick`; MapScreen has the render partial tick). Use `RouteProgress` on the route points to get the nearest point; draw from that point to the next cached sample, then through all following cached samples to the end. Apply `limitToCut` to y as now.
- **Drawing:** each consecutive pair of projected samples is a quad of width 3 GUI px around the screen-space segment (offset ± 1.5 along the screen-space normal), drawn first as a dark outline (width 5, `0x000000` at 55% of alpha) for ALL segments, then the coloured line (width 3) for all segments, so the outline never covers the line. Fill the joints: at every vertex draw a small square (outline 5x5, colour 3x3) centred on it, so corners have no gaps. Colours as now (BOAT `0x3FA9F5`, WALK `0x7BD35A`, RIDE `0xE0B040`, UNEXPLORED `0xB0B0B0`).
  - UNEXPLORED parts: dashed — along the screen-space length draw 6 px, skip 4 px, measured continuously along the polyline (so dashes do not crawl when the player moves: measure from the route START, not from the player).
  - The partial-route continuation to the real target: thin (width 2) grey dashed straight line, as now.
  - Target marker at the end as now.
- **1.21.1:** draw the quads like `MarkerRenderer.drawPlayer`/`triangle` do (`g.flush()`, `g.bufferSource().getBuffer(RenderType.gui())`, `addVertex(matrix, x, y, 0).setColor(c)` 4 vertices per quad, `g.flush()`), clipped with `g.enableScissor(cx - halfW, cy - halfH, cx + halfW, cy + halfH)` / `g.disableScissor()`.
- **26.x:** `GuiAccess.quads(g, corners, colour, cx - halfW, cy - halfH, 2 * halfW, 2 * halfH)` — batch all quads of one colour into one corners array if the API takes many quads; otherwise call it per quad.
- Keep `lastDotCount` working for the smoke test but rename the meaning to "segments drawn" (keep the field name to avoid touching every test, update its javadoc), and keep `lastRouteLine`.
- Performance: a 2000-block route has ~1000 samples; projecting them per frame is fine, but skip quads with both ends outside the bounds by more than 8 px.

## 2. Boat routes over several waters (`PathFinder`, both trees, pure Java)
Today BOAT has 3 phases (walk → boat → walk) and can never board again. Change it to TWO states that may alternate any number of times:
- state 0 = on foot, state 1 = in the boat. Key = cell * 2 + state (update the key math, box size checks and `bitPhase`/`transitions` helpers accordingly; HORSE keeps one state).
- On foot → on foot: walk cell, cost ×2.0, leg WALK. In boat → in boat: boat cell (water / ice), cost ×1.0, leg BOAT.
- Boarding (foot → boat into a boat cell) and leaving (boat → foot onto a walk cell): normal height rule `|dy| <= 1` plus a fixed **penalty of 3.0** each (time to place/break the boat; it stops the route from hopping in and out on every bend).
- Start: if the start column is a boat cell, push BOTH states (the player may already sit in a boat); otherwise on foot. Goal reached in any state.
- Unknown cells: passable in both states at ×4 as now, without changing state.
- Heuristic: `octile × 1.0`, multiplied by the weight 1.2 (keep `heuristicWeight` but there is no phase 2 any more: BOAT → 1.2, HORSE → 1.0). Keep the snap logic.
- Self-check additions (`PathFinderSelfCheck`): **two lakes** separated by a land strip 6 blocks wide, start on the near shore of lake 1, target on the far shore of lake 2, lakes long enough that walking around is far longer → the BOAT route has legs BOAT, WALK, BOAT in this order (plus walks at the ends) and the middle WALK is ≤ 8 blocks long; **river with a small island** in the way → stays in the boat around the island (no WALK leg in the middle). Keep all existing checks passing (lake, cliff, lava gap, enclosed, pieces, unknown band, no-water, perf under 1.5 s each; print timings).

## 3. Smoke test (both trees)
- Existing route drawing checks must keep passing (`lastDotCount > 0` = segments drawn, HUD line).
- Add to `planRouteDrawing` a stability check: with the route active and the player standing still, record the projected screen position of the 5th cached sample in two frames 10 ticks apart → equal (±0.01 px); expose what you need as a small public static for the QA harness (e.g. `RouteRenderer.debugSample(int index, Vector3f out)` filled during draw).
- Keep the screenshots `40_route_minimap`, `41_route_bigmap`, `42_route_hologram`.

## Do NOT touch
RouteManager / RouteFollower behaviour, RoutePlanner, settings, langs. No new dependencies. Don't commit.

## Checks (all must pass, from `C:\Projects\IsoMap`)
1. `javac -d build/navcheck common/src/main/java/dev/isomap/client/map/Surface.java common/src/main/java/dev/isomap/client/nav/{SurfaceSource,Mode,Leg,RoutePoint,Route,PathFinder,PathFinderSelfCheck,RouteProgress,RouteFollower}.java && java -cp build/navcheck dev.isomap.client.nav.PathFinderSelfCheck` → no failures.
2. `./gradlew.bat build` → BUILD SUCCESSFUL (8 jars).
3. `./gradlew.bat :neoforge:runSmokeTest` and `./gradlew.bat :fabric-26.4:runSmokeTest` → all route checks PASS. Look at the screenshots 40/41 yourself and describe the line in the report (solid? outline? colours?). A crash "Close the existing render pass" on 26.4 means drawing at the wrong moment — fix it.

## Report
STATUS, SUMMARY, FILES, CHECKS (self-check output incl. the new cases and timings, smoke lines, what the screenshots show), NOTES.
