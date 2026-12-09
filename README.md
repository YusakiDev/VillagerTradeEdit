# VillagerTradeEdit

VillagerTradeEdit lets administrators curate villager trades safely on modern Paper and Folia servers. The plugin focuses on Folia-friendly scheduling, per-player trade sessions, and built-in safeguards against vanilla discount exploits.

## Supported Software Versions
- Paper 26.1 – 26.3
- Purpur 26.1 – 26.3
- Folia 26.1 – 26.3
- Canvas 26.1 – 26.3

For 1.21.x servers, use VillagerTradeEdit 1.4.10 instead (see the `mc-1.21` branch and the `v1.4.10` tag).

## Features
- Summon plugin-managed "static" villagers that stay centered, invulnerable, and collidable-free.
- Shift-right-click managed villagers to open the editor; normal right-click opens an individualized merchant window so multiple players can trade simultaneously.
- Configure per-villager trade permissions, professions, names (MiniMessage or legacy colors), and paginated trade recipes.
- Neutralizes Hero of the Village, reputation, and demand discounts only on managed villagers while preserving vanilla behavior for others.
- Automatically saves trade changes on inventory close and rehydrates villagers as chunks load.
- Advanced mode (off by default): limit any trade to a number of uses that restocks over time, per player or shared by everyone, with live stock and a restock countdown in the trade window. See [Trade limits](#trade-limits-advanced-mode).
- Built with FoliaLib to keep every villager interaction region-thread safe.

## Requirements
- A compatible YskLib plugin jar (`>= 1.9.0`) installed alongside VillagerTradeEdit.
- Java 25 runtime.
- Paper, Purpur, Folia, or Canvas server 26.1 – 26.3.

## Installation
1. Download or build the latest `VillagerTradeEdit-<version>.jar` (see building instructions below).
2. Place the jar in your server's `plugins/` directory.
3. Ensure `YskLib-1.9.0.jar` (or newer) is also present in `plugins/`.
4. Restart or start the server.

## Building from Source
1. Obtain `YskLib-1.9.0.jar` locally and update the `systemPath` in `pom.xml` if your path differs from the default.
2. Run `mvn paper-nms:init` once; it builds the Paper internals dependency into your local Maven repository.
3. Run `mvn clean package` to produce a shaded jar in `target/`.
4. Copy the generated jar to your server's `plugins/` directory.

## Commands and Interactions
- `/vte` – Shows plugin information and usage hints.
- `/vte summon` – Spawns a managed static villager in front of the player.
- `/vte reload` – Reloads the plugin configuration.
- Right-click a managed villager – Opens your personal trading menu respecting any per-villager permission.
- Shift-right-click a managed villager – Opens the trade editor GUI.

### Permissions
- `villagertradeedit.command` – Required for any `/vte` subcommand.
- `villagertradeedit.command.summon` – Allows `/vte summon`.
- `villagertradeedit.command.reload` – Allows `/vte reload`.
- `villagertradeedit.open` – Allows opening the editor via shift-right-click.

## Trade limits (advanced mode)
Off by default. Set `advanced-mode: true` in `config.yml`, then run `/vte reload` in game. With it off, trades work exactly as before.

### Setting a limit
1. Shift-right-click a managed villager to open the editor. Advanced mode adds a **Limit** button under each trade column: gray dye when the trade has no limit, a clock when it does.
2. Click it to open that trade's **Trade limit** menu:
   - **Uses**: how many times the trade can be bought before it sells out. Click, then type a number in chat; `0` removes the limit.
   - **Restock**: how long until the stock refills, counted from the first purchase after a restock. Click, then type `30m`, `1h`, `2d` or `never`.
   - **Who**: click to switch between *each player* (every player has their own uses) and *everyone shares* (one stock for all players).
3. Click **Done** to go back to the editor, then close it to save.

For example, Uses `3`, Restock `1d`, Who *each player* lets every player buy that trade 3 times a day.

Stock is saved in `plugins/VillagerTradeEdit/stock.yml` and survives restarts. Changing a villager's trades or limits resets its counters.

### What players see
Hovering a limited trade shows how many uses are left and when it restocks, for example `2 of 3 left` and `Restocks in 4h 12m`; shared trades add `Shared by all players`. The countdown ticks while the window is open, and the window updates as players buy, sell out and restock, without closing. A sold-out trade shows the vanilla red ✕ until it restocks. Bought items keep their normal text.

### Changing the text
The stock lines are messages under `messages` in `config.yml`. Leave one empty (`""`) to hide that line.

| Message | Default | Shown when |
|---|---|---|
| `stockLeft` | `&e{left} of {max} left` | uses are left |
| `stockSoldOut` | `&cSold out` | none are left |
| `stockRestocksIn` | `&7Restocks in {time}` | a restock is counting down |
| `stockRestocksAfterFirstBuy` | `&7Restocks {time} after the first buy` | nothing has been bought since the last restock |
| `stockNoRestock` | `&7Doesn't restock` | Restock is `never` |
| `stockShared` | `&8Shared by all players` | Who is *everyone shares* |

`{time}` looks like `45s`, `4m 12s`, `4h 12m` or `1d 3h`.

### Placeholders
With [PlaceholderAPI](https://placeholderapi.com) 2.12.3 or newer installed (older versions don't load on 26.x), for holograms, scoreboards and signs:
- `%vte_stock_<id>_<trade>%` – Uses left, like `1/2`.
- `%vte_restock_<id>_<trade>%` – Time until it restocks, like `4m 12s`; `ready` when nothing is used up; `never` when it doesn't restock.

`<id>` is the villager's number from `/vte list` (`#2` → `2`). `<trade>` is the trade's position, counting from 1: top to bottom in the trade window, left to right in the editor. For example, `%vte_stock_2_3%` is the third trade of villager #2. Trades set to *each player* show the viewing player's stock. Placeholders are empty for trades without a limit, and for a villager that hasn't loaded since the server started.

## Configuration
The first run creates `plugins/VillagerTradeEdit/config.yml` with:
- `debug` – Verbosity level (0 = severe only, 1 = warn+, 2 = info+, 3 = debug+).
- `version` – Internal config schema indicator; do not change manually.
- `enabled-worlds` – Worlds where the plugin may operate.
- `advanced-mode` – Off by default. Turns on trade limits; see [Trade limits](#trade-limits-advanced-mode).
- `messages.*` – Chat prefix and messages used by YskLib, including the `stock*` lines shown on limited trades.

Update the configuration, then use `/vte reload` to apply changes.

## Support
Open an issue or discussion on GitHub if you encounter problems, have feature requests, or would like to contribute.

## License
VillagerTradeEdit is distributed under the GNU General Public License v3.0. See [`LICENSE`](LICENSE) for full terms.
