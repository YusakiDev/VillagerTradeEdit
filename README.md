# VillagerTradeEdit

VillagerTradeEdit lets administrators curate villager trades safely on modern Paper and Folia servers. The plugin focuses on Folia-friendly scheduling, per-player trade sessions, and built-in safeguards against vanilla discount exploits.

## Supported Software Versions
- Paper 26.1.x
- Purpur 26.1.x
- Folia 26.1.x
- Canvas 26.1.x

For 1.21.x servers, use VillagerTradeEdit 1.4.10 instead (see the `mc-1.21` branch and the `v1.4.10` tag).

## Features
- Summon plugin-managed "static" villagers that stay centered, invulnerable, and collidable-free.
- Shift-right-click managed villagers to open the editor; normal right-click opens an individualized merchant window so multiple players can trade simultaneously.
- Configure per-villager trade permissions, professions, names (MiniMessage or legacy colors), and paginated trade recipes.
- Neutralizes Hero of the Village, reputation, and demand discounts only on managed villagers while preserving vanilla behavior for others.
- Automatically saves trade changes on inventory close and rehydrates villagers as chunks load.
- Advanced mode (off by default): limit any trade to N uses per interval, counted per player (`local`) or shared by everyone (`global`); sold-out trades restock automatically.
- Built with FoliaLib to keep every villager interaction region-thread safe.

## Requirements
- A compatible YskLib plugin jar (`>= 1.9.0`) installed alongside VillagerTradeEdit.
- Java 25 runtime.
- Paper, Purpur, Folia, or Canvas server 26.1.x.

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
- Advanced mode only: click the clock/dye under a trade column in the editor – Opens that trade's limit menu: **Uses** (type a number, 0 = no limit), **Restock** (type `30m`, `1h`, `2d` or `never`) and **Who** (click to switch between each player and everyone sharing one stock). Changing a villager's trades or limits resets its stock counters.
- Advanced mode only: hover a limited trade's output to see how many uses are left and when it restocks. Bought items keep their original item text. The wording and colors are the `stock*` keys under `messages` in `config.yml`; leave one empty (`""`) to hide that line.

### Permissions
- `villagertradeedit.command` – Required for any `/vte` subcommand.
- `villagertradeedit.command.summon` – Allows `/vte summon`.
- `villagertradeedit.command.reload` – Allows `/vte reload`.
- `villagertradeedit.open` – Allows opening the editor via shift-right-click.

### Placeholders
With [PlaceholderAPI](https://placeholderapi.com) 2.12.3 or newer installed (older versions don't load on 26.x) and advanced mode on, for holograms, scoreboards and signs:
- `%vte_stock_<id>_<trade>%` – Uses left, like `1/2`.
- `%vte_restock_<id>_<trade>%` – Time until it restocks, like `4m 12s`; `ready` when nothing is used up; `never` when it doesn't restock.

`<id>` is the villager number from `/vte list` and `<trade>` counts from 1. Trades set to each player show the viewing player's stock. Placeholders are empty for trades without a limit, and for a villager that hasn't loaded since the server started.

## Configuration
The first run creates `plugins/VillagerTradeEdit/config.yml` with:
- `debug` – Verbosity level (0 = severe only, 1 = warn+, 2 = info+, 3 = debug+).
- `version` – Internal config schema indicator; do not change manually.
- `enabled-worlds` – Worlds where the plugin may operate.
- `advanced-mode` – Off by default. Turns on per-trade limits and the limit row in the editor.
- `messages.*` – Chat prefix and localized messages used by YskLib.

Update the configuration, then use `/vte reload` to apply changes.

## Support
Open an issue or discussion on GitHub if you encounter problems, have feature requests, or would like to contribute.

## License
VillagerTradeEdit is distributed under the GNU General Public License v3.0. See [`LICENSE`](LICENSE) for full terms.
