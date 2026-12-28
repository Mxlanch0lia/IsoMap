# Task: IsoMap navigator, step 5 — behaviour on the way

You are a worker. Do the task yourself. Code/comments in English, UI strings in 8 languages. Project `C:\Projects\IsoMap`.
Read first: `docs/navigator-plan.md` (step 5 and "Решения": long routes are built in 2000-block pieces, the next piece is built by itself when the current one runs out), then `client/nav/` — `RouteManager` (target per dimension, result messages, resume after join), `RoutePlanner` (request / tick / current / busy / clear), `RouteProgress` (segment, remaining, offRoute), `Route` (status, points, length, partial), `PathFinderSelfCheck` (pure-Java checks run with plain javac).

## Code trees
`client/nav/*` exists in `common/src/main/java/dev/isomap/` (1.21.1) and `mc26/src/common/main/java/dev/isomap/` (26.x) — keep them identical except the one known line in `RouteManager.show` (`displayClientMessage(message, true)` vs `sendOverlayMessage(message)`). Smoke tests: `common/src/smoke/.../SmokeTest.java` and `mc26/src/common/smoke/.../SmokeTest.java`. Langs: `common/src/main/resources/assets/isomap/lang/` and `mc26/src/common/main/resources/assets/isomap/lang/`. Keep line endings.

## 1. `client/nav/RouteFollower` — pure decision logic (no Minecraft imports; tested in PathFinderSelfCheck)
```java
enum Action { NONE, REROUTE, NEXT_PIECE, REFRESH, ARRIVED }
static Action decide(Route route, int targetX, int targetZ, double px, double pz, long nowMs, long lastRequestMs)
```
Rules, in this order:
1. `ARRIVED` if the player is within 5 blocks (2D) of the TARGET (not of the route's last point), whatever the route status (also when route is null).
2. If `route == null` or it has < 2 points → `NONE` (a search is running or nothing was found; RouteManager handles retries, see below).
3. If less than 3000 ms passed since `lastRequestMs` → `NONE` (never request more than once per 3 s).
4. `REROUTE` if `RouteProgress.offRoute > 12`.
5. `NEXT_PIECE` if `route.partial()` and `RouteProgress.remaining <= 200`.
6. `REFRESH` if the route has an UNEXPLORED leg on a segment that starts within 300 blocks ahead of the player (along the route) and at least 15000 ms passed since `lastRequestMs` — the map may have been explored meanwhile, so a new search may replace the dashed part.
7. else `NONE`.
Expose the thresholds as constants. Add self-check cases for every rule (straight route, player 20 blocks to the side → REROUTE; same within 3 s → NONE; partial route, player 150 from its end → NEXT_PIECE; player 3 blocks from the target → ARRIVED; unexplored leg 100 blocks ahead, 16 s later → REFRESH, 10 s later → NONE; on route, nothing special → NONE).

## 2. `RoutePlanner`: no flicker while re-searching
`request(...)` must NOT set `current = null` any more: the old route stays visible until the new result arrives (results of cancelled/stale requests are still dropped). `clear()` still clears everything. Add `static int requestCount()` (incremented on every request; for the QA harness).

## 3. `RouteManager` uses the follower (in `tick`, after the existing logic)
- Keep `lastRequestMs` (set on every request: start, resume, reroute, next piece, refresh).
- Each tick with a target and a player in the same dimension: `RouteFollower.decide(...)` with the player position:
  - `REROUTE`, `NEXT_PIECE`, `REFRESH` → `RoutePlanner.request(player x/z → target x/z, target mode)` QUIETLY: the result of a quiet request shows no "found/partial/no water" message. Only if a quiet request ends NOT_FOUND/TIMEOUT while the previous route existed, keep showing the previous route (do not replace `current` with an empty route — handle it in RouteManager: remember the last good route and return it from `route()` until a new good one arrives) and show nothing.
  - `ARRIVED` → message `isomap.route.arrived` ("You have arrived" / RU "Вы на месте"; with the target name if it has one: `isomap.route.arrived_named` "Arrived: %s" / RU "Вы на месте: %s"), then clear the target exactly like `clear()` but without the "Route cleared" message.
- If a loud request ended NOT_FOUND, retry quietly every 20 s (the map may get explored); stop when a route is found or the target is cleared.
- Dimension change: remember the dimension of the last tick. When it changes: `RoutePlanner.clear()` (the old route belongs to the other dimension), reset the last good route, and if the new dimension has a saved target, request it quietly after 40 ticks (same as the resume after joining; reuse that code). `route()` must never return a route of another dimension.
- `public static String debugState()` → short text (target, status, requestCount, last action) for smoke logs.

## 4. Languages
Add `isomap.route.arrived`, `isomap.route.arrived_named` to all 8 files in both trees (natural short wording; RU above; keep `%s`). Validate JSON.

## 5. Smoke test (both trees) — `planRouteFollowing()` right after each `planRouteDrawing();`
Use a flat grass platform at y=240 in a free area (e.g. x 160..260, z 20..60), creative/spectator like the other plans, top view if needed (see how planRouteDrawing does it).
- Start a HORSE route from (165, 30) to (250, 30); wait for it (`!busy() && route() != null`).
- Reroute: teleport the player to (200, 50) (20 blocks off the line); `waitFor` up to 10 s that `RoutePlanner.requestCount()` grew and a new route starts near the player (first point within 3 blocks of the player). Check the route was never null in between (sample `RouteManager.route() != null` every tick during the wait).
- No spam: right after, check that within 2 s `requestCount` does not grow again while standing still on the new route.
- Arrival: teleport to (248, 30); `waitFor` `RouteManager.target() == null`; check it.
- Dimension: start a route in the overworld again; `execute in minecraft:the_nether run tp @s ...` (see how the existing nether test does it and waits); check `RouteManager.route() == null` in the nether (no target there) and `RouteManager.target() == null`; go back to the overworld at the platform; `waitFor` a route again (resumed for the overworld target, ≤ 15 s); then clear.
- Clean up blocks. Log `RouteManager.debugState()` at each stage.

## Do NOT touch
PathFinder search logic, renderers, settings, other files. No new dependencies. Don't commit.

## Checks (all must pass, from `C:\Projects\IsoMap`)
1. `javac -d build/navcheck common/src/main/java/dev/isomap/client/map/Surface.java common/src/main/java/dev/isomap/client/nav/{SurfaceSource,Mode,Leg,RoutePoint,Route,PathFinder,PathFinderSelfCheck,RouteProgress,RouteFollower}.java && java -cp build/navcheck dev.isomap.client.nav.PathFinderSelfCheck` → no failures.
2. `./gradlew.bat build` → BUILD SUCCESSFUL.
3. `./gradlew.bat :neoforge:runSmokeTest` and `./gradlew.bat :neoforge-26.4:runSmokeTest` → new checks PASS (`run-smoke/isomap-smoke/report.txt`, `run26-26.4/neoforge-smoke/isomap-smoke/report.txt`). Known flaky, ignore if only they fail: frame-time / smoothness checks, "old tiles are evicted while travelling".
4. Every new lang key in all 8 files of each tree; JSON valid.

## Report
STATUS, SUMMARY, FILES, CHECKS (commands + results + new smoke lines), NOTES.
