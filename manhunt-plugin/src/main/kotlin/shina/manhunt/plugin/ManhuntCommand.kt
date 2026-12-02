package shina.manhunt.plugin

import io.papermc.paper.command.brigadier.BasicCommand
import io.papermc.paper.command.brigadier.CommandSourceStack
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import shina.manhunt.core.Phase
import shina.manhunt.core.Role
import shina.manhunt.core.Rule
import shina.manhunt.core.Session
import shina.manhunt.hunter.HunterLoop
import shina.manhunt.lobby.SettingsMenu
import shina.manhunt.progress.Progress

class ManhuntCommand(
    private val plugin: JavaPlugin,
    private val session: Session,
    private val roster: Roster,
    private val lobby: SettingsMenu,
    private val hunter: HunterLoop,
    private val progress: Progress,
) : BasicCommand {
    override fun execute(stack: CommandSourceStack, args: Array<String>) {
        val sender = stack.sender
        when (args.getOrNull(0)) {
            "reset" -> {
                MapReset.request(plugin, sender)
                return
            }
            "role" -> {
                setRole(sender, args.getOrNull(1), args.getOrNull(2))
                return
            }
            "respawn" -> {
                setRespawn(sender, args.getOrNull(1))
                return
            }
            "reserve" -> {
                setReserve(sender, args.getOrNull(1))
                return
            }
            "option" -> {
                option(sender, args.getOrNull(1), args.getOrNull(2))
                return
            }
            "event" -> {
                event(sender, args.getOrNull(1), args.getOrNull(2))
                return
            }
            "start" -> {
                lobby.forceStart(sender)
                return
            }
            "list" -> {
                if (sender !is Player) {
                    sender.sendMessage("只能由玩家使用。")
                    return
                }
                list(sender)
                return
            }
        }
        if (sender !is Player) {
            if (args.isEmpty()) help(sender) else sender.sendMessage("只能由玩家使用。")
            return
        }
        when (args.getOrNull(0)) {
            "join" -> roster.join(sender, args.getOrNull(1) ?: "")
            "leave" -> roster.leave(sender)
            "route" -> progress.chooseRoute(sender, args.getOrNull(1))
            "xp" -> hunter.xp(sender, args.getOrNull(1))
            "chest" -> hunter.openChest(sender)
            "settings" -> {
                if (session.phase != Phase.LOBBY && session.phase != Phase.ENDED) sender.sendMessage(Component.text("现在不能打开面板。").color(NamedTextColor.RED))
                else lobby.open(sender)
            }
            else -> help(sender)
        }
    }

    private fun help(sender: CommandSender) {
        sender.sendMessage("/manhunt join|leave|respawn|reserve|list|start|route|xp|chest|event|option|settings|reset|role")
        sender.sendMessage("route、xp、chest 是对局中的指令。")
    }

    private fun canEdit(sender: CommandSender): Boolean {
        if (sender is Player && !sender.isOp) {
            sender.sendMessage(Component.text("只有管理员可以修改设置。").color(NamedTextColor.RED))
            return false
        }
        return true
    }

    private fun event(sender: CommandSender, raw: String?, state: String?) {
        val rule = Rule.from(raw)
        if (rule == null) {
            sender.sendMessage(session.rules.entries.joinToString("，") { "${it.key.label}${if (it.value) "开" else "关"}" })
            sender.sendMessage("/manhunt event hunt|combat|fire|lock on|off")
            return
        }
        val enabled = when (state) {
            "on", "开" -> true
            "off", "关" -> false
            else -> {
                sender.sendMessage("/manhunt event ${rule.id} on|off")
                return
            }
        }
        if (!canEdit(sender)) return
        lobby.commitRule(rule, enabled)
    }

    private fun option(sender: CommandSender, raw: String?, state: String?) {
        if (raw == null) {
            sender.sendMessage("逃生仓库${if (session.runnerChestEnabled) "开" else "关"}，金疮药${if (session.medicineEnabled) "开" else "关"}")
            sender.sendMessage("/manhunt option chest|medicine on|off")
            return
        }
        val enabled = when (state) {
            "on", "开" -> true
            "off", "关" -> false
            else -> {
                sender.sendMessage("/manhunt option $raw on|off")
                return
            }
        }
        if (raw != "chest" && raw != "medicine") {
            sender.sendMessage("/manhunt option chest|medicine on|off")
            return
        }
        if (!canEdit(sender)) return
        if (session.phase != Phase.LOBBY) {
            sender.sendMessage(Component.text("游戏已经开始，不能修改。").color(NamedTextColor.RED))
            return
        }
        when (raw) {
            "chest" -> lobby.commitChest(enabled)
            "medicine" -> lobby.commitMedicine(sender, enabled)
        }
    }

    private fun setRole(sender: CommandSender, name: String?, team: String?) {
        if (sender is Player && !sender.isOp) {
            sender.sendMessage("只有管理员可以更改他人身份。")
            return
        }
        val role = when (team) {
            "hunter" -> Role.HUNTER
            "runner" -> Role.RUNNER
            "spectator" -> Role.SPECTATOR
            else -> {
                sender.sendMessage("/manhunt role <玩家> hunter|runner|spectator")
                return
            }
        }
        val target = name?.let { Bukkit.getPlayerExact(it) }
        if (target == null) {
            sender.sendMessage("找不到在线玩家。")
            return
        }
        roster.assign(target, role)
        val label = when (role) {
            Role.HUNTER -> "猎人"
            Role.RUNNER -> "逃生"
            Role.SPECTATOR -> "旁观"
        }
        sender.sendMessage("已将 ${target.name} 设为$label。")
        if (sender != target) target.sendMessage(Component.text("你被设为$label。").color(NamedTextColor.GREEN))
    }

    private fun setRespawn(sender: CommandSender, raw: String?) {
        if (!canEdit(sender)) return
        if (session.phase != Phase.LOBBY) {
            sender.sendMessage(Component.text("游戏已经开始，不能修改。").color(NamedTextColor.RED))
            return
        }
        val seconds = raw?.toIntOrNull()
        if (seconds == null || seconds < 1) {
            sender.sendMessage("/manhunt respawn <秒>")
            return
        }
        lobby.commitRespawn(seconds)
    }

    private fun setReserve(sender: CommandSender, raw: String?) {
        if (!canEdit(sender)) return
        if (session.phase != Phase.LOBBY) {
            sender.sendMessage(Component.text("游戏已经开始，不能修改。").color(NamedTextColor.RED))
            return
        }
        val amount = raw?.toIntOrNull()
        if (amount == null || amount < 1) {
            sender.sendMessage("/manhunt reserve <点数>")
            return
        }
        lobby.commitReserve(amount)
    }

    private fun list(player: Player) {
        val names = session.roles.entries.groupBy({ it.value }, { Bukkit.getOfflinePlayer(it.key).name ?: it.key.toString() })
        player.sendMessage("猎人：${names[Role.HUNTER]?.joinToString().orEmpty()}")
        player.sendMessage("逃生：${names[Role.RUNNER]?.joinToString().orEmpty()}")
        player.sendMessage("旁观：${names[Role.SPECTATOR]?.joinToString().orEmpty()}")
        player.sendMessage("复活 ${session.respawnSeconds} 秒，备用血 ${session.reserveMax}")
        player.sendMessage("逃生仓库${if (session.runnerChestEnabled) "开" else "关"}，金疮药${if (session.medicineEnabled) "开" else "关"}")
        player.sendMessage(Rule.entries.joinToString("，") { "${it.label}${if (session.enabled(it)) "开" else "关"}" })
    }

    override fun suggest(stack: CommandSourceStack, args: Array<String>): List<String> {
        if (args.size == 1) return listOf("join", "leave", "respawn", "reserve", "list", "start", "route", "xp", "chest", "event", "option", "settings", "reset", "role").filter { it.startsWith(args[0]) }
        if (args.size == 2 && args[0] == "option") return listOf("chest", "medicine").filter { it.startsWith(args[1]) }
        if (args.size == 3 && args[0] == "option") return listOf("on", "off").filter { it.startsWith(args[2]) }
        if (args.size == 2 && args[0] == "event") return Rule.entries.map { it.id }.filter { it.startsWith(args[1]) }
        if (args.size == 3 && args[0] == "event") return listOf("on", "off").filter { it.startsWith(args[2]) }
        if (args.size == 2 && args[0] == "join") return listOf("hunter", "runner", "spectator").filter { it.startsWith(args[1]) }
        if (args.size == 2 && args[0] == "role") return Bukkit.getOnlinePlayers().map { it.name }.filter { it.startsWith(args[1], true) }
        if (args.size == 3 && args[0] == "role") return listOf("hunter", "runner", "spectator").filter { it.startsWith(args[2]) }
        if (args.size == 2 && args[0] == "reserve") return listOf(session.reserveBase().toString()).filter { it.startsWith(args[1]) }
        if (args.size == 2 && args[0] == "route") return listOf("nether", "trial", "ancient", "mineshaft").filter { it.startsWith(args[1]) }
        if (args.size == 2 && args[0] == "xp") return listOf("deposit", "withdraw").filter { it.startsWith(args[1]) }
        return emptyList()
    }
}
