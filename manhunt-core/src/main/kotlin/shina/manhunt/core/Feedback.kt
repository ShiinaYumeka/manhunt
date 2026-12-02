package shina.manhunt.core

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.title.Title
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import java.time.Duration

fun Player.setCrawling(crawling: Boolean) {
    if (crawling) setPose(Pose.SWIMMING, true) else setPose(Pose.STANDING, false)
}

fun Player.warnTitle(title: String, subtitle: String = "", stay: Duration = Duration.ofSeconds(2)) {
    showTitle(Title.title(
        Component.text(title, NamedTextColor.RED),
        Component.text(subtitle, NamedTextColor.GOLD),
        Title.Times.times(Duration.ZERO, stay, Duration.ofMillis(200))
    ))
    playSound(this, Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 0.8f)
}
