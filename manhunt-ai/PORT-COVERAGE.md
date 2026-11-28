# AltoClef / Automatone compatibility and port coverage

Source baselines: AltoClef 0.4.0 (Minecraft 1.18.2, 337 Java files), Automatone 0.8.0 (Minecraft 1.20.2, 306 Java files). Target: server-only Minecraft 1.12.2 / Cleanroom, Java 25. The original Fabric projects are not drop-in libraries. This is an adapted implementation, not a complete class-by-class port.

| Source subsystem | Target implementation | Scope / outstanding |
|---|---|---|
| Automatone FakeServerPlayerEntity and ServerPlayerController | SurvivorPlayer, SurvivorWork, SurvivorPermissions | server body, ordinary item interactions, Forge event and claim checks; actual server validation needed |
| Automatone pathing, MineProcess, ExploreProcess | SurvivorRouteSearch, SurvivorServerNavigation, SurvivorWork | bounded A*, loaded snapshots, walk/jump/climb, block break, bridges, pillar, resource scanning; surface swimming, vertical ascent and jumps across two-block gaps added; long parkour and all movement variants not equivalent |
| Automatone BuilderProcess | SurvivorPlayer, SurvivorPortalConstruction, SurvivorArena, SurvivorBossQuest | task-specific building; additive MCEdit .schematic builder added; non-full blocks, replacement, opt-in backfill of own route-cleared solid blocks added; exact upstream backfill and Sponge formats not ported |
| Automatone FarmProcess / AltoClef CollectCropTask | SurvivorFarm, SurvivorFood | mature wheat, carrot, potato, beetroot and replanting; not a generic farm area manager |
| AltoClef tasksystem / ResourceTask / MineAndCollectTask / recipe tasks | SurvivorTaskChain, SurvivorTechnology, SurvivorCrafting, SurvivorWork | inventory prerequisites, craft, smelt, mine and gather; counted collection goals and vanilla ore/block catalogue added; selected mob-drop and bucket collection tasks plus explicit chest transfer added; not every catalogue recipe, container/task API |
| AltoClef food and survival | SurvivorFood, SurvivorFarm, SurvivorPlayer | food, hunting, crops, real water-bucket rescue; no full MLG cone solver |
| AltoClef Nether portal / stronghold / dragon tasks | SurvivorJourney, SurvivorPortalConstruction, SurvivorExitPortal, SurvivorStrongholdSearch, SurvivorBossQuest | physical portal, paired destination, observed eye triangulation, frame fill, boss action logic, egg; no full bed speedrun strategy or verified complete run |
| Modern-only content | not applicable | piglin bartering, netherite, deepslate, amethyst, modern smithing and other post-1.12.2 mechanics require new content or replacement tasks |
| Client/UI/chat command modules | not included | server-only by design; client Baritone API and Fabric mixins not compatible |
| SRP Manhunt | existing Cotesia, Clans, OverLast, Modular Warfare adapters, full NBT checkpoints | live modpack integration and performance not verified in CI |

Build regression tests cover pure algorithms and compile Java sources, not real gameplay. Do not represent the result as complete or as verified full season completion until an actual server test demonstrates mining, crafting, persistence, portal travel, boss loot, OverLast activation and all required wave participation.

Portal generation may create a vanilla-style counterpart only in a permitted empty destination after real portal contact. Config manhunt-ai.cfg navigation.generatePortalDestination controls this. Generation is bounded by one chunk-load attempt per 20 server ticks shared with ordinary chunk loading. Existing navigation.generateNewChunks values are preserved; new config defaults to true for autonomous exploration.

Explicit server goto/follow and counted chest take/store tasks are implemented with persistent orders, ordinary permission checks and no item creation. They are not a complete implementation of the original public process APIs.

Revision after build319: bounded descending mining steps, expedition priority over infrastructure, actual crafted-result metadata verification, and recursive acquisition across smelting, gathering and crafting. These are server adaptations; game validation is still required.

Additional AltoClef resource tasks adapted from public CollectWoolTask, ShearSheepTask, CollectMilkTask and CollectEggsTask: color-specific wool from real shearing or crafting, milk using a bucket and natural egg collection while waiting near chickens. Rabbit and magma-cube drop objectives use real combat/loot. Inaccessible remembered workbenches no longer block field workbench placement.

Autonomous ranged fallback: gather actual string, feathers, flint, sticks and arrows to craft bows and ammunition; clear failed gather goals and skip pickups without inventory capacity. Natural chests now honor the Forge right-click event.

