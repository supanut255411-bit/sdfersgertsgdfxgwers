# VexPad

Spawn pads for VexBot 3.2.5 (Minecraft 1.21.11, Fabric). A **pad** is a named group of spawn
spots that keeps a set number of bots alive: when a bot dies or leaves, a replacement spawns after a delay you choose.
Each pad can put its bots in a VexBot **team**, give them **kits**, and hide their join / leave / death chat messages.

```
/vexbot vexpad set Arena 4 100 10s Red tank,archer
                   │    │ │   │   │   └─ kits (saved kit names, shared kit codes, or "random")
                   │    │ │   │   └──── VexBot team ("none" for no team)
                   │    │ │   └──────── respawn delay after a bot dies (10, 10s, 1m30s, 20t)
                   │    │ └──────────── bots the pad keeps alive
                   │    └────────────── pads = spawn spots (laid out in a grid around you)
                   └─────────────────── pad name
```

Server-side only. Clients do not need VexPad (all command arguments are vanilla types).

## Build

VexBot is not on Maven, so you supply the jar.

1. Install JDK 21 and Gradle 9.2+ (`gradle wrapper --gradle-version 9.2.1` creates the wrapper).
2. Copy `vexbot-3.2.5+mc1.21.11.jar` into `libs/`. It is only compiled against; it is **not** bundled.
3. `gradle build` → `build/libs/vexpad-1.0.0.jar`
4. Put that jar in your server's `mods/` folder next to VexBot and Fabric API.

`gradle selfTest` (or `scripts/selftest.sh`, which only needs a JDK) runs the engine tests without Minecraft.

## Commands

All need game-master permission (op level 2). `<pad>` tab-completes.

| Command | What it does |
|---|---|
| `set <pad> <pads> <bots> [delay] [team\|none] [kits\|none]` | Create a pad at your position, or update an existing one (also moves it to you). Omitted options keep their current value (defaults for a new pad: delay 5s, no team, no kits). |
| `list` / `info <pad>` / `status` | Overview, details of one pad (bots by state, last problem), and plugin health. |
| `enable <pad>` / `disable <pad>` | A disabled pad spawns nothing new; its existing bots stay. |
| `remove <pad>` | Delete the pad and despawn its bots. |
| `kill <pad>` | Despawn all its bots now; they come back after the delay. |
| `refill <pad>` | Skip the delay for every empty slot. |
| `bots <pad> <n>` | Change how many bots are kept alive (shrinking despawns the highest-numbered bots). |
| `pads <pad> <n>` / `spacing <pad> <blocks>` | Number of spawn spots / distance between them. |
| `delay <pad> <time>` | Respawn delay. Accepts `10`, `10s`, `1m30s`, `500ms`, `20t`, `2h`. |
| `team <pad> <team\|none>` | Set the VexBot team; current bots are moved too. A missing team is created (configurable). |
| `kits <pad> <a,b,c\|random\|none>` | Kits for new spawns. `random` = VexBot random gear. |
| `kitmode <pad> random\|rotate` | `random`: random kit per spawn. `rotate`: bot *N* always gets kit *N mod count*, for a fixed squad mix. |
| `join <pad> show\|hide` | Hide or show the "X joined the game" message of this pad's bots. |
| `leave <pad> show\|hide` | Same for "X left the game". |
| `death <pad> show\|hide` | Same for death messages **of the pad's bots** (when a bot is the victim). |
| `rename <pad> <new>` | Rename the pad. Bot names do not change. |
| `prefix <pad> <prefix>` | Change the bot name prefix (bots are `<prefix>_1`, `<prefix>_2`, …). Despawns and refills. |
| `move <pad> [x y z]` | Move the pad (to you, or to coordinates). Bots already online stay where they are. |
| `tp <pad>` | Teleport yourself to the pad. |
| `removedead <pad> true\|false` | Whether to clean up dead bots that stay online (default true; see below). |

## How it works

* A pad of *N* bots has *N* slots. Slot *i* always owns the bot named `<prefix>_<i+1>`.
* Every 5 ticks the pad **looks at what exists** (alive / dead / joining / absent) and reacts. It does not rely on
  death events, so a restart, a manual `/vexbot spawn`, or a missed event can't desync it.
* A bot that dies and leaves starts the respawn delay immediately. A bot that dies but **stays online** is removed after
  2 s (`deadGraceTicks`) so the slot can respawn; the delay is still counted from the moment of death.
* Spawns are **throttled** (default: 2 per cycle, at most 6 joins in flight) and go through VexBot's own spawn queue, so
  a 100-bot pad fills over a few seconds instead of freezing the server. Pads share the budget round-robin.
