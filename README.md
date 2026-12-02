![Imgur](https://i.imgur.com/6mZ64Jn.png)

Minecraft Paintball is a fast paced shooter game where 2 teams battle each other with paintball guns. Players who get painted from helmet to boots are stunned and must hope for team mates to revive them with one of their 3 water bombs. The team with the last players standing wins.

[![asdf](https://i.imgur.com/20UGlyQ.png)](https://www.youtube.com/watch?v=9hdtzApqch0)

## Download

You can download the latest version of the plugin here:  
https://www.spigotmc.org/resources/minecraft-paintball.109438/

## ZurnaCraft fork

- `/pb start [lobby]` keeps team preferences. `/pb start [lobby] --random` ignores preferences and randomly balances teams for that round only. Automatic rounds still use the normal rules.
- During a match the sidebar shows both teams’ remaining players and the top three by eliminations (fewer deaths break ties). The full result is announced at the end.
- Once the arena is ready, late arrivals can join as invisible spectators if the lobby has room. At round end you return to the configured exit spawn if it is in the world you joined from, or to your original position otherwise; run `/pb join <lobby>` to play again. Use `/pb leave` to exit early.
- Team colors use the match scoreboard and chat formatting. Servers that override tab-list names need to check their TAB configuration separately.

## Player recovery and arena cleanup

Place the lobby and its arena team spawns in the same world. Players travel there using the server's normal world navigation before running `/pb join <lobby>`. Paintball blocks cross-world teleports and portals while it owns the session inventory. The plugin keeps one inventory snapshot per player and has no integration with other plugins' inventory stores.

Paintball writes a UUID-named snapshot under `backups/inventory/` before admission changes the player's state. Leave, disconnect, and lobby closure attempt a synchronous restore. If the return teleport is cancelled or the restore fails, the player leaves the Paintball roster and the backup remains. Use `/pb leave` to retry. If the original world is loaded and you are already in it, use `/pb leave --here` to recover at your current location without a teleport. Recover before collecting new items because the snapshot replaces the current inventory. Existing name-prefixed backups work when there is one matching file. Backups without a recorded origin use their legacy exit and cannot use `--here`.

A round reserves its arena through results and cleanup. Paintball records the reservation in `backups/arenas/`. If a schematic paste fails or the server stops before the reset finishes, the arena stays unavailable across plugin loads. Correct the cause and run `/pb arena reset <arena>` with `paintball.configure` to retry. The arena becomes selectable only after the paste succeeds and the reservation marker is removed. A running round cannot be reset with this command.

See the [remaining implementation checklist](docs/implementation-checklist.md) for planned features and client verification.

## Contributing

Any contributions you make are **greatly appreciated**.

If you have a suggestion that would make this better, please fork the repo and create a pull request. You can also simply open an issue with the tag "enhancement".
Don't forget to give the project a star! Thanks again!

1. Fork the Project
2. Create your Feature Branch (`git checkout -b feature/AmazingFeature`)
3. Commit your Changes (`git commit -m 'Add some AmazingFeature'`)
4. Push to the Branch (`git push origin feature/AmazingFeature`)
5. Open a Pull Request