Gather subtasks now keep a bounded visited-area history and explore loaded reachable waypoints when no resource mob or liquid is found. Food recovery follows the current expedition rather than a hard radius around the original home. Missing field workbench ingredients are gathered recursively.

Furnace tasks now persist input, expected result, dimension and a UUID ownership mark on the real tile entity. Restore accepts only the matching marked furnace and rejects changed contents. Population restore retains original home and uses only nearby safe recovery positions instead of assigning a new camp. Full runtime validation remains outstanding.

TaskRunner / PathingControlManager: single per-agent chain arbitration now controls navigation and interaction. Combat and emergency food preempt ordinary processes, strategic task owners retain their own state, and ownership changes invalidate old routes. Base fortification cannot queue during expeditions, explicit orders, schematic or furnace tasks. This is not API-compatible with the Fabric originals.

EnsureFreeInventorySlotTask: conservative inventory clearing now uses actual Forge toss events, preserving NBT, modded items, requested ingredients and retained building reserves. Added exact species log collection and a few additional physical crop sources. These are partial adaptations rather than a full API port.

Automatone goal semantics adapted from the supplied source archive: exact block, XZ, Y level, near, two blocks, get-to-block, composite, inverted, axis, retreat and finite strict-direction goals. A* now accepts an arbitrary goal predicate and heuristic. Existing live callers still submit exact block targets; composite/retreat goals are exercised in algorithm tests and available to the server navigation overload. Collision-checked diagonal walk edges are included. The original public Java API, endless strict-direction semantics and full client bindings are not provided.

Live GoalComposite wiring: the bounded server path executor now accepts a goal independent of the snapshot anchor. Resource mining submits all permitted observed mining stances as an OR goal. The successful endpoint is adopted by the resource task; no legacy exact-target fallback is used for generic goals. Other goal forms remain available to the server engine and still require individual live process wiring and validation.

SpongeSchematic (original archive, LGPL) now supports v1/v2 palette/VarInt parsing for compatible full blocks, a limited set of exact pre-flattening aliases, bounded NBT and explicit rejection of unknown blocks/properties. Still additive only; v3, non-full blocks, tile/entity data and exact placement of all orientation states remain unsupported. Field construction is no longer limited by distance from home. Repeated failed schematic placement is bounded.

FillSchematic, ShellSchematic and WallsSchematic mask semantics adapted from the supplied original sources. Generated masks use the same persistent builder, real item supply and bounded dimensions. Selected non-full single-block types are accepted, and exact placement state is preflighted via Forge getStateForPlacement using the observed clicked face, hit position and player orientation. This remains additive only; multi-block and tile entities, generic replace/mask/composite API and unsupported orientations are not equivalent to original BuilderProcess.

End expedition readiness now requires a usable bow and at least 48 real arrows even when a Modular Warfare gun is available. The specialized End task owns dragon movement instead of competing with generic dragon targeting; observed crystals are prioritized, visible crystal positions are sought using bounded safe waypoint searches, and main-island approaches are attempted from the entry platform. Caged crystal tower construction and a successful live dragon run are not yet validated.

Adapted original ConstructNetherPortalBucketTask / PlaceObsidianBucketTask: fallback when no diamond pickaxe, two-layer contained mould, actual vanilla bucket use, actual obsidian formation, confirmed bot-placed temporary block cleanup, persisted in-progress cast and route-mining exclusion. Runtime reachability, fluid behavior, casting in obstructed terrain and completion of an actual Nether trip are not yet validated. Blocked casts intentionally preserve their contents rather than overriding protected terrain.

DeathMenuChain adaptation: dedicated population.autoRespawn setting, durable death count and cooldown, no restoration of pre-death inventory and no repeated starter kit after death. This is server population management rather than client death-screen/reconnect logic. Ordinary server death rules and dropped items remain authoritative; no client UI is ported. Manual administrator spawn is still an explicit override.

Resource acquisition extension: exact/wildcard furnace input and output metadata are persisted, checked against the actual vanilla recipe at insertion and on completion. Shared input/fuel stack is allowed only with at least two items; charcoal is no longer mistaken for mined coal. Recursive vanilla smelting covers additional food, clay, cactus and stone products. Added catalogue entries for legacy sandstone, terracotta, Nether brick, magma blocks and non-default stone variants; additional observed mob drop targets for rabbit foot, ghast tears, shulker shell and guardian drops. Aquatic and aerial combat and the new production routes require live validation. This does not complete the full original task catalogue.