* Bots that already exist when the server starts (VexBot restores its own) are **adopted**, never duplicated.
  Pads start running 10 s after server start to let VexBot finish first.
* A refused spawn (bad kit, banned name, …) backs off 5 s, 10 s, 15 s … instead of retrying every tick; the reason is
  shown by `info` and logged (rate-limited). A spawn that never produces a bot is abandoned after 30 s and retried.
* If a real player is using a bot's name, that slot waits until the name is free (logged once).
* Extra bots on one spot fan out in a spiral so they don't spawn inside each other.

**Teams and kits.** The pad only assigns membership. Everything a VexBot team controls — difficulty, targeting, tactics,
skin, name tag, behaviour toggles — is configured with VexBot's normal `/vexbot team …` commands and applies to the
pad's bots automatically. Kits are resolved the same way VexBot resolves them (saved kit name, ender-chest kit, shared
kit code), with tab-completion.

**Messages.** Hiding works by dropping the matching chat broadcasts for names in a pad. Defaults for a new pad:
join hidden, leave hidden, death shown. Pad bot names are matched exactly, so `Arena_1` never hides `Arena_10`.

## Files

* `config/vexpad.json` — global limits and throttle (written with all defaults on first start). Edit and restart.
  `maxBotsPerPad` 300, `maxTotalBots` 500, `maxPads` 50, `maxSpawnsPerCycle` 2, `maxPendingSpawns` 6,
  `checkIntervalTicks` 5, `startupDelayTicks` 200, `createMissingTeams` true, `useSpawnQueue` true, …
  Hard limit is 999 bots per pad (names must fit `<prefix>_<n>` in 16 characters).
* `<world>/vexpad/pads.json` — the pads of that world. Saved automatically; a corrupt file is kept as `pads.json.broken`.

## What has and hasn't been verified

Verified here:

* **The engine** (`vexpad.core`: slots, respawn timing, throttling, adoption, backoff, resizing, message filter, name/time
  parsing, layout) is plain Java with **185 automated checks** against a fake VexBot, including a randomised soak test
  with constant killing. Run `scripts/selftest.sh`.
* **Every VexBot method VexPad calls** (25 of them) was checked against the exact names and JVM descriptors in your
  `VexBot-3.2.5-Source-Reconstruction` archive.
* The Minecraft-facing code compiles cleanly against stubs of the APIs it uses, so it is free of ordinary Java errors.

**Not** verified, because Minecraft, Fabric and the real VexBot jar couldn't be built in the environment this was written in:

* It has **never been run in a game**, and the Minecraft glue was **not compiled against the real 1.21.11 jars**.
* The VexBot reconstruction contains signatures but no method bodies, so these are *inferred from names and shapes*:
  * the last `String` of `BotManager.queueSpawn/spawn` is a **dimension id** (it matches VexBot's own `SpawnPlacement.dimensionId`);
  * `setPendingKit` before spawning applies the kit when the bot joins (how VexBot's own team mass-spawn seems to work);
  * `TeamManager.addBotsToTeam` is idempotent and works for bots that aren't online yet.
* The chat hook targets `PlayerList.broadcastSystemMessage(Component, boolean)` — the same method VexBot's own
  `PlayerListJoinMessageMixin` hooks. `/vexbot vexpad status` shows whether it is receiving broadcasts.

### First-run checklist

1. `/vexbot vexpad set Test 1 3 5s` — three bots appear at your feet within a few seconds. `status` shows "running".
2. Kill one: it should be replaced ~5 s later. `info Test` shows the counts.
3. `/vexbot vexpad join Test show` then `hide` and kill/respawn once — chat should follow. If `status` says
   "no broadcasts seen" after bots joined, the mixin target didn't match; everything else still works.
4. `/vexbot vexpad set Test 1 3 5s MyTeam mykit` with a real team and kit, and check the bots' gear and team.
5. If the bots spawn in the wrong dimension, the `String` assumption above is wrong — it's isolated in
   `VexBotBackend.spawn`.

### If `gradle build` fails

The likely friction points are 1.21.11's renamed Minecraft APIs (all in `vexpad/mc/PadCommand.java` and `PlayerListMessageMixin`):

* `Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)` — the 1.21.11 form. Alternative:
  `source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)`.
* `ServerLevel#dimension().identifier()` — was `.location()` before 1.21.11.
* `CommandSourceStack#getRotation()`, `Vec3Argument.getVec3`, `Commands#performPrefixedCommand`.

VexBot-side changes (a different VexBot version) only ever need edits in `VexBotBackend.java`. VexPad declares
`"vexbot": "~3.2.5"` so it refuses to load against a different minor version instead of misbehaving.

## Licence

VexPad's own code is MIT. VexBot is a separate mod under its own licence and is not included.
