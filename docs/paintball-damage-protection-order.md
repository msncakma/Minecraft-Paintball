# Paintball damage protection order

WorldGuard 7.0.9 handles Bukkit entity damage at the default `NORMAL` priority and skips cancelled events. Its entity-vs-entity branch fires a `DamageEntityEvent`. When WorldGuard registers first and Paintball also runs at `NORMAL`, WorldGuard can deny the projectile damage and warn the shooter before Paintball cancels the same vanilla damage. [WorldGuard 7.0.9 source, lines 778–797](https://raw.githubusercontent.com/EngineHub/WorldGuard/7.0.9/worldguard-bukkit/src/main/java/com/sk89q/worldguard/bukkit/listener/EventAbstractionListener.java#L778-L797)

Paintball now runs its existing cancellation at `LOWEST`. The victim must still be a player with current lobby membership. The `CUSTOM` exception for non-spectating members and the `VOID` recovery path are preserved. Projectile hit processing still applies Paintball HP separately. Spawn retains global PvP deny and invincibility allow. The Paintball world retains global build deny with no explicit PvP flag.

Run `mvn -Dtest=PlayerDamageProtectionTest test` on the worker. The test uses a fake `NORMAL` protection listener registered first and compares dispatch at the old priority with dispatch at Paintball's declared priority.

After the controlled restart, retest with two real clients. Land a shot on an opposing participant in the same match and confirm Paintball HP drops without the WorldGuard PvP warning. Check that a shot on a spectator leaves their HP intact and that ordinary PvP between nonparticipants in Spawn is still denied.
