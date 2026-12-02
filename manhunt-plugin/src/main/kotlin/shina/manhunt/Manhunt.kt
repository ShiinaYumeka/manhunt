package shina.manhunt

import org.bukkit.Bukkit
import org.bukkit.GameRules
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import shina.manhunt.core.MatchHooks
import shina.manhunt.core.MatchStarter
import shina.manhunt.core.Phase
import shina.manhunt.core.Session
import shina.manhunt.hunter.HunterListener
import shina.manhunt.hunter.HunterLoop
import shina.manhunt.items.Gear
import shina.manhunt.lobby.SettingsMenu
import shina.manhunt.match.MatchFlow
import shina.manhunt.plugin.GlowRefresh
import shina.manhunt.plugin.LifeListener
import shina.manhunt.plugin.ManhuntCommand
import shina.manhunt.plugin.MapReset
import shina.manhunt.plugin.Roster
import shina.manhunt.plugin.StatusBoard
import shina.manhunt.plugin.TeamGlow
import shina.manhunt.plugin.UseListener
import shina.manhunt.progress.Progress
import shina.manhunt.progress.ProgressListener
import shina.manhunt.runner.DamageListener
import shina.manhunt.runner.Runner
import shina.manhunt.runner.RunnerListener
import shina.manhunt.runner.refreshMedicines
import shina.manhunt.world.Hut
import shina.manhunt.world.WorldRules
import java.util.UUID

class Manhunt : JavaPlugin() {
    private lateinit var board: StatusBoard

    override fun onEnable() {
        MapReset.cleanup(this)
        val session = Session()
        session.onMedicinesPlaced = { refreshMedicines(session) }
        server.worlds.forEach { it.setGameRule(GameRules.LOCATOR_BAR, false) }
        board = StatusBoard(session)
        val glowView = TeamGlow(this)
        val glow = GlowRefresh(this, session, glowView)
        val hut = Hut(this)
        val match = MatchFlow(this, session, hut, glow)
        lateinit var progress: Progress
        val hunter = HunterLoop(session, glow) { player, id -> progress.award(player, id) }
        progress = Progress(this, session, match, glow)
        val runner = Runner(session, match, board) { hunter.restoreHealth() }
        val world = WorldRules(this, session, hut) { player, id -> progress.award(player, id) }
        lateinit var lobby: SettingsMenu
        val roster = Roster(session, match, hunter, progress, glow, board) { lobby }
        val hooks = hooks(session, glow, hunter, progress) { lobby }
        lobby = SettingsMenu(session, roster, MatchStarter { match.start(hooks) }, {
            MapReset.request(this, Bukkit.getConsoleSender())
        })
        progress.install()
        world.start()
        server.scheduler.runTask(this, Runnable {
            hut.preload()
            server.worlds.forEach { hut.ensure(it) }
        })
        registerCommand("manhunt", "猎人游戏", ManhuntCommand(this, session, roster, lobby, hunter, progress))
        server.pluginManager.registerEvents(world, this)
        server.pluginManager.registerEvents(DamageListener(session, runner, match, world, world), this)
        server.pluginManager.registerEvents(RunnerListener(this, session, runner), this)
        server.pluginManager.registerEvents(HunterListener(hunter), this)
        server.pluginManager.registerEvents(ProgressListener(session, progress, glow), this)
        server.pluginManager.registerEvents(lobby, this)
        server.pluginManager.registerEvents(UseListener(session, lobby, hunter, runner, progress), this)
        server.pluginManager.registerEvents(LifeListener(this, session, lobby, hunter, match, board, glow), this)
        server.pluginManager.registerEvents(glow, this)
        server.scheduler.runTaskTimer(this, Runnable { clock(session, lobby, runner, progress, match, hunter, board) }, 20L, 20L)
        server.scheduler.runTaskTimer(this, Runnable { glow.refresh() }, 4L, 4L)
    }

    override fun onDisable() {
        if (::board.isInitialized) board.hide()
    }

    private fun hooks(
        session: Session,
        glow: GlowRefresh,
        hunter: HunterLoop,
        progress: Progress,
        lobby: () -> SettingsMenu,
    ): MatchHooks = object : MatchHooks {
        override fun closeLobby() {
            lobby().closeAll()
            lobby().abandonCountdown()
        }

        override fun syncStars() = lobby().syncStars()

        override fun onEnded() = lobby().endSession()

        override fun warmVillages(ids: List<UUID>) {
            val pending = ids.toMutableList()
            server.scheduler.runTaskTimer(this@Manhunt, { task ->
                if (session.phase != Phase.COUNTDOWN && session.phase != Phase.PLAYING) {
                    task.cancel()
                    return@runTaskTimer
                }
                val id = pending.removeFirstOrNull() ?: run {
                    task.cancel()
                    return@runTaskTimer
                }
                val player = Bukkit.getPlayer(id) ?: return@runTaskTimer
                progress.retargetCompass(player, "village", skipCurrent = false, announce = false)
            }, 1L, 5L)
        }

        override fun placeXp(inventory: org.bukkit.inventory.Inventory, bank: Int) {
            Gear.placeXpButtons(inventory, bank)
        }

        override fun giveOpeningKit(player: Player) {
            player.inventory.addItem(Gear.runnerCompass())
            Gear.giveToBackpack(player, Gear.rallyItem())
            if (session.runnerChestEnabled) player.inventory.addItem(Gear.runnerChest())
            progress.award(player, "start")
        }

        override fun beginRespawn(player: Player, opening: Boolean) {
            hunter.beginRespawn(player, opening)
        }

        override fun refreshGlow() = glow.refreshSoon()

        override fun routeDistances(player: Player) = progress.reportRouteDistances(player)
    }

    private fun clock(
        session: Session,
        lobby: SettingsMenu,
        runner: Runner,
        progress: Progress,
        match: MatchFlow,
        hunter: HunterLoop,
        board: StatusBoard,
    ) {
        lobby.tick()
        if (session.phase != Phase.PLAYING) {
            board.refresh()
            return
        }
        val now = System.currentTimeMillis()
        runner.remember()
        runner.markEarly(now)
        for (player in session.livingRunners()) {
            val pulse = runner.pulse(player, now)
            for (id in pulse.awards) progress.award(player, id)
            if (pulse.removed) continue
            progress.scan(player)
            progress.tickCompass(player)
        }
        if (session.fullIron && !session.nether && session.route == null) match.promptRoute()
        runner.downAndRescue(now)
        hunter.tick(now)
        runner.heal(now)
        board.refresh()
    }
}
