# LagWatch

When TPS drops, LagWatch saves a snapshot of the busiest chunks, entities and plugins so you can find the cause later.

## Installation

1. Download `LagWatch-1.0.0.jar` and drop it into your server's `plugins/` folder.
2. Start (or restart) the server. `plugins/LagWatch/config.yml` is created on first start.
3. Edit the config if you want, then run `/lagwatch reload` or restart.

**Requirements:** Paper (or a Paper fork such as Purpur/Pufferfish) **1.21.x**, Java 21+. No other plugins are required. Folia is not supported.

## What it does

Lag is hard to catch because it is over by the time you log in. LagWatch watches TPS and, when it stays below your threshold, saves a text snapshot to `plugins/LagWatch/snapshots/` containing:

- per-world chunk, entity, tile-entity and player counts,
- the busiest chunks (with entity and tile-entity breakdowns),
- the most common entity and tile-entity types,
- online players,
- plugins with the most scheduled tasks (a hint only; use `/spark profiler` for proof).

Staff with `lagwatch.admin` get a chat alert and can teleport straight to the laggy chunks.

## Commands

| Command | What it does |
|---|---|
| `/lagwatch` | Current TPS and MSPT, plus settings |
| `/lagwatch now` | Take a snapshot immediately |
| `/lagwatch last` | Show the most recent snapshot |
| `/lagwatch tp <number>` | Teleport to chunk number `n` from the last snapshot |
| `/lagwatch reload` | Reload `config.yml` |

## Permissions

| Permission | Default | Description |
|---|---|---|
| `lagwatch.admin` | op | Use `/lagwatch` and receive lag alerts |

## Configuration

```yaml
tps-threshold: 15.0      # snapshot when TPS stays below this...
trigger-seconds: 10      # ...for this many seconds in a row
cooldown-minutes: 5      # minimum time between automatic snapshots
top-chunks: 10           # how many busy chunks to list
use-spark: true          # use spark's TPS/MSPT numbers if spark is installed
```

## FAQ

**Do I need spark?** No. LagWatch uses Paper's built-in tick data. If [spark](https://spark.lucko.me/) is present its TPS/MSPT numbers are used instead.

**Does it lower my TPS?** A snapshot is a short one-off scan. It never runs while TPS is healthy.

**Where are snapshots?** `plugins/LagWatch/snapshots/<date>.txt`

## Support, source and licence

- Authors: MaxJumper_ and Casual_DAViD
- Licence: MIT (see `LICENSE`). Source: https://github.com/Maxjumper940/LagWatch
- Found a bug? Open an issue on the project's Issues link, with your server version and the console error.

## Build

```
mvn package
```

The jar is written to `target/`.
